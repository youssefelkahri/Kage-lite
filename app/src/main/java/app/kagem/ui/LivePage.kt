package app.kagem.ui

import androidx.compose.runtime.derivedStateOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.ImmutableList
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.viewinterop.AndroidView
import app.kagem.core.Db
import app.kagem.core.Device
import app.kagem.core.Item
import app.kagem.core.Prefs
import app.kagem.live.ANIME
import app.kagem.live.Channel
import app.kagem.live.Group
import app.kagem.live.Live
import app.kagem.live.LivePlay
import app.kagem.live.On
import app.kagem.live.Program
import app.kagem.live.TvList
import com.lagradost.cloudstream3.CommonActivity
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val FAV = Group("", "fav", "", 0); private val SEEN = Group("", "seen", "", 0); private val ALL = Group("", "all", "", 0)
private fun hour(ms: Long) = SimpleDateFormat("HH:mm", Locale.US).format(Date(ms))

/** Live channels, and the films, series and anime of the user's own accounts. */
class LivePage : Page() {
  override val tab get() = !full
  private var lists by mutableStateOf<List<TvList>?>(null)
  private var kind by mutableStateOf("live")
  private var groups by mutableStateOf<List<Group>?>(null)
  private var group by mutableStateOf<Group?>(null)
  private var rows by mutableStateOf<List<Channel>>(emptyList())
  private var now by mutableStateOf<Map<String, String>>(emptyMap())
  private var works by mutableStateOf<ImmutableList<Item>>(persistentListOf())
  /** TV: "words", "groups" or "rows". */
  private var zone by mutableStateOf("groups")
  private var word by mutableIntStateOf(0)
  private val places = mutableStateMapOf<String, Int>()
  private val pads = HashMap<String, PadState>()
  private var full by mutableStateOf(false)
  private var bar by mutableStateOf(false)
  private var side by mutableStateOf(false)
  private var barWord by mutableIntStateOf(0)
  private var favs by mutableStateOf<Set<String>>(emptySet())
  private var guide by mutableStateOf<List<Program>>(emptyList())
  // The channels the remote walks through in full screen.
  private var walk: List<Channel> = emptyList()
  private var zap: Job? = null
  private var aim by mutableStateOf<Channel?>(null)
  private var held: Channel? = null
  // Search by name
  /** TV: the remote is on the heart of the channel, at the far end of its line. */
  private var heart by mutableStateOf(false)
  private var seeking by mutableStateOf(false)
  private var q by mutableStateOf("")
  private var typing by mutableStateOf(false)

  private var player by mutableStateOf<LivePlay?>(null)
  private fun live() = player ?: LivePlay(CommonActivity.activity!!.applicationContext, scope).also { player = it }

  init { Live.refresh() }
  private fun Group.id() = "$kind|$list|$name"
  private fun label(g: Group) = when (g.kind) { "fav" -> L.favCh; "seen" -> L.recentCh; "all" -> L.allCh; else -> g.name }

  private fun play(c: Channel) { zap?.cancel(); aim = null; walk = rows.ifEmpty { listOf(c) }; live().play(c) }
  private fun press(c: Channel) { if (player?.ch?.key == c.key && player?.state != On.Idle && player?.state != On.Failed) { full = true; bar = true } else play(c) }
  private fun step(d: Int) {
    val cur = aim ?: player?.ch ?: return; val i = walk.indexOfFirst { it.key == cur.key }; val n = walk.getOrNull((if (i < 0) 0 else i + d).coerceIn(0, (walk.size - 1).coerceAtLeast(0))) ?: return
    bar = true; if (n.key == cur.key) return
    aim = n; zap?.cancel(); zap = scope.launch { delay(450); aim = null; live().play(n); group?.let { g -> rows.indexOfFirst { it.key == n.key }.takeIf { it >= 0 }?.let { places[g.id()] = it } } }
  }
  private fun fav(c: Channel) { val on = c.key !in favs; favs = if (on) favs + c.key else favs - c.key; scope.launch(Device.work) { Live.mark(c, "fav", on) } }

