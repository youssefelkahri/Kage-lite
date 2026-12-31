package app.kagem.ui

import androidx.compose.foundation.layout.widthIn
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.ui.unit.Dp
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.Stable
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.ImmutableList
import app.kagem.engine.Starter
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.Animatable
import android.content.pm.ActivityInfo
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.kagem.core.Db
import app.kagem.core.Device
import app.kagem.core.Ep
import app.kagem.core.Item
import app.kagem.core.Prefs
import app.kagem.core.Season
import app.kagem.core.Watch
import app.kagem.core.Work
import app.kagem.engine.Ask
import app.kagem.engine.Card
import app.kagem.engine.Engine
import app.kagem.engine.Link
import app.kagem.engine.Match
import app.kagem.engine.Tmdb
import app.kagem.play.Play
import com.lagradost.cloudstream3.CommonActivity
import com.lagradost.cloudstream3.MainAPI
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** A work and its player on one page. */
class TitlePage(first: Item, private var resume: Watch? = null, private var go: Boolean = false) : Page() {
  private var item by mutableStateOf(first)
  private var work by mutableStateOf<Work?>(null)
  private var error by mutableStateOf("")
  private var season by mutableStateOf(0)
  private var fav by mutableStateOf(false)
  private var seen by mutableStateOf<ImmutableList<Watch>>(persistentListOf())
  private var play by mutableStateOf<Play?>(null)
  private var full by mutableStateOf(false)
  private var panel by mutableStateOf("")
  private var plotOpen by mutableStateOf(false)
  // Moving to another source.
  private var hits by mutableStateOf<List<Item>>(emptyList())
  private var asking by mutableStateOf("")
  private var move: Job? = null
  private val st = PadState("acts")
  // TV: the remote is on "acts" (the buttons), "seasons" or "eps"; [similar] = the page of similar works is open.
  private var zone by mutableStateOf("acts")
  private var act by mutableStateOf("")
  private var similar by mutableStateOf(false)
  // A catalogue work: where it is found, and the episode waiting for a source.
  private var card: Card? = null
  private var link by mutableStateOf<Link?>(null)
  /** Where the waiting episode goes on from, so trying again never starts it over. */
  private var from = 0L
  private var waiting by mutableStateOf<Ep?>(null)
  private var missing by mutableStateOf<Ep?>(null)
  private var wait: Job? = null
  private var spent: Set<String> = emptySet()
  private var asked: String? = null
  private val cat get() = item.api == Tmdb.API

  // ---- What each piece of the page reads: it changes only when its own answer does. ----
  private val held by derivedStateOf { waiting != null || missing != null }
  private val free by derivedStateOf { panel.isEmpty() }
  private val eps by derivedStateOf { work?.takeIf { it.series }?.seasons?.getOrNull(season)?.eps ?: persistentListOf() }
  private val zones by derivedStateOf { val w = work; buildList { add("acts"); if (w != null && w.seasons.size > 1) add("seasons"); if (eps.isNotEmpty()) add("eps") } }
  /** Where the remote is among the lines there are now. */
  private val spot by derivedStateOf { zone.takeIf { it in zones } ?: if (zone == "eps" && "seasons" in zones) "seasons" else "acts" }
  private val here by derivedStateOf { (st.cols["eps$season"] ?: 0).coerceIn(0, (eps.size - 1).coerceAtLeast(0)) }
  private val parts by derivedStateOf { seen.associate { it.epKey to it.part } }
  private val onAir by derivedStateOf { play?.ep?.key }
  private val tvActs by derivedStateOf { buttons(work).toImmutableList() }
  private val phoneActs by derivedStateOf { acts(work).toImmutableList() }

  init { load() }

  private suspend fun source(name: String): MainAPI? { withTimeoutOrNull(30_000) { Engine.await { Engine.source(name) != null } }; return Engine.source(name) }

