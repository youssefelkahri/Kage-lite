package app.kagem.ui

import androidx.compose.runtime.remember
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.height
import androidx.compose.ui.draw.clip
import app.kagem.engine.World
import app.kagem.engine.Starter
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.gestures.animateScrollBy
import app.kagem.core.Errors
import app.kagem.core.Backup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.kagem.BuildConfig
import app.kagem.core.Db
import app.kagem.core.Device
import app.kagem.core.Prefs
import app.kagem.engine.Engine
import app.kagem.engine.Listed
import app.kagem.live.Live
import app.kagem.live.TvList
import com.lagradost.cloudstream3.CommonActivity
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A page of sections: two columns on TV; on a phone either one section at a time ([tabs]) or all of them one below the other. */
@Composable fun Sections(title: String, st: SplitState, sections: List<Pair<String, String>>, active: Boolean, busy: Boolean = false, tabs: Boolean = true, back: Boolean = true, lines: (String) -> List<Line>) {
  if (LocalUi.current.tv) {
    Split(title, st, sections, active, busy, { k -> lines(k).any { it.count > 0 } }) { k, on, out ->
      androidx.compose.runtime.key(k) { Pad(st.pad(k), lines(k), Modifier.fillMaxSize(), on, PaddingValues(bottom = 10.u), 0.4.u, onSide = out) }
    }
    return
  }
  val at = st.side.at?.takeIf { k -> sections.any { it.first == k } } ?: sections.first().first
  Column(Modifier.screen(), horizontalAlignment = Alignment.CenterHorizontally) {
    Row(Modifier.fillMaxWidth().padding(horizontal = edge, vertical = 4.6.u), Arrangement.spacedBy(gap), Alignment.CenterVertically) { if (back) Back(); Head(title); if (busy) Busy(Modifier.size(5.u)) }
    if (tabs) Pills(sections.map { it.second }, sections.indexOfFirst { it.first == at }, Modifier.padding(bottom = 3.2.u)) { st.side.at = sections[it].first }
    val all = if (tabs) lines(at) else sections.flatMap { (k, n) -> listOf(Line("sect:$k", 0) { T(n, body, Ink.accentText, true, modifier = Modifier.padding(horizontal = 2.2.u).padding(top = 4.6.u, bottom = 2.2.u)) }) + block(lines(k)) }
    Pad(st.pad(if (tabs) at else ""), all, Modifier.widthIn(max = 130.u).fillMaxSize(), pad = if (tabs) PaddingValues(start = SIDE.u, end = SIDE.u, bottom = 10.u) else PaddingValues(start = SIDE.u, end = SIDE.u, bottom = 10.u), space = if (tabs) 0.6.u else 0.u)
  }
}
/** Lines of a phone list start where the page's title does. */
private const val SIDE = 2.3
/** The lines of one section, with a thin line between them. */
private fun block(l: List<Line>) = l.mapIndexed { i, x -> x.on(if (l.size == 1) Edge.Only else when (i) { 0 -> Edge.First; l.lastIndex -> Edge.Last; else -> Edge.Mid }) }
internal fun say(k: String, s: String, red: Boolean = false) = Line(k, 0) { T(s, body, if (red) Ink.bad else Ink.dim, lines = 4, modifier = Modifier.padding(horizontal = 2.2.u, vertical = 2.2.u)) }
internal fun row(k: String, n: String, v: String = "", note: String = "", badge: String? = null, button: Boolean = false, more: Boolean = false, go: () -> Unit) = Line(k, ok = { go() }, face = Face(n, note, v, more = more, badge = badge, button = button))

/** A text box and the button that sends it. */
private class Box1 { var q by mutableStateOf(""); var typing by mutableStateOf(false) }
private fun box(k: String, b: Box1, hint: String, onDone: () -> Unit, onChange: () -> Unit = {}) = Line(k, ok = { b.typing = true }) { s -> Field(b.q, hint, s >= 0, b.typing, { b.typing = it }, Modifier.padding(horizontal = 2.2.u, vertical = 0.8.u), { b.q = it; onChange() }, onDone) }
private fun send(k: String, n: String, go: () -> Unit) = Line(k, ok = { go() }) { s -> if (LocalUi.current.tv) Entry(Face(n), s >= 0) { go() } else Box(Modifier.padding(horizontal = 2.2.u, vertical = 2.2.u)) { Btn(n, false, true, modifier = Modifier.fillMaxWidth()) { go() } } }