  override val keep get() = player == null
  override val playing get() = player?.let { it.state == On.Playing && it.exo.playWhenReady } == true
  override fun pause() { held = player?.ch?.takeIf { player?.state != On.Idle && player?.state != On.Failed }; zap?.cancel(); player?.stop() }
  override fun close() { player?.close(); player = null; super.close() }

  @Composable override fun Show() {
    WhileFront(Live.version, kind) {
      val (l, g) = withContext(Device.work) {
        val l = Live.lists(); val m = Live.marked("fav"); favs = m.map { it.key }.toSet()
        val g = if (kind == "live") Live.groups("live").let { x -> if (x.isEmpty()) x else (if (m.isNotEmpty()) listOf(FAV) else emptyList()) + (if (Live.marked("seen").isNotEmpty()) listOf(SEEN) else emptyList()) + ALL + x }
          else if (kind == "anime") (Live.groups("series") + Live.groups("movie")).filter { ANIME.containsMatchIn(it.name) } else Live.groups(kind)
        l to g
      }
      lists = l; groups = g
      if (g.none { it.id() == group?.id() }) group = g.firstOrNull { it.kind != "fav" && it.kind != "seen" && it.kind != "all" } ?: g.firstOrNull()
    }
    LaunchedEffect(group?.id(), Live.version, if (seeking) q else null) {
      delay(if (Device.tv) 140 else 0)
      val g = group
      if (seeking) { delay(250); rows = withContext(Device.work) { Live.find(q, listOf("live")) } }
      else if (g == null) { rows = emptyList(); works = persistentListOf() }
      else if (g.kind == "movie" || g.kind == "series") { val names = lists.orEmpty().associate { it.id to it.name }; works = withContext(Device.work) { Live.of(g).map { c -> Item(c.name, if (c.kind == "movie") "movie/${c.id}.${c.url}" else "series/${c.id}", names[c.list].orEmpty(), c.pic, if (c.kind == "movie") "Movie" else "TvSeries", year = c.epg.toIntOrNull()) }.toImmutableList() } }
      else rows = withContext(Device.work) { when (g.kind) { "fav" -> Live.marked("fav"); "seen" -> Live.marked("seen"); "all" -> Live.all(); else -> Live.of(g) } }
      now = withContext(Device.work) { Live.nowOn(rows) }
    }
    // Back on the page, or back in the app: the channel that was on goes on.
    androidx.lifecycle.compose.LifecycleStartEffect(Unit) { held?.let { c -> held = null; live().play(c) }; onStopOrDispose {} }
    val l = lists ?: return
    val tv = LocalUi.current.tv; val p = player; val f = (full || Device.small) && p != null
    if (LocalFront.current) FullScreen(full && p != null)
    // One picture for both sizes: it only changes its place, so going full screen never stops or blinks.
    Box(Modifier.fillMaxSize()) {
      if (f) Box(Modifier.fillMaxSize().background(Color.Black)) else if (tv) Tv(l) else Phone(l)
      val s = spot
      if (p != null && (f || s != null && p.state != On.Idle)) Video(p, if (f) Modifier.fillMaxSize() else with(androidx.compose.ui.platform.LocalDensity.current) { Modifier.align(androidx.compose.ui.AbsoluteAlignment.TopLeft).absoluteOffset(s!!.left.toDp(), s.top.toDp()).size(s.width.toDp(), s.height.toDp()) }
        .then(if (tv) Modifier else Modifier.clickable { if (p.state == On.Failed) p.retry() else { walk = walk.ifEmpty { rows }; full = true; bar = true } }))
      if (f && !Device.small) Full(p!!)
    }
  }