  private fun load(keep: Pair<Ep, Long>? = null) {
    error = ""
    if (cat) { loadCatalogue(); return }
    scope.launch {
      val api = source(item.api)
      if (api == null) { error = "${L.gone}: ${item.api}"; return@launch }
      val w = try { Ask.work(api, item) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { error = e.message ?: e.toString(); return@launch }
      seen = withContext(Device.work) { Db.watched(item.key).toImmutableList() }
      item = w.item.copy(url = item.url); work = w
      val start = keep?.let { (e, p) -> w.eps.firstOrNull { x -> x.season == e.season && x.number == e.number }?.let { it to p } } ?: resume?.let { r -> w.eps.firstOrNull { it.key == r.epKey }?.let { it to r.pos } }
      val at = start?.first ?: point(w)?.first
      season = w.seasons.indexOfFirst { s -> s.eps.any { it === at } }.coerceAtLeast(0)
      w.seasons.getOrNull(season)?.eps?.indexOfFirst { it === at }?.takeIf { it > 0 }?.let { st.cols["eps$season"] = it }
      resume = null
      (start ?: atOnce(w))?.let { (e, p) -> run(e, p) }
    }
  }

  private fun loadCatalogue() {
    scope.launch {
      try {
        val c = Tmdb.open(item); val w = c.work
        seen = withContext(Device.work) { Db.watched(item.key).toImmutableList() }
        card = c; item = w.item; work = w
        link = Link(scope, c).also { it.begin() }
        if (!w.series) { (resume?.let { w.eps.first() to it.pos } ?: atOnce(w))?.let { (e, p) -> run(e, p) }; resume = null; return@launch }
        val last = seen.firstOrNull()?.epKey ?: resume?.epKey
        val i = last?.substringBefore('x')?.toIntOrNull()?.let { n -> w.seasons.indexOfFirst { it.num == n } }?.coerceAtLeast(0) ?: 0
        fill(i)
        if (last != null && w.seasons.getOrNull(i)?.num != null && work?.seasons?.getOrNull(i)?.eps?.lastOrNull()?.key == last) fill(i + 1)
        val full = work ?: return@launch
        val start = resume?.let { r -> full.eps.firstOrNull { it.key == r.epKey }?.let { it to r.pos } }; resume = null
        val at = start?.first ?: point(full)?.first
        season = full.seasons.indexOfFirst { s -> s.eps.any { it.key == at?.key } }.coerceAtLeast(0)
        full.seasons.getOrNull(season)?.eps?.indexOfFirst { it.key == at?.key }?.takeIf { it > 0 }?.let { st.cols["eps$season"] = it }
        (start ?: atOnce(full))?.let { (e, p) -> run(e, p) }
      } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { error = e.message ?: e.toString() }
    }
  }
  /** "Watch" pressed on the home page: plays as soon as the work is known. */
  private fun atOnce(w: Work): Pair<Ep, Long>? = if (go) { go = false; point(w)?.let { it.first to it.second } } else null
  /** Fetches one season's episodes when they are first needed. */
  private suspend fun fill(i: Int) {
    val s = work?.seasons?.getOrNull(i) ?: return
    if (s.num == null || s.eps.isNotEmpty()) return
    val l = Tmdb.season(item, s.num)
    work = work?.let { w -> w.copy(seasons = w.seasons.mapIndexed { x, o -> if (x == i) o.copy(eps = l.toImmutableList(), num = if (l.isEmpty()) null else o.num) else o }.toImmutableList()) }
  }
  private var filling: Job? = null
  private fun show(i: Int) { season = i; filling?.cancel(); if (cat) filling = scope.launch { try { if (Device.tv) delay(250); fill(i) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { CommonActivity.showToast(e.message) } } }

  /** Where to go on: the last watched episode, or the one after it when it was finished. */
  private fun point(w: Work): Pair<Ep, Long>? {
    val last = seen.firstOrNull() ?: return w.eps.firstOrNull()?.let { it to 0L }
    val e = w.eps.firstOrNull { it.key == last.epKey } ?: return w.eps.firstOrNull()?.let { it to 0L }
    return if (last.part > 0.93f) (next(w, e) ?: e) to 0L else e to last.pos
  }
  private fun next(w: Work, e: Ep): Ep? {
    val s = w.seasons.indexOfFirst { it.eps.any { x -> x.key == e.key } }; if (s < 0) return null
    val l = w.seasons[s].eps; l.getOrNull(l.indexOfFirst { it.key == e.key } + 1)?.let { return it }
    return w.seasons.getOrNull(s + 1)?.takeIf { it.name.substringBefore('|') == w.seasons[s].name.substringBefore('|') }?.eps?.firstOrNull()
  }

  private fun label(s: Season): String { val (tag, n) = s.name.split("|", limit = 2).let { it[0] to it.getOrElse(1) { "" } }; return listOf(when (tag) { "D" -> L.dub; "S" -> L.sub; else -> "" }, if (n.toIntOrNull() != null) "${L.season} $n" else n).filter { it.isNotEmpty() }.joinToString(" · ") }
  private fun label(w: Work, e: Ep) = if (!w.series) "" else listOf(if (w.seasons.size > 1) label(w.seasons.first { s -> s.eps.any { it.key == e.key } }) else "", "${L.episode} ${e.number ?: ""}").filter { it.isNotEmpty() }.joinToString(" · ")

  private fun run(e: Ep, from: Long = seen.firstOrNull { it.epKey == e.key && it.part < 0.93f }?.pos ?: 0) {
    if (cat) { fetch(e, from); return }
    begin(e, from, Engine.source(item.api) ?: return)
  }

  /** Looks for the episode in the sources, then plays it; the page says what is happening meanwhile. */
  private fun fetch(e: Ep, from: Long, only: String? = null, skip: Set<String> = emptySet()) {
    val l = link ?: return
    spent = skip; asked = only; this.from = from
    wait?.cancel(); panel = ""; missing = null; waiting = e; play?.pause()
    if (play != null && play?.ep?.key != e.key) stopPlay()
    if (Device.tv) full = true
    wait = scope.launch {
      val got = l.provide(e, only, skip)
      waiting = null
      if (got == null) { missing = e; return@launch }
      l.rest(); begin(got.second, from, got.first)
      val w = work ?: return@launch
      val i = w.seasons.indexOfFirst { s -> s.eps.any { it.key == e.key } }
      if (w.seasons.getOrNull(i)?.eps?.lastOrNull()?.key == e.key) runCatching { fill(i + 1) }
    }
  }
  /** The source gave nothing that plays: the same episode from the next one, unless the user asked for this very source. */
  private fun onward(api: String, slow: Boolean): Boolean {
    val l = link ?: return false; val p = play ?: return false; val e = p.ep ?: return false
    if (!cat || asked == api || p.api.name != api) return false
    val skip = spent + api
    if (slow && l.here().none { it !in skip }) return false
    fetch(e, p.pos, null, skip); return true
  }
  private fun drop() { wait?.cancel(); waiting = null; missing = null; full = false }

  private fun begin(e: Ep, from: Long, api: MainAPI) {
    val w = work ?: return; val act = CommonActivity.activity ?: return
    val p = play?.takeIf { it.api === api && it.item.key == item.key } ?: run { play?.close(); Play(act.applicationContext, scope, api, item, { onward(api.name, it) }, { work?.let { w -> play?.ep?.let { next(w, it) } == null } == true }, { work?.let { w -> play?.ep?.let { next(w, it) } }?.let { run(it, 0) } }) { onEnd() }.also { play = it } }
    if (Device.tv) full = true
    season = w.seasons.indexOfFirst { s -> s.eps.any { it.key == e.key } }.coerceAtLeast(0)
    st.cols["eps$season"] = w.seasons[season].eps.indexOfFirst { it.key == e.key }.coerceAtLeast(0)
    panel = ""; p.minutes = w.minutes; p.onNear = { ready(p) }; p.open(e, label(w, e), from)
  }
  /** The end is near: the links of the next episode are asked for, from the same source. */
  private fun ready(p: Play) {
    val w = work ?: return; val n = p.ep?.let { next(w, it) } ?: return; val l = link
    if (!cat) { p.prepare(n); return }
    if (l != null) scope.launch { l.provide(n, p.api.name)?.let { (_, e) -> if (play === p) p.prepare(e) } }
  }
  private fun onEnd() { val w = work ?: return; val n = if (Prefs.autoNext) play?.ep?.let { next(w, it) } else null; if (n != null) run(n, 0) else { full = false; if (Device.tv) stopPlay() } }
  private fun stopPlay() { play?.close(); play = null }
  override val keep get() = play == null
  override val playing get() = play?.let { it.wants && it.phase == app.kagem.play.Phase.Playing && it.exo.playWhenReady } == true
  override fun pause() { play?.pause() }
  override fun close() { stopPlay(); super.close() }

  // ---- Another source -------------------------------------------------------------------------------
  private fun ask(name: String) {
    val l = link
    if (cat && l != null) {
      move?.cancel()
      move = scope.launch {
        if (l.choose(name)) { panel = ""; move() }
        else l.loose[name].orEmpty().let { r -> if (r.isEmpty()) CommonActivity.showToast("${L.notThere}: $name") else { hits = r; panel = "hits" } }
      }
      return
    }
    val api = Engine.source(name) ?: return
    move?.cancel(); asking = name
    move = scope.launch {
      val r = try { Ask.search(api, item.name) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { emptyList() }
      asking = ""
      val good = r.map { it to Match.score(item.name, work?.year ?: item.year, it.name, it.year) }.filter { it.second > 0 }.sortedByDescending { it.second }
      when {
        good.count { it.second >= 95 } == 1 -> adopt(good.first().first)
        good.isNotEmpty() || r.isNotEmpty() -> { hits = good.map { it.first } + r.filter { x -> good.none { it.first === x } }; panel = "hits" }
        else -> CommonActivity.showToast("${L.notThere}: $name")
      }
    }
  }
  /** The same episode at the same moment, from the source just chosen. */
  private fun move() { val name = link?.chosen ?: return; val e = waiting ?: missing ?: play?.ep ?: return; val at = (if (waiting != null || missing != null) from else play?.pos) ?: seen.firstOrNull { it.epKey == e.key }?.pos ?: 0; fetch(work?.eps?.firstOrNull { it.key == e.key } ?: e, at, name) }
  private fun adopt(i: Item) {
    if (cat) { link?.choose(i); panel = ""; hits = emptyList(); move(); return }
    val keep = play?.let { p -> p.ep?.let { it to p.pos } }
    stopPlay(); panel = ""; hits = emptyList(); work = null; item = i.copy(poster = i.poster ?: item.poster); load(keep)
  }

  // ---- Screen ---------------------------------------------------------------------------------------
  @Composable override fun Show() {
    Count("title")
    val tv = LocalUi.current.tv; val w = work; val p = play
    WhileFront(Db.version, item.key) { withContext(Device.work) { Db.isFav(item.key) to Db.watched(item.key).toImmutableList() }.let { fav = it.first; seen = it.second } }
    val big = full || Device.small
    if (LocalFront.current) FullScreen(full && (p != null || held) && !tv)
    OnBack(full && p != null && !held) { full = false; if (tv) stopPlay() }
    OnBack(held) { drop(); if (tv) stopPlay() }
    Box(Modifier.fillMaxSize().background(if (big) Color.Black else Ink.bg)) {
      if (tv) { if (held) Held() else if (p != null) Player(p) else Tv() }
      else Column(Modifier.fillMaxSize().then(if (big) Modifier else Modifier.statusBarsPadding())) {
        Box(if (big && (p != null || held)) Modifier.fillMaxSize() else Modifier.fillMaxWidth().then(if (LocalUi.current.wide) Modifier.fillMaxHeight(0.55f) else Modifier.aspectRatio(16f / 9)).background(Color.Black)) {
          if (held) Held()
          else if (p != null) Player(p)
          else {
            Pic(w?.backdrop ?: item.poster, item.headers, Modifier.fillMaxSize(), top = w?.backdrop == null)
            Box(Modifier.fillMaxSize().background(Color(0x66000000)), Alignment.Center) {
              if (w == null && error.isEmpty()) Busy()
              else if (w != null && w.eps.isNotEmpty()) Icon(Ic.play, L.watch, Modifier.clip(round(10.0)).background(Color(0xB30B0A10)).clickable { point(w)?.let { run(it.first, it.second) } }.padding(4.6.u).size(9.u), Color.White)
            }
            Box(Modifier.padding(2.2.u).clip(androidx.compose.foundation.shape.CircleShape).background(Color(0x800B0A10))) { Back() }
          }
        }
        if (!big) Phone()
      }
      if (!Device.small && !free) Panels(w, p)
    }
  }

  @Composable private fun BoxScope.Panels(w: Work?, p: Play?) {
    val shut = { panel = "" }; val tv = LocalUi.current.tv
    val all = Engine.sources.map { it.name }; val mine = if (cat) link?.chosen else item.api
    val notes = all.map { n -> if (cat) when (link?.state?.get(n)) { Link.State.Here -> L.here; Link.State.Asking -> L.asking; Link.State.Absent -> L.absent; null -> L.pressAsk } else if (n == asking) L.asking else "" }
    val busy = asking.isNotEmpty() || link?.asking == true
    val inPlay = p != null && waiting == null && missing == null
    when {
      panel == "" -> {}
      panel == "seasons" -> if (w != null) Panel(L.season, w.seasons.map { label(it) }, season, onClose = shut) { panel = ""; show(it) }
      panel == "hits" -> Panel(hits.firstOrNull()?.api ?: "", hits.map { it.name }, notes = hits.map { it.note() }, onClose = { panel = "source" }) { adopt(hits[it]) }
      panel == "source" && !(inPlay && (tv || full)) -> Panel(L.source, all, all.indexOf(mine), notes, busy, onClose = { move?.cancel(); asking = ""; panel = "" }) { if (all[it] != mine) ask(all[it]) }
      p == null -> {}
      panel == "source" -> PlayerSheet(panel, p, item.title, listOf(Col("sources", L.source, all, all.indexOf(mine), notes, 1.2f, busy) { if (all[it] != mine) ask(all[it]) })) { move?.cancel(); asking = ""; panel = "" }
      panel == "eps" -> if (w != null) { val s = w.seasons.getOrNull(season); val l = s?.eps.orEmpty()
        PlayerSheet(panel, p, item.title, buildList {
          if (w.seasons.size > 1) add(Col("seasons", L.season, w.seasons.map { label(it) }, season) { show(it) })
          add(Col("eps$season", L.episodes, l.map { epName(it) }, l.indexOfFirst { it.key == p.ep?.key }, l.map { e -> part(e).let { if (it > 0.93f) L.seen else if (it > 0) "${(it * 100).toInt()}%" else "" } }, 2.4f, l.isEmpty() && s?.num != null) { run(l[it]) })
        }, shut) }
      else -> PlayerSheet(panel, p, item.title, emptyList(), shut)
    }
  }
  private fun epName(e: Ep) = "${e.number ?: ""}. ${e.title.ifEmpty { "${L.episode} ${e.number ?: ""}" }}"

  /** Looking for a source, or none has it. */
  @Composable private fun BoxScope.Held() {
    val e = waiting ?: missing ?: return; val w = work
    Box(Modifier.fillMaxSize().background(Ink.bg), Alignment.Center) {
      if (waiting != null) Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.2.u)) {
        Busy(); T(listOf(item.title, if (w != null) label(w, e) else "").filter { it.isNotEmpty() }.joinToString(" · "), bold = true)
        Small(link?.state?.filterValues { it == Link.State.Asking }?.keys?.joinToString(L.comma)?.let { if (it.isEmpty()) L.findingSrc else "${L.findingSrc}: $it" } ?: L.findingSrc, 2)
      }
      else if (Starter.running && Engine.sources.size < 12) Notice(L.nowhere, "${L.stillPutting} (${L.count(Starter.done, Starter.total)})", listOf(L.retry to { fetch(e, from) }, L.sources to { panel = "source" }), panel.isEmpty())
      else if (Engine.sources.isEmpty()) Notice(L.noExt, L.noExtNote, listOf(L.openExt to { drop(); Nav.open(ExtPage()) }), panel.isEmpty())
      else Notice(if (spent.isEmpty()) L.nowhere else L.noneWorks, L.nowhereNote, listOf(L.byHand to { drop(); Nav.find(card?.ask?.firstOrNull() ?: item.name) }, L.sources to { panel = "source" }, L.retry to { fetch(e, from) }), panel.isEmpty())
    }
    if (LocalUi.current.tv && waiting != null) OnRemote(panel.isEmpty()) { _, _ -> true }
  }

  @Composable private fun BoxScope.Player(p: Play) {
    val w = work
    PlayerView(p, item.title, full || Device.small, panel.isEmpty(), hasEps = (w?.seasons?.sumOf { it.eps.size } ?: 0) > 1, next = w?.let { x -> p.ep?.let { next(x, it) } }?.let { n -> { run(n, 0) } }, onFull = { full = !full }, onBack = { if (full) { full = false } else Nav.back() }) { panel = it }
  }

  private fun facts(w: Work?, rate: Boolean = true) = listOf((w?.year ?: item.year)?.toString().orEmpty(), L.kind(item.kind), w?.rating?.takeIf { rate }?.let { "★ $it" }.orEmpty(), w?.minutes?.takeIf { it > 0 }?.let { "$it ${L.minute}" }.orEmpty(), w?.tags?.take(3)?.joinToString(L.comma).orEmpty()).filter { it.isNotEmpty() }.joinToString(" · ")

  @Stable private class Do(val name: String, val icon: androidx.compose.ui.graphics.vector.ImageVector, val go: () -> Unit)
  private fun acts(w: Work?): List<Do> = buildList {
    val pt = w?.let { point(it) }
    // While an episode plays above, a button to play it says nothing.
    if (pt != null && play == null) add(Do(if (w.live) L.watch else (if (seen.isEmpty()) L.watch else L.goOn) + (if (w.series) " · ${L.episode} ${pt.first.number ?: ""}" else ""), Ic.play) { run(pt.first, pt.second) })
    add(Do(if (!cat) item.api else link?.chosen ?: if (link?.asking == true || link == null) L.findingSrc else L.source, Ic.swap) { panel = "source" })
    add(Do(L.fav, if (fav) Ic.check else Ic.plus) { val on = !fav; fav = on; scope.launch(Device.work) { Db.setFav(item, on) } })
  }

  /** The lines of the phone's page. They are made again only for another work, season or problem; what changes inside a line is read by the line. */
  private val lines by derivedStateOf {
    val w = work; val l = eps
    buildList {
      add(Line("name", 0) { NameLine() })
      if (error.isNotEmpty()) { add(Line("error", 0) { Notice(L.missing, error, listOf(L.retry to { load() }, L.otherSource to { panel = "source" })) }); return@buildList }
      add(Line("acts", 0) { ActLine() })
      if (w == null) return@buildList
      if (w.plot.isNotEmpty()) add(Line("plot", 0) { T(w.plot, body, Ink.dim, lines = if (plotOpen) 40 else 3, modifier = Modifier.clickable { plotOpen = !plotOpen }.padding(horizontal = edge)) })
      if (w.seasons.size > 1) add(Line("seasons", 0) { SeasonLine(w) })
      if (w.series && l.isEmpty() && w.seasons.getOrNull(season)?.num != null) add(Line("wait", 0) { Box(Modifier.fillMaxWidth().padding(3.2.u), Alignment.Center) { Busy() } })
      l.forEach { e -> add(Line("e:${e.key}", group = "eps") { EpRow(e) }) }
      if (w.related.isNotEmpty()) add(Line("related", w.related.size, ok = { Nav.title(w.related[it]) }) {
        Column(verticalArrangement = Arrangement.spacedBy(1.4.u)) { Sect(L.related, Modifier.padding(horizontal = edge)); Rail(w.related, { it.key }) { _, x -> Poster(x, false, 37.u, false) { Nav.title(x) } } }
      })
      if (w.eps.isEmpty() && w.seasons.none { it.num != null }) add(Line("none", 0) { Notice(L.empty, "", listOf(L.otherSource to { panel = "source" })) })
    }
  }
  @Composable private fun NameLine() = Column(Modifier.padding(horizontal = edge), Arrangement.spacedBy(0.8.u)) { T(item.title, head, bold = true, lines = 3); Small(facts(work), 2) }
  @Composable private fun ActLine() {
    val a = phoneActs; val w = work; val lead = w != null && w.eps.isNotEmpty() && play == null
    Row(Modifier.padding(horizontal = edge), Arrangement.spacedBy(gap), Alignment.CenterVertically) {
      a.forEachIndexed { i, x -> if (lead && i == 0) Btn(x.name, false, true, x.icon, Modifier.weight(1f), x.go) else if (x.icon === Ic.swap) Btn(x.name, false, false, x.icon, if (lead) Modifier.widthIn(max = 34.u) else Modifier.weight(1f), x.go) else Btn(if (lead) "" else x.name, false, false, x.icon, if (lead) Modifier else Modifier.weight(1f), x.go) }
    }
  }
  /** "Episodes", and the season in one button that opens their list. */
  @Composable private fun SeasonLine(w: Work) = Row(Modifier.fillMaxWidth().padding(horizontal = edge).padding(top = 1.4.u), Arrangement.SpaceBetween, Alignment.CenterVertically) {
    Sect(L.episodes)
    Row(Modifier.clip(round()).background(Ink.high).clickable { panel = "seasons" }.padding(horizontal = 3.2.u, vertical = 1.4.u), Arrangement.spacedBy(1.4.u), Alignment.CenterVertically) { T(w.seasons.getOrNull(season)?.let { label(it) }.orEmpty()); Icon(Ic.down, L.season, Modifier.size(3.6.u), Ink.text) }
  }

  @Composable private fun EpRow(e: Ep) {
    Count("episode")
    val now by remember(e) { derivedStateOf { onAir == e.key } }; val part by remember(e) { derivedStateOf { parts[e.key] ?: 0f } }
    Row(Modifier.fillMaxWidth().clickable { run(e) }.padding(horizontal = edge, vertical = 0.8.u), Arrangement.spacedBy(3.2.u), Alignment.CenterVertically) {
      Box(Modifier.size(26.u, 14.6.u).clip(round()).background(Ink.card), Alignment.Center) {
        if (e.image != null) Pic(e.image, item.headers, Modifier.fillMaxSize(), w = 26.u, h = 14.6.u) else T("${e.number ?: ""}", head, Ink.dim, true)
        if (part > 0) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(part).height(0.8.u).background(Ink.accent))
      }
      Column(Modifier.weight(1f)) { T(epName(e), color = if (now) Ink.accentText else Ink.text, bold = now, lines = 2); val n = remember(e, L.code) { listOf(e.minutes?.takeIf { it > 0 }?.let { "$it ${L.minute}" }.orEmpty(), e.plot.orEmpty()).filter { it.isNotEmpty() }.joinToString(" · ") }; if (n.isNotEmpty()) Small(n, 2) }
    }
  }
  private fun part(e: Ep) = parts[e.key] ?: 0f