/** Lists of extensions and what happens to each of them; the same on the store page and in a repository of its own. */
private class Shop(val scope: kotlinx.coroutines.CoroutineScope) {
  val box = Box1()
  var kind by mutableStateOf("")
  val doing = mutableStateMapOf<String, String>()
  /** What was installed when the list was first shown: a new one keeps its place, so the remote stays where it is. */
  private var before: Set<String>? = null
  private suspend fun put(l: Listed, repo: Db.Repo?) {
    doing[l.id] = "…"
    try { if (repo != null) withContext(Device.work) { if (Db.repos().none { it.url == repo.url }) Db.addRepo(repo) }; Engine.install(l); doing.remove(l.id) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { doing[l.id] = "${L.badInstall}: ${e.message}" }
  }
  fun put(l: List<Listed>, repo: Db.Repo? = null) { scope.launch { l.filter { doing[it.id] != "…" }.forEach { put(it, repo) } } }

  /** Kinds, search, then the extensions; the remote starts on the kinds, never in the text box. */
  fun lines(all: List<Listed>, have: Map<String, Db.Ext>, names: Map<String, String>, repo: Db.Repo? = null): List<Line> = buildList {
    val kinds = L.kindsAll.filter { k -> k.first.isEmpty() || all.any { k.first in it.kinds } }
    if (kinds.size > 2) add(Line("kinds", kinds.size, ok = { kind = kinds[it].first }) { s ->
      if (LocalUi.current.tv) Words(kinds.map { it.second }, s, Modifier.padding(horizontal = (2.2 - WORD).u, vertical = 0.8.u), kinds.indexOfFirst { it.first == kind }.coerceAtLeast(0), 4.u)
      else Pills(kinds.map { it.second }, kinds.indexOfFirst { it.first == kind }.coerceAtLeast(0), Modifier.padding(vertical = 0.8.u), 3.2.u) { kind = kinds[it].first }
    })
    if (all.size > 8) add(box("find", box, L.storeFind, {}))
    val q = box.q.trim()
    val now = all.filter { (kind.isEmpty() || kinds.none { k -> k.first == kind } || kind in it.kinds) && (q.isEmpty() || it.name.contains(q, true) || it.id.contains(q, true)) }
    val fresh = now.filter { it.id !in have && it.status != 0 }
    if (fresh.size > 1 && q.isEmpty()) add(row("all", L.installAll, "${fresh.size}") { put(fresh, repo) })
    val old = before ?: have.keys.toSet().also { if (all.isNotEmpty()) before = it }
    now.sortedBy { (if (it.id in old) 2 else 0) + if (it.status == 0) 1 else 0 }.forEach { l ->
      val mine = l.id in have; val d = doing[l.id]
      val note = d?.takeIf { it != "…" } ?: listOf(if (l.status == 0) L.down else "", names[l.repo].orEmpty(), l.lang.uppercase(), "v${l.version}", l.about).filter { it.isNotBlank() }.joinToString(" · ")
      add(row(l.id, l.name, if (d == "…") "…" else if (mine) L.hasIt else L.install, note, l.icon, !mine) { if (!mine) put(listOf(l), repo) })
    }
    if (all.isNotEmpty() && now.isEmpty()) add(say("nothing", L.nothing))
  }
}

class ExtPage(link: String = "") : Page() {
  private val box = Box1().apply { q = link }
  private val shop = Shop(scope)
  private var busy by mutableStateOf(false)
  private var error by mutableStateOf("")
  private var repos by mutableStateOf<List<Db.Repo>?>(null)
  private var exts by mutableStateOf<List<Db.Ext>>(emptyList())
  private var listed by mutableStateOf<List<Listed>?>(null)
  private val bad = mutableStateMapOf<String, String>()
  private var open by mutableStateOf<Any?>(null)
  private var sure by mutableStateOf<Any?>(null)
  private val st = SplitState(if (link.isEmpty()) null else "repo").apply { inside = link.isNotEmpty(); pad("repo").at = if (link.isEmpty()) null else "add" }