  private var spot by mutableStateOf<androidx.compose.ui.geometry.Rect?>(null)
  /** Keeps the place of the small picture in the page. */
  @Composable private fun Spot(m: Modifier) {
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { spot = null } }
    Box(m.onGloballyPositioned { spot = androidx.compose.ui.geometry.Rect(it.positionInRoot(), androidx.compose.ui.geometry.Size(it.size.width.toFloat(), it.size.height.toFloat())) })
  }
  @Composable private fun Video(p: LivePlay, modifier: Modifier) = Box(modifier.background(Color.Black)) {
    AndroidView({ c -> androidx.media3.ui.PlayerView(c).apply { useController = false; setShutterBackgroundColor(android.graphics.Color.BLACK); isFocusable = false; subtitleView?.visibility = android.view.View.GONE; player = p.exo } }, Modifier.fillMaxSize(), onRelease = { it.player = null }) { v -> if (v.player !== p.exo) v.player = p.exo; v.keepScreenOn = p.state != On.Idle && p.state != On.Failed }
    // Older Androids cut a hole in the window where only video is seen, and words drawn there would vanish; an ordinary view on top prevents it.
    AndroidView({ c -> android.view.View(c).apply { setWillNotDraw(false) } }, Modifier.fillMaxSize())
    if (p.state == On.Joining || p.state == On.Cut) Busy(Modifier.align(Alignment.Center))
    if (p.state == On.Failed) T(L.chFailed, body, modifier = Modifier.align(Alignment.Center))
  }
  private fun said(p: LivePlay) = when (p.state) { On.Joining -> L.connecting; On.Cut -> L.chCut; On.Failed -> L.chFailed; On.Playing -> if (p.height > 0) "\u2066${p.height}p\u2069" else ""; else -> "" }

  @Composable private fun Programs(c: Channel?) {
    LaunchedEffect(c?.key) { guide = emptyList(); if (c != null) { delay(500); while (true) { guide = Live.guide(c); delay(60_000) } } }
    val t = System.currentTimeMillis()
    guide.filter { it.end > t }.take(2).forEachIndexed { i, x -> Column { Small("${if (i == 0 && x.start <= t) L.nowOn else L.then} · \u2066${hour(x.start)} – ${hour(x.end)}\u2069"); T(x.title, body, lines = 2) } }
  }

  // ---- TV --------------------------------------------------------------------------------------------
  @Composable private fun Tv(l: List<TvList>) = Box(Modifier.fillMaxSize()) {
    val g = groups; val p = player; val rtl = isRtl(); val kinds = listOf("live" to L.live, "movie" to L.films, "series" to L.series, "anime" to L.cats.first { it.first == "anime" }.second)
    val hasRows = if (kind == "live" || seeking) rows.isNotEmpty() else works.isNotEmpty()
    val at = when { seeking && zone == "groups" -> "field"; g.isNullOrEmpty() && !seeking && zone != "words" -> "none"; zone == "rows" && !hasRows -> if (seeking) "field" else "groups"; else -> zone }
    val words = kinds.map { it.second } + listOf(L.search, L.lists)
    val chosen = if (seeking) 4 else kinds.indexOfFirst { it.first == kind }
    fun leaveSearch() { seeking = false; typing = false; q = ""; zone = "groups" }
    OnRemote(at == "words") { x, _ ->
      when (x) {
        Go.Left, Go.Right -> word = (word + x.step(rtl)).coerceIn(0, words.size - 1)
        Go.Down -> zone = "groups"
        Go.Ok -> when (word) { in 0..3 -> { leaveSearch(); if (kinds[word].first != kind) { kind = kinds[word].first; groups = null; group = null } }; 4 -> { kind = "live"; seeking = true; zone = "groups"; rows = emptyList(); typing = true }; else -> Nav.open(ListsPage()) }
        else -> {}
      }
      true
    }
    OnRemote(at == "field" && !typing) { x, _ -> when (x) { Go.Up -> { word = 4; zone = "words" }; Go.Down -> if (hasRows) zone = "rows"; Go.Ok -> typing = true; else -> {} }; true }
    OnBack(at == "rows") { if (heart) heart = false else zone = "groups" }
    OnBack(at == "field" && !typing) { leaveSearch() }
    Column(Modifier.fillMaxSize().padding(top = 4.6.u)) {
      Row(Modifier.fillMaxWidth(), Arrangement.Center, Alignment.CenterVertically) { Words(words, if (at == "words") word else -1, chosen = chosen); if (Live.busy.isNotEmpty()) Busy(Modifier.padding(start = 3.2.u).size(3.6.u)) }
      val up = { word = chosen; zone = "words" }
      if (at == "none" || g.isNullOrEmpty() && !seeking) {
        Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) { if (g == null || Live.busy.isNotEmpty() && l.isNotEmpty()) { Busy(); OnRemote(at == "none") { x, _ -> if (x == Go.Up) up(); true } } else None(l, at == "none", up) }
        return@Column
      }
      Row(Modifier.fillMaxSize().padding(horizontal = edge).padding(top = 4.6.u), Arrangement.spacedBy(3.2.u)) {
        if (!seeking) {
          val gs = g.orEmpty(); val i = gs.indexOfFirst { it.id() == group?.id() }.coerceAtLeast(0)
          key(kind) { Down(gs.size, { i }, { group = gs[it] }, at == "groups", { if (it > 0 && hasRows) zone = "rows" }, { if (hasRows) zone = "rows" }, Modifier.weight(0.3f).fillMaxHeight(), onTop = up, key = { gs[it].id() }) { n, on, here -> val x = gs[n]; Entry(Face(label(x), value = if (x.count > 0) "${x.count}" else "", mark = here && !on), on) {} } }
        } else Column(Modifier.weight(0.3f)) { Field(q, L.channelHint, at == "field", typing, { typing = it }, Modifier, { q = it }) { zone = "rows" } }
        if (kind == "live" || seeking) {
          val gid = if (seeking) "?" else group?.id().orEmpty(); val c = { (places[gid] ?: 0).coerceIn(0, (rows.size - 1).coerceAtLeast(0)) }
          Box(Modifier.weight(0.38f).fillMaxHeight()) { key(gid, rows.firstOrNull()?.key) { Down(rows.size, c, { places[gid] = it; heart = false }, at == "rows", { if (it > 0) heart = true else if (heart) heart = false else zone = "groups" }, { if (heart) fav(rows[it]) else press(rows[it]) }, Modifier.fillMaxSize(), onTop = { if (seeking) zone = "groups" else up() }) { n, on, _ -> rows.getOrNull(n)?.let { Row1(it, on, p, heart = on && heart) } } } }
          Column(Modifier.weight(0.4f).fillMaxHeight(), Arrangement.spacedBy(2.2.u)) {
            TvSide(at == "rows", c)
          }
        } else Box(Modifier.weight(0.81f).fillMaxHeight()) { key(group?.id()) { Works(at == "rows", up) } }
      }
    }
  }

  /** The picture and what the channel under the remote is; only this follows the remote through the channels. */
  @Composable private fun TvSide(inRows: Boolean, c: () -> Int) {
    val p = player; val cur = rows.getOrNull(c())
    val on = p?.takeIf { it.state != On.Idle }
    if (on != null) Spot(Modifier.fillMaxWidth().aspectRatio(16f / 9)) else Box(Modifier.fillMaxWidth().aspectRatio(16f / 9).clip(round()).background(Ink.card), Alignment.Center) { cur?.pic?.let { Logo(it, Modifier.size(30.u, 17.u)) } ?: Icon(Ic.tv, null, Modifier.size(9.u), Ink.dim) }
    val shown = if (inRows) cur else on?.ch ?: cur
    if (shown != null) { Row(horizontalArrangement = Arrangement.spacedBy(2.2.u)) { T(shown.name, sect, bold = true, modifier = Modifier.weight(1f, false).alignByBaseline()); if (on != null && on.ch?.key == shown.key) Small(said(on), modifier = Modifier.alignByBaseline()) }; Programs(shown) }
  }

  @Composable private fun None(l: List<TvList>, active: Boolean, up: () -> Unit) {
    if (l.isEmpty() || l.none { it.kind == "xtream" } && kind != "live") Notice(if (kind == "live") L.noLists else L.emptyHere, if (kind == "live") L.noListsNote else L.needXtream, listOf(L.addM3u to { Nav.open(ListsPage("m3u")) }, L.addXtream to { Nav.open(ListsPage("xt")) }, L.exts to { Nav.open(ListsPage("ext")) }).filter { kind == "live" || it.first == L.addXtream }, active, onTop = up)
    else Notice(L.emptyHere, l.firstNotNullOfOrNull { x -> Live.errors[x.id]?.let { "${x.name}: ${L.badList} ($it)" } } ?: "", listOf(L.renew to { l.forEach { Live.renew(it.id) } }, L.lists to { Nav.open(ListsPage()) }), active, onTop = up)
  }

  @Composable private fun Logo(url: String, m: Modifier) = coil.compose.AsyncImage(url, null, m, contentScale = ContentScale.Fit)

  /** A channel line: its logo without a box, its name and what is on. */
  @Composable private fun Row1(c: Channel, sel: Boolean, p: LivePlay?, onFav: (() -> Unit)? = null, heart: Boolean = false, onClick: () -> Unit = {}) {
    Count("channel")
    val on by remember(c.key, p) { derivedStateOf { p?.ch?.key == c.key && p.state != On.Idle } }; val tv = LocalUi.current.tv
    val mine by remember(c.key) { derivedStateOf { c.key in favs } }; val said by remember(c.key) { derivedStateOf { now[c.key] } }
    Row(Modifier.fillMaxWidth().then(if (tv && sel) Modifier.clip(round()).background(if (heart) Ink.high else Color.White) else Modifier).tap(onClick).padding(horizontal = pick(4.6, 2.2).u, vertical = pick(2.2, 1.4).u), Arrangement.spacedBy(pick(3.2, 2.2).u), Alignment.CenterVertically) {
      Box(Modifier.size(pick(13.0, 8.4).u, pick(8.4, 5.4).u), Alignment.Center) { if (c.pic != null) Logo(c.pic, Modifier.fillMaxSize()) else Icon(Ic.tv, null, Modifier.size(pick(5.0, 3.6).u), Ink.dim) }
      Column(Modifier.weight(1f)) { T(c.name, body, if (tv && sel && !heart) Ink.bg else if (on) Ink.accentText else if (sel || !tv) Color.White else Ink.soft, bold = on || tv && sel); said?.let { Small(it, color = if (tv && sel && !heart) Ink.dark else Ink.dim) } }
      if (tv) { val fav = mine; if (fav || sel) Icon(if (fav) Ic.heartOn else Ic.heart, L.favCh, Modifier.clip(androidx.compose.foundation.shape.CircleShape).background(if (heart) Color.White else Color.Transparent).padding(0.8.u).size(3.4.u), if (heart && !fav) Ink.bg else if (fav) (if (heart || sel) Ink.accent else Ink.accentText) else if (sel) Ink.dark else Ink.dim) } else Icon(if (mine) Ic.heartOn else Ic.heart, L.favCh, Modifier.clip(round()).clickable { onFav?.invoke() }.padding(3.2.u).size(5.4.u), if (mine) Ink.accentText else Ink.dim)
    }
  }

  @Composable private fun Works(active: Boolean, up: () -> Unit) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val tv = LocalUi.current.tv; val side = if (tv) 0.u else edge
    val n = ((maxWidth - side * 2 + gap) / (pick(28.0, 22.0).u + gap)).toInt().coerceAtLeast(3); val w = (maxWidth - side * 2 - gap * (n - 1)) / n; val h = w * 1.5f
    val st = pads.getOrPut(group?.id().orEmpty()) { PadState() }; val list = works; val rowsOf = remember(list, n) { list.chunked(n).map { it.toImmutableList() } }
    Column {
      Pad(st, remember(rowsOf, h) { rowsOf.mapIndexed { r, l -> Line("$r", l.size, "grid", { Nav.title(l[it]) }) { s -> GridRow(l, false, h, s, side) } } }, Modifier.weight(1f).fillMaxWidth(), active, PaddingValues(bottom = 7.u), gap, onSide = { if (it < 0) zone = "groups" }, onTop = up)
      if (tv) WorkName(rowsOf, st)
    }
  }
  @Composable private fun WorkName(rowsOf: List<ImmutableList<Item>>, st: PadState) {
    val i by remember(rowsOf, st) { derivedStateOf { rowsOf.getOrNull(st.at?.toIntOrNull() ?: 0)?.let { l -> l.getOrNull((st.cols["grid"] ?: 0).coerceAtMost(l.size - 1)) } } }
    T(i?.let { listOf(it.title, it.year?.toString().orEmpty()).filter { x -> x.isNotEmpty() }.joinToString(" · ") }.orEmpty(), body, bold = true, modifier = Modifier.padding(vertical = 2.2.u))
  }

  // ---- Full screen, TV and phone ---------------------------------------------------------------------
  @Composable private fun BoxScope.Full(p: LivePlay) {
    val tv = LocalUi.current.tv; val rtl = isRtl(); val c = aim ?: p.ch
    LaunchedEffect(bar, barWord, c?.key, p.state, side) { if (bar && !side && p.state == On.Playing) { delay(5000); bar = false; barWord = 0 } }
    val acts = buildList<Pair<String, () -> Unit>> {
      add(L.channels to { side = true })
      if (c != null) add((if (c.key in favs) L.favChDrop else L.favChAdd) to { fav(c) })
      add(L.chCopy to { p.ch?.let { x -> scope.launch { val o = withContext(Device.work) { Live.copies(x) }.firstOrNull(); if (o != null) live().play(o) else CommonActivity.showToast(L.noCopy) } } })
      add(L.retry to { p.retry() })
    }
    OnBack { full = false; bar = false; side = false }
    OnBack(tv && bar && !side) { bar = false; barWord = 0 }
    OnRemote(!side) { g, _ ->
      when (g) {
        Go.Up -> step(-1); Go.Down -> step(1)
        Go.Left, Go.Right -> if (bar) barWord = (barWord + g.step(rtl)).coerceIn(0, acts.size - 1) else bar = true
        Go.Ok -> if (bar) acts[barWord.coerceIn(0, acts.size - 1)].second() else bar = true
        else -> bar = true
      }
      true
    }
    if (!tv) Box(Modifier.fillMaxSize().clickable(null, null) { bar = !bar })
    if (bar && !side) Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Ink.veil, Ink.veil))).padding(horizontal = pick(4.6, 7.0).u).padding(top = 12.u, bottom = 4.6.u), Arrangement.spacedBy(1.4.u)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.2.u)) { c?.pic?.let { Logo(it, Modifier.size(12.u, 7.u)) }; T(c?.name.orEmpty(), head, bold = true, modifier = Modifier.weight(1f, false)); Small(if (aim == null) said(p) else "") }
      Programs(c)
      if (tv) Words(acts.map { it.first }, barWord, Modifier.padding(top = 2.2.u), space = 7.u)
      else Row(Modifier.padding(top = 0.8.u), Arrangement.spacedBy(gap)) { Btn("", false, icon = Ic.back) { full = false; bar = false }; acts.forEach { a -> Btn(a.first, false) { a.second() } } }
    }
    if (side) {
      OnBack { side = false }
      if (!tv) Box(Modifier.fillMaxSize().clickable(null, null) { side = false })
      Box(Modifier.align(Alignment.CenterStart).fillMaxHeight().fillMaxWidth(if (tv) 0.34f else 0.42f).background(Ink.veil).padding(top = 4.6.u, start = 3.2.u)) {
        var here by remember { mutableIntStateOf(walk.indexOfFirst { it.key == p.ch?.key }.coerceAtLeast(0)) }
        Down(walk.size, { here }, { here = it }, true, {}, { val x = walk[it]; side = false; bar = true; live().play(x) }, Modifier.fillMaxSize()) { n, on, _ -> Row1(walk[n], on, p, { fav(walk[n]) }) { side = false; live().play(walk[n]) } }
      }
    }
  }

  // ---- Phone and tablet ------------------------------------------------------------------------------
  @Composable private fun Phone(l: List<TvList>) {
    val p = player
    val kinds = listOf("live" to L.live, "movie" to L.films, "series" to L.series, "anime" to L.cats.first { it.first == "anime" }.second)
    OnBack(seeking) { seeking = false; q = "" }
    Column(Modifier.screen()) {
      if (p != null && p.state != On.Idle && kind == "live") {
        Spot(Modifier.fillMaxWidth().then(if (LocalUi.current.wide) Modifier.fillMaxHeight(0.5f) else Modifier.aspectRatio(16f / 9)))
        Column(Modifier.padding(horizontal = edge, vertical = 2.2.u), Arrangement.spacedBy(1.4.u)) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.2.u)) { T(p.ch?.name.orEmpty(), head, bold = true, modifier = Modifier.weight(1f)); Small(said(p)); Icon(Ic.full, L.fill, Modifier.clip(round()).clickable { full = true; bar = true }.padding(3.2.u).size(5.6.u), Ink.text) }
          Programs(p.ch)
        }
      }
      if (seeking) Row(Modifier.padding(horizontal = edge, vertical = 3.2.u), Arrangement.spacedBy(gap), Alignment.CenterVertically) { Icon(Ic.back, L.home, Modifier.clip(round()).clickable { seeking = false; q = "" }.padding(2.2.u).size(6.u), Ink.text); Field(q, L.channelHint, false, typing, { typing = it }, Modifier.weight(1f), { q = it }) {} }
      else {
        Row(Modifier.fillMaxWidth().padding(horizontal = edge, vertical = 3.2.u), Arrangement.spacedBy(gap), Alignment.CenterVertically) {
          Head(L.liveTv, Modifier.weight(1f, false)); if (Live.busy.isNotEmpty()) Busy(Modifier.size(5.u)); Box(Modifier.weight(1f))
          if (kind == "live") Icon(Ic.search, L.search, Modifier.clip(round()).clickable { seeking = true; rows = emptyList() }.padding(3.2.u).size(6.4.u), Ink.text)
          Icon(Ic.gear, L.lists, Modifier.clip(round()).clickable { Nav.open(ListsPage()) }.padding(3.2.u).size(6.4.u), Ink.text)
        }
        Pills(kinds.map { it.second }, kinds.indexOfFirst { it.first == kind }) { if (kinds[it].first != kind) { kind = kinds[it].first; groups = null; group = null } }
        val g = groups.orEmpty()
        if (g.isNotEmpty()) LazyRowOf(g)
        else { Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) { if (groups == null || Live.busy.isNotEmpty() && l.isNotEmpty()) Busy() else None(l, true) {} }; return@Column }
      }
      if (kind == "live" || seeking) key(if (seeking) "?" else group?.id()) { LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(horizontal = edge / 3, vertical = 0.8.u)) { items(rows, { it.key }, { "channel" }) { c -> Row1(c, false, p, { fav(c) }) { walk = rows; press(c) } } } }
      else Box(Modifier.weight(1f)) { key(group?.id()) { Works(false) {} } }
    }
  }
  /** The groups of a list, as plain words under the choices. */
  @Composable private fun LazyRowOf(g: List<Group>) {
    val i = g.indexOfFirst { it.id() == group?.id() }.coerceAtLeast(0)
    androidx.compose.foundation.lazy.LazyRow(Modifier.fillMaxWidth().padding(top = 2.2.u), remember(kind) { androidx.compose.foundation.lazy.LazyListState((i - 1).coerceAtLeast(0)) }, PaddingValues(horizontal = edge)) {
      items(g, { it.id() }, { "group" }) { x -> val on = x.id() == group?.id(); Column(Modifier.clickable { group = x }.padding(horizontal = 2.2.u, vertical = 1.4.u).width(IntrinsicSize.Max), Arrangement.spacedBy(0.8.u)) { T(label(x), body, if (on) Color.White else Ink.dim, bold = on); Box(Modifier.fillMaxWidth().height(0.6.u).background(if (on) Ink.accent else Color.Transparent)) } }
    }
  }
}