  @Composable private fun Phone() = Pad(st, lines, Modifier.fillMaxSize(), pad = PaddingValues(top = 4.6.u, bottom = 12.u), space = 3.u)

  // ---- TV: like the home page, the picture fills the screen; buttons, seasons and episodes sit in lines at the bottom ----
  private fun buttons(w: Work?): List<Do> = buildList {
    val pt = w?.let { point(it) }
    if (pt != null) add(Do((if (seen.isEmpty()) L.watch else L.goOn) + if (w.series) " ${L.episode} ${pt.first.number ?: ""}" else "", Ic.play) { run(pt.first, pt.second) })
    add(Do(L.fav, if (fav) Ic.check else Ic.plus) { val on = !fav; fav = on; scope.launch(Device.work) { Db.setFav(item, on) } })
    val src = if (!cat) item.api else link?.chosen
    add(Do(if (src != null) "${L.source}: $src" else if (link?.asking == true || link == null) L.findingSrc else L.source, Ic.swap) { panel = "source" })
    if (w != null && w.related.isNotEmpty()) add(Do(L.related, Ic.parts) { similar = true })
  }

  @Composable private fun BoxScope.Tv() {
    Count("title.tv")
    val w = work; val related = similar && w != null && w.related.isNotEmpty()
    OnBack(free && similar) { similar = false }
    if (related) { Similar(w!!, free); return }
    TvRemote()
    Scene(w?.backdrop ?: item.wide ?: item.poster, item.headers, high = w?.series == true)
    if (w == null && error.isEmpty()) Busy(Modifier.align(Alignment.TopEnd).padding(4.6.u).size(3.6.u))
    if (error.isNotEmpty()) { Box(Modifier.fillMaxSize().background(Color(0x99000000)), Alignment.Center) { Notice(L.missing, error, listOf(L.retry to { load() }, L.otherSource to { panel = "source" }), free) }; return }
    Column(Modifier.fillMaxSize().padding(bottom = 4.6.u)) {
      Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = edge), Arrangement.spacedBy(1.4.u, Alignment.Bottom)) {
        TvWords()
        if (w != null && w.eps.isEmpty() && w.seasons.none { it.num != null }) T(L.empty, body, Ink.bad)
        TvButtons()
      }
      if (w == null || !w.series) return@Column
      if (w.seasons.size > 1) Seasons(w) else Box(Modifier.padding(horizontal = edge).padding(top = 3.2.u)) { T(L.episodes, sect, bold = true) }
      TvEpisodes()
    }
  }
  @Composable private fun TvRemote() {
    val rtl = isRtl()
    OnBack(free && error.isEmpty() && spot != "acts") { zone = "acts" }
    OnRemote(free && error.isEmpty()) { g, n ->
      val z = spot; val b = tvActs; val at = b.indexOfFirst { icon(it) == act }.coerceAtLeast(0)
      when (g) {
        Go.Up, Go.Down -> zones.getOrNull(zones.indexOf(z) + if (g == Go.Up) -1 else 1)?.let { zone = it }
        Go.Left, Go.Right -> when (z) {
          "acts" -> act = icon(b[(at + g.step(rtl)).coerceIn(0, b.size - 1)])
          "seasons" -> (season + g.step(rtl)).coerceIn(0, work!!.seasons.size - 1).let { if (it != season) show(it) }
          else -> st.cols["eps$season"] = (here + g.step(rtl) * if (n > 30) 5 else 1).coerceIn(0, eps.size - 1)
        }
        Go.Ok -> when (z) { "acts" -> b[at].go(); "seasons" -> zone = "eps"; else -> run(eps[here]) }
        else -> return@OnRemote false
      }
      true
    }
  }
  /** On an episode its own story is told, when it has one. */
  @Composable private fun TvWords() {
    val w = work; val e by remember { derivedStateOf { if (spot == "eps") eps.getOrNull(here)?.plot?.takeIf { it.isNotBlank() } else null } }
    Head(item.title, facts(w, false), w?.rating.orEmpty(), e ?: w?.plot?.ifEmpty { null } ?: item.about)
  }
  @Composable private fun TvButtons() {
    val b = tvActs; val on = if (spot == "acts" && free) b.indexOfFirst { icon(it) == act }.coerceAtLeast(0) else -1
    Row(Modifier.padding(top = 1.4.u), Arrangement.spacedBy(3.2.u)) { b.forEachIndexed { i, x -> Act(x.name, x.icon, i == on) } }
  }
  @Composable private fun TvEpisodes() = Box(Modifier.fillMaxWidth().padding(top = 1.4.u).height(24.u)) {
    val l = eps
    if (l.isNotEmpty()) key("eps$season") { Strip(l, here, spot == "eps" && free) } else if (work?.seasons?.getOrNull(season)?.num != null) Busy(Modifier.align(Alignment.Center))
  }
  /** A button is remembered by its icon: its words change while the page fills. */
  private fun icon(d: Do) = d.icon.let { if (it === Ic.check) Ic.plus else it }.hashCode().toString()

  /** Seasons in one line; it only moves when the remote goes past the edge. */
  @Composable private fun Seasons(w: Work) {
    val list = remember { LazyListState((season - 2).coerceAtLeast(0)) }
    LaunchedEffect(Unit) { snapshotFlow { season }.collectLatest { s -> val f = list.layoutInfo; val v = f.visibleItemsInfo.firstOrNull { it.index == s }; if (f.totalItemsCount > 0 && (v == null || v.offset < 0 || v.offset + v.size > f.viewportEndOffset)) list.animateScrollToItem((s - 2).coerceAtLeast(0)) } }
    LazyRow(Modifier.fillMaxWidth().padding(top = 2.2.u), list, PaddingValues(horizontal = edge - WORD.u), horizontalArrangement = Arrangement.spacedBy(0.8.u), userScrollEnabled = false) {
      items(w.seasons.size, { it }, { "word" }) { i ->
        val mine by remember(i) { derivedStateOf { season == i } }; val on by remember(i) { derivedStateOf { season == i && spot == "seasons" && free } }
        Word(remember(w.seasons[i].name, L.code) { label(w.seasons[i]) }, on, mine)
      }
    }
  }

  /** Episodes side by side: the frame keeps its place and size, the row slides under it. Only what is on screen is built. */
  @Composable private fun Strip(eps: ImmutableList<Ep>, here: Int, sel: Boolean) {
    val rtl = isRtl(); val wide = 31.u; val space = 2.6.u; val last by remember { derivedStateOf { seen.firstOrNull()?.epKey } }
    val slide = sliding(here)
    Row(Modifier.wrapContentWidth(Alignment.Start, true).graphicsLayer { translationX = slide.value * (wide + space).toPx() * if (rtl) -1 else 1 }.padding(start = edge), Arrangement.spacedBy(space)) {
      for (i in here until minOf(eps.size, here + 7)) key(eps[i].key) { EpCard(eps[i], sel && i == here, eps[i].key == last, part(eps[i]), wide) }
    }
  }
  /** One episode of the row: drawn again only when the remote reaches it or leaves it. */
  @Composable private fun EpCard(e: Ep, on: Boolean, last: Boolean, part: Float, wide: Dp) = Column(Modifier.width(wide), Arrangement.spacedBy(1.4.u)) {
    Count("episode.tv")
    Box(Modifier.size(wide, 17.4.u).clip(round()).background(Ink.high), Alignment.Center) {
      if (e.image != null) Pic(e.image, item.headers, Modifier.fillMaxSize(), w = wide, h = 17.4.u) else T("${e.number ?: ""}", big, Ink.dim, true)
      if (part > 0) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(1.u).background(Color(0xB3454147))) { Box(Modifier.fillMaxWidth(if (part > 0.93f) 1f else part).fillMaxHeight().background(Ink.accent)) }
      if (on) Box(Modifier.fillMaxSize().border(0.8.u, Color.White, round()))
    }
    T(epName(e), body, if (on) Color.White else if (last) Ink.accentText else Ink.soft, bold = on || last)
  }

  @Composable private fun BoxScope.Similar(w: Work, free: Boolean) {
    val rtl = isRtl(); val c = (st.cols["related"] ?: 0).coerceIn(0, w.related.size - 1); val x = w.related[c]
    OnRemote(free) { g, _ -> when (g) { Go.Left, Go.Right -> st.cols["related"] = (c + g.step(rtl)).coerceIn(0, w.related.size - 1); Go.Ok -> Nav.title(x); else -> {} }; true }
    Column(Modifier.align(Alignment.Center).fillMaxWidth(), Arrangement.spacedBy(3.2.u)) {
      Column(Modifier.padding(horizontal = edge)) { Small(item.title); Sect(L.related) }
      Reel(w.related, c, free, 40.u)
      Column(Modifier.padding(horizontal = edge).fillMaxWidth(0.7f).height(18.u), Arrangement.spacedBy(0.8.u)) { T(x.title, head, bold = true); Small(x.note(), color = Ink.soft); if (x.about.isNotEmpty()) T(x.about, fine, Ink.dim, lines = 2) }
    }
  }
}

@Composable fun FullScreen(on: Boolean) = LaunchedEffect(on) {
  val a = CommonActivity.activity ?: return@LaunchedEffect
  if (Device.tv) return@LaunchedEffect
  a.requestedOrientation = if (on) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
  WindowCompat.getInsetsController(a.window, a.window.decorView).apply { systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE; if (on) hide(WindowInsetsCompat.Type.systemBars()) else show(WindowInsetsCompat.Type.systemBars()) }
}