  private fun add() {
    if (busy || box.q.isBlank()) return
    busy = true; error = ""
    scope.launch {
      try { Engine.addRepo(box.q); box.q = ""; listed = null; st.side.at = "more" } catch (e: Exception) { error = if (e.message == "code") L.badCode else "${L.badRepo} (${e.message})" }
      busy = false
    }
  }
  private suspend fun ask(r: List<Db.Repo>) {
    val got = r.map { x -> scope.async { try { bad.remove(x.url); Engine.list(x) } catch (e: Exception) { bad[x.url] = e.message ?: e.toString(); emptyList() } } }.awaitAll().flatten()
    listed = got.groupBy { it.id }.map { (_, l) -> l.maxBy { it.version } }.sortedBy { it.name.lowercase() }
  }

  @Composable override fun Show() {
    WhileFront(Db.version) { withContext(Device.work) { Db.repos() to Db.exts() }.let { repos = it.first; exts = it.second } }
    LaunchedEffect(repos, Prefs.adult) { repos?.let { ask(it) } }
    val have = remember(exts) { exts.associateBy { it.id } }; val all = listed.orEmpty(); val r = repos ?: return
    val icons = remember(all) { all.associate { it.id to it.icon } }; val old = remember(all, have) { all.filter { l -> have[l.id]?.let { l.version > it.version && it.repo == l.repo } == true } }
    Box {
      Sections(L.exts, st, listOfNotNull("have" to "${L.installed} (${exts.size})", "more" to L.store, "repo" to "${L.repos} (${r.size})", if (old.isEmpty()) null else "new" to "${L.updates} (${old.size})"), open == null && sure == null, busy || shop.doing.values.any { it == "…" } || Starter.running && !Starter.offline || r.isNotEmpty() && listed == null) { k ->
        when (k) {
          "have" -> (if (Starter.running) listOf(say("run", if (Starter.offline) L.waitNet else "${L.putting}: ${L.count(Starter.done, Starter.total)}")) else emptyList()) + (if (exts.isEmpty() && !Starter.running) listOf(say("none", L.noExtNote), send("store", L.openStore) { st.side.at = "more"; st.inside = false }) else exts.map { e ->
            val b = Engine.broken[e.id]
            row(e.id, e.name, if (e.on) L.on else L.off, b?.let { "${L.broken}: $it" } ?: "v${e.version}", e.icon.ifEmpty { icons[e.id].orEmpty() }) { open = e }
          })
          "more" -> buildList {
            bad.forEach { (u, m) -> add(say("bad:$u", "${L.badRepo}: ${r.firstOrNull { it.url == u }?.name ?: u} ($m)", true)) }
            addAll(shop.lines(all, have, r.associate { it.url to it.name }))
            add(row("world", L.world, more = true) { Nav.open(WorldPage()) })
          }
          "repo" -> buildList {
            r.forEach { x -> add(row(x.url, x.name, L.remove, x.url) { sure = x }) }
            add(Line("head", 0) { Sect(L.addRepo, Modifier.padding(horizontal = 2.2.u).padding(top = 4.6.u)) })
            add(box("field", box, L.repoHint, ::add) { error = "" }); add(send("add", L.add, ::add))
            if (error.isNotEmpty()) add(say("error", error, true))
          }
          else -> listOf(row("all", L.updateAll, "${old.size}") { shop.put(old) }) + old.map { l -> row(l.id, l.name, if (shop.doing[l.id] == "…") "…" else L.update, shop.doing[l.id]?.takeIf { it != "…" } ?: "\u2066${have[l.id]?.version} → ${l.version}\u2069") { shop.put(listOf(l)) } }
        }
      }
      (open as? Db.Ext)?.let { o ->
        val set = Engine.settingsOf(o.id)
        val acts = buildList<Pair<String, () -> Unit>> {
          if (set != null) add(L.extSettings to { try { app.kagem.core.Popups.allow(); set(CommonActivity.activity!!) } catch (e: Throwable) { CommonActivity.showToast(e.toString(), 1) } })
          add((if (o.on) L.turnOff else L.turnOn) to { scope.launch { Engine.enable(o.id, !o.on) } })
          val n = exts.indexOfFirst { it.id == o.id }
          if (n > 0) { add(L.toTop to { scope.launch { Engine.move(o.id, Int.MIN_VALUE) } }); add(L.upOne to { scope.launch { Engine.move(o.id, -1) } }) }
          if (n in 0 until exts.size - 1) add(L.downOne to { scope.launch { Engine.move(o.id, 1) } })
          add(L.remove to { sure = o })
        }
        Panel(o.name, acts.map { it.first }, onClose = { open = null }) { open = null; acts[it].second() }
      }
      sure?.let { x -> Sure("${L.removeQ} «${(x as? Db.Ext)?.name ?: (x as Db.Repo).name}»?", { sure = null }) { sure = null; if (x is Db.Ext) scope.launch { Engine.remove(x.id) } else scope.launch(Device.work) { Db.dropRepo((x as Db.Repo).url) } } }
    }
  }
}

/** Where channels come from: an M3U link, an Xtream account, or an installed live extension. */
class ListsPage(start: String? = null) : Page() {
  private val link = Box1(); private val name = Box1()
  private val host = Box1(); private val user = Box1(); private val pass = Box1(); private val name2 = Box1()
  private var busy by mutableStateOf(false)
  private var error by mutableStateOf("")
  private var lists by mutableStateOf<List<TvList>>(emptyList())
  private var open by mutableStateOf<TvList?>(null)
  private var sure by mutableStateOf<TvList?>(null)
  private val st = SplitState(start)

  private fun add(make: () -> TvList?) {
    if (busy) return
    val l = make() ?: return
    busy = true; error = ""
    scope.launch {
      try { Live.add(l); listOf(link, name, host, user, pass, name2).forEach { it.q = "" }; st.side.at = "have"; st.inside = false } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { error = "${L.badList} (${e.message})" }
      busy = false
    }
  }
  private fun m3u() = add { link.q.trim().takeIf { it.isNotEmpty() }?.let { Live.fromLink(it, name.q.trim()) } }
  private fun xtream() = add { if (host.q.isBlank() || user.q.isBlank() || pass.q.isBlank()) null else Live.account(host.q, user.q, pass.q, name2.q.trim()) }

  @Composable override fun Show() {
    WhileFront(Live.version) { lists = withContext(Device.work) { Live.lists() } }
    val exts = Engine.sources.filter { Live.isLive(it) }
    Box {
      Sections(L.lists, st, listOf("have" to L.lists, "m3u" to L.addM3u, "xt" to L.addXtream, "ext" to L.exts), open == null && sure == null, busy || Live.busy.isNotEmpty()) { k ->
        when (k) {
          "have" -> if (lists.isEmpty()) listOf(say("none", L.noListsNote)) else lists.map { l -> row(l.id, l.name, if (l.id in Live.busy) "…" else "${l.count}", Live.errors[l.id]?.let { "${L.badList} ($it)" } ?: when (l.kind) { "m3u" -> "M3U"; "xtream" -> "Xtream"; else -> L.exts }) { open = l } }
          "m3u" -> buildList {
            add(box("link", link, L.m3uHint, ::m3u) { error = "" }); add(box("name", name, L.nameHint, ::m3u)); add(send("add", if (busy) "${L.add}…" else L.add, ::m3u))
            if (error.isNotEmpty()) add(say("error", error, true))
          }
          "xt" -> buildList {
            add(box("host", host, L.hostHint, ::xtream) { error = "" }); add(box("user", user, L.userHint, ::xtream) { error = "" }); add(box("pass", pass, L.passHint, ::xtream) { error = "" }); add(box("name", name2, L.nameHint, ::xtream)); add(send("add", if (busy) "${L.add}…" else L.add, ::xtream))
            if (error.isNotEmpty()) add(say("error", error, true))
          }
          else -> if (exts.isEmpty()) listOf(say("none", L.noLiveExt), row("open", L.openExt) { Nav.open(ExtPage()) }) else exts.map { a -> val on = lists.any { it.id == "ext:${a.name}" }; row(a.name, a.name, if (on) L.on else L.off) { if (on) Live.drop("ext:${a.name}") else Live.turnOn(a) } }
        }
      }
      open?.let { l -> Panel(l.name, listOf(L.renew, L.remove), onClose = { open = null }) { open = null; if (it == 0) Live.renew(l.id) else sure = l } }
      sure?.let { l -> Sure("${L.removeQ} «${l.name}»?", { sure = null }) { sure = null; Live.drop(l.id) } }
    }
  }
}

private fun folder() = java.io.File(CommonActivity.activity?.getExternalFilesDir(null), Backup.NAME)
/** Reads a backup from the chosen file, or from the app's own folder; answers with what to tell the user. */
internal suspend fun restore(u: Uri?): String {
  val a = CommonActivity.activity!!
  if (u == null && !folder().exists()) throw java.io.IOException(L.noFile)
  val t = if (u == null) folder().readText() else (a.contentResolver.openInputStream(u) ?: throw java.io.IOException("file")).use { it.readBytes().decodeToString() }
  return Backup.read(t).let { if (it == 0) L.restored else "${L.restored} · $it ${L.notInst}" }
}

/** Repositories of other languages, from CloudStream's public list. */
class WorldPage : Page() {
  private var all by mutableStateOf<List<World.Head>?>(null)
  private var error by mutableStateOf(false)
  private val st = PadState()
  private fun load() { error = false; scope.launch { try { all = World.repos() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { error = true } } }
  init { load() }
  @Composable override fun Show() = Plain(L.world, st, all == null && !error) {
    if (error) listOf(say("error", L.noNet, true), row("again", L.retry) { load() })
    else all.orEmpty().map { h -> row(h.repo.url, h.repo.name, more = true, badge = h.icon) { Nav.open(RepoPage(h.repo)) } }
  }
}
/** The extensions of one repository; it is added by itself with the first one taken from it. */
class RepoPage(private val repo: Db.Repo) : Page() {
  private val shop = Shop(scope)
  private var all by mutableStateOf<List<Listed>?>(null)
  private var exts by mutableStateOf<Map<String, Db.Ext>>(emptyMap())
  private var error by mutableStateOf("")
  private val st = PadState()
  private fun load() { error = ""; scope.launch { try { all = Engine.list(repo) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { error = "${L.badRepo} (${e.message})" } } }
  init { load() }
  @Composable override fun Show() {
    WhileFront(Db.version) { exts = withContext(Device.work) { Db.exts().associateBy { it.id } } }
    Plain(repo.name, st, all == null && error.isEmpty() || shop.doing.values.any { it == "…" }) { if (error.isNotEmpty()) listOf(say("error", error, true), row("again", L.retry) { load() }) else if (all?.isEmpty() == true) listOf(say("none", L.nothing)) else shop.lines(all.orEmpty(), exts, emptyMap(), repo) }
  }
}
/** A page with one list under its name. */
@Composable internal fun Plain(title: String, st: PadState, busy: Boolean, lines: () -> List<Line>) = Column(if (LocalUi.current.tv) Modifier.fillMaxSize().padding(horizontal = 26.u).padding(top = 9.u) else Modifier.screen(), horizontalAlignment = Alignment.CenterHorizontally) {
  val tv = LocalUi.current.tv
  Row(Modifier.fillMaxWidth().padding(horizontal = if (tv) 3.2.u else edge, vertical = pick(4.6, 3.2).u), Arrangement.spacedBy(gap), Alignment.CenterVertically) { if (!tv) Back(); Head(title); if (busy) Busy(Modifier.size(pick(5.0, 4.6).u)) }
  Pad(st, lines(), Modifier.widthIn(max = 130.u).fillMaxSize(), pad = PaddingValues(start = if (tv) 0.u else SIDE.u, end = if (tv) 0.u else SIDE.u, bottom = 10.u), space = 0.6.u)
}

class SettingsPage : Page() {
  override val tab get() = true
  private var open by mutableStateOf("")
  private val st = SplitState()

  // ---- One file with everything: through Android's file page, or the app's own folder where a TV has none. ----
  private var busy by mutableStateOf(false)
  private fun work(f: suspend () -> String) { busy = true; scope.launch { val s = try { withContext(Device.work) { f() } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { if (e.message == "format") L.badFile else e.message ?: e.toString() }; busy = false; CommonActivity.showToast(s, 1) } }
  private fun saveTo(u: Uri?) = work { val a = CommonActivity.activity!!; val t = Backup.write(); if (u == null) folder().let { it.writeText(t); "${L.savedIn} ${it.path}" } else { (a.contentResolver.openOutputStream(u, "wt") ?: throw java.io.IOException("file")).use { it.write(t.toByteArray()) }; "${L.savedIn} ${Backup.NAME}" } }
  private fun loadFrom(u: Uri?) = work { restore(u) }
  private var save: () -> Unit = {}
  private var load: () -> Unit = {}

  @Composable override fun Show() = Box {
    val out = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { it?.let(::saveTo) }
    val into = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(::loadFrom) }
    save = { try { out.launch(Backup.NAME) } catch (_: Exception) { saveTo(null) } }
    load = { try { into.launch(arrayOf("*/*")) } catch (_: Exception) { loadFrom(null) } }
    val langs = listOf("" to L.auto, "ar" to "العربية", "en" to "English", "fr" to "Français")
    val devs = listOf("auto" to L.auto, "phone" to L.phone, "tv" to L.tv)
    val subs = listOf("ar" to "العربية", "en" to "English", "fr" to "Français", "off" to L.none)
    val steps = listOf(5, 10, 15, 30); val sizes = listOf(80, 100, 130, 160); val tall = listOf(0, 1080, 720, 480); val secs = listOf(0, 5, 10, 15, 20)
    val forms = listOf("auto" to L.auto, "hls" to "HLS (m3u8)", "ts" to "MPEG-TS")
    fun high(n: Int) = if (n == 0) L.best else "${L.upTo} \u2066${n}p\u2069"
    fun wait(n: Int) = if (n == 0) L.normal else "$n ${L.sec}"
    Sections(L.settings, st, listOf("gen" to L.general, "ext" to L.exts, "play" to L.playerS, "subs" to L.subs, "live" to L.liveTv, "data" to L.data), open.isEmpty(), tabs = false, back = false) { k ->
      when (k) {
        "gen" -> listOfNotNull(row("lang", L.lang, langs.first { it.first == Prefs.lang }.second) { open = "lang" }, row("dev", L.screen, devs.first { it.first == Prefs.device }.second) { open = "dev" }, row("intro", L.intro, if (Prefs.intro) L.on else L.off) { Prefs.intro = !Prefs.intro }, if (Prefs.intro) row("introSound", L.introSound, if (Prefs.introSound) L.on else L.off) { Prefs.introSound = !Prefs.introSound } else null, row("about", L.about, BuildConfig.VERSION_NAME, more = true) { Nav.open(AboutPage()) })
        "ext" -> listOfNotNull(row("exts", L.manage, more = true) { Nav.open(ExtPage()) }, if (Starter.total == 0) null else row("begin", L.suggested, if (Starter.running) L.count(Starter.done, Starter.total) else "", if (Starter.running && Starter.offline) L.waitNet else L.suggestedNote) { Starter.begin(!Starter.running) }, row("auto", L.autoExt, if (Prefs.autoExt) L.itself else L.byHandSet) { Prefs.autoExt = !Prefs.autoExt }, row("adult", L.adult, if (Prefs.adult) L.yes else L.no) { Prefs.adult = !Prefs.adult; Engine.publish() })
        "play" -> listOf(row("seek", L.seek, "${Prefs.seek} ${L.sec}") { open = "seek" }, row("next", L.autoNext, if (Prefs.autoNext) L.itself else L.byMe) { Prefs.autoNext = !Prefs.autoNext }, row("high", L.quality, high(Prefs.quality)) { open = "high" })
        "subs" -> listOf(row("subl", L.subLang, subs.first { it.first == Prefs.subLang }.second) { open = "subl" }, row("size", L.textSize, "${Prefs.subSize}%") { open = "size" }, row("back", L.subBack, if (Prefs.subBack) L.soft else L.nothingBack) { Prefs.subBack = !Prefs.subBack })
        "live" -> listOf(row("lists", L.lists, more = true) { Nav.open(ListsPage()) }, row("form", L.format, forms.first { it.first == Prefs.liveFormat }.second) { open = "form" }, row("buf", L.buffer, wait(Prefs.liveBuffer)) { open = "buf" })
        else -> listOf(row("save", L.saveAll, if (busy) "…" else "", L.saveNote) { if (!busy) save() }, row("load", L.loadAll) { if (!busy) open = "load" }, row("log", L.log, more = true) { Nav.open(LogPage()) },
          row("hist", L.clearHist) { open = "hist" }, row("cache", L.clearCache) { open = "cache" })
      }
    }
    val shut = { open = "" }
    @Composable fun <X> pick(title: String, l: List<Pair<X, String>>, now: X, f: (X) -> Unit) = Panel(title, l.map { it.second }, l.indexOfFirst { it.first == now }, onClose = shut) { shut(); f(l[it].first) }
    when (open) {
      "lang" -> pick(L.lang, langs, Prefs.lang) { Prefs.lang = it }
      "dev" -> pick(L.screen, devs, Prefs.device) { Prefs.device = it; Device.refresh() }
      "seek" -> pick(L.seek, steps.map { it to "$it ${L.sec}" }, Prefs.seek) { Prefs.seek = it }
      "high" -> pick(L.quality, tall.map { it to high(it) }, Prefs.quality) { Prefs.quality = it }
      "subl" -> pick(L.subLang, subs, Prefs.subLang) { Prefs.subLang = it }
      "size" -> pick(L.textSize, sizes.map { it to "$it%" }, Prefs.subSize) { Prefs.subSize = it }
      "form" -> pick(L.format, forms, Prefs.liveFormat) { Prefs.liveFormat = it }
      "buf" -> pick(L.buffer, secs.map { it to wait(it) }, Prefs.liveBuffer) { Prefs.liveBuffer = it }
      "load" -> Sure(L.loadQ, shut) { shut(); load() }
      "hist" -> Sure(L.clearQ, shut) { shut(); scope.launch(Device.work) { Db.clearWatch() } }
      "cache" -> Sure(L.clearCacheQ, shut) { shut(); scope.launch { withContext(Device.work) { app.kagem.core.clearCache() }; CommonActivity.showToast(L.cleared) } }
    }
  }
}

/** What broke and when. On a TV the text is read with up and down. */
class LogPage : Page() {
  private var text by mutableStateOf<String?>(null)
  private var sure by mutableStateOf(false)
  private var word by mutableStateOf(0)
  private var below by mutableStateOf(false)
  private val list = LazyListState()
  @Composable override fun Show() = Box {
    LaunchedEffect(Unit) { text = withContext(Device.work) { Errors.read() } }
    val t = text ?: return@Box; val tv = LocalUi.current.tv
    val acts = listOf<Pair<String, () -> Unit>>(L.copy to {
      val a = CommonActivity.activity; runCatching { (a?.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("Kage Lite", t)) }; CommonActivity.showToast(L.copied)
    }, L.clearIt to { sure = true })
    Column(if (tv) Modifier.fillMaxSize().padding(horizontal = 9.u).padding(top = 9.u) else Modifier.screen()) {
      Row(Modifier.fillMaxWidth().padding(horizontal = if (tv) 0.u else edge, vertical = pick(4.6, 2.2).u), Arrangement.spacedBy(gap), Alignment.CenterVertically) { if (!tv) Back(); Head(L.log) }
      if (t.isBlank()) Box(Modifier.fillMaxSize(), Alignment.Center) { T(L.logEmpty) }
      else {
        val rtl = isRtl(); val go = androidx.compose.runtime.rememberCoroutineScope()
        // The words answer left, right and OK; down and up move the text itself, half a screen at a time.
        OnRemote(!sure) { g, _ ->
          when (g) {
            Go.Left, Go.Right -> if (!below) word = (word + g.step(rtl)).coerceIn(0, 1)
            Go.Ok -> if (!below) acts[word].second()
            Go.Down, Go.Up -> { val h = list.layoutInfo.viewportSize.height * 0.5f; if (g == Go.Up && !list.canScrollBackward) below = false else if (list.canScrollForward || g == Go.Up) { below = true; go.launch { list.animateScrollBy(if (g == Go.Up) -h else h) } } }
            else -> {}
          }
          true
        }
        if (tv) Words(acts.map { it.first }, if (below) -1 else word, Modifier.padding(top = 2.2.u, bottom = 3.2.u)) else Row(Modifier.padding(horizontal = edge, vertical = 2.2.u), Arrangement.spacedBy(gap)) { acts.forEach { Btn(it.first, false, onClick = it.second) } }
        val lines = androidx.compose.runtime.remember(t) { t.trim().lines() }
        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr) {
          LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(start = if (tv) 0.u else edge, end = if (tv) 0.u else edge, bottom = 7.u), userScrollEnabled = !tv) { items(lines.size) { i -> T(lines[i].ifEmpty { " " }, fine, Ink.dim, lines = 6, modifier = Modifier.fillMaxWidth()) } }
        }
      }
    }
    if (sure) Sure(L.clearLogQ, { sure = false }) { sure = false; text = ""; scope.launch(Device.work) { Errors.clear() } }
  }
}
