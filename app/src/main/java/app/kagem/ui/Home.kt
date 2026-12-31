package app.kagem.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.runtime.snapshotFlow
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.ImmutableList
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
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
import app.kagem.core.Db
import app.kagem.core.Device
import app.kagem.core.Item
import app.kagem.core.Prefs
import app.kagem.core.Shelf
import app.kagem.core.Watch
import app.kagem.engine.Engine
import app.kagem.engine.Feed
import app.kagem.engine.SourceFeed
import app.kagem.engine.Tmdb
import app.kagem.engine.TmdbFeed
import com.lagradost.cloudstream3.CommonActivity
import com.lagradost.cloudstream3.MainAPI
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Season and episode in the language of today, whatever it was when they were saved. */
val Watch.place: String get() {
  if (label.isEmpty()) return ""
  val m = Regex("^([DS]?)(\\d+)x(\\d+)(?:#\\d+)?$").find(epKey) ?: return label
  val parts = label.split(" · "); val nums = Regex("\\d+").findAll(label).map { it.value }.toList()
  if (nums.lastOrNull() != m.groupValues[3] || nums.size > 2) return label
  // A season with a name of its own keeps it.
  val own = parts.dropLast(1).lastOrNull()?.takeIf { p -> !Regex("(الموسم|Season|Saison) \\d+").matches(p) && p !in TAGS }
  return listOf(when (m.groupValues[1]) { "D" -> L.dub; "S" -> L.sub; else -> "" }, own ?: if (nums.size == 2) "${L.season} ${m.groupValues[2]}" else "", "${L.episode} ${m.groupValues[3]}").filter { it.isNotEmpty() }.joinToString(" · ")
}
private val TAGS = setOf("مدبلج", "مترجم", "Dubbed", "Subtitled", "Doublé", "Sous-titré")
fun Watch.note(): String = listOf(place, if (dur > 0) "${L.left} ${((dur - pos) / 60_000).coerceAtLeast(1)} ${L.minute}" else "").filter { it.isNotEmpty() }.joinToString(" · ")
fun Item.note(): String = listOf(year?.toString().orEmpty(), L.kind(kind), if (api == Tmdb.API) "" else api).filter { it.isNotEmpty() }.joinToString(" · ")

class HomePage : Page() {
  override val tab get() = true
  private var feed by mutableStateOf<Feed?>(null)
  private var shelves by mutableStateOf<ImmutableList<Shelf>>(persistentListOf())
  private var resume by mutableStateOf<ImmutableList<Watch>>(persistentListOf())
  private var busy by mutableStateOf(false)
  private var silent by mutableStateOf(false)
  private var heroes by mutableStateOf<ImmutableList<Item>>(persistentListOf())
  private var panel by mutableStateOf("")
  private var job: Job? = null
  // Remote place: the buttons above the shelves are row "".
  private var row by mutableStateOf<String?>(null)
  private var press by mutableIntStateOf(0)
  /** The shelf the buttons stand over. */
  private var last by mutableIntStateOf(0)
  /** The work about to leave the shelf of started works. */
  private var off: Item? = null
  /** The work the page talks about: it follows the card once the remote rests. */
  private var star by mutableStateOf<Item?>(null)
  private val known = mutableStateMapOf<String, Item>()
  private val cols = mutableStateMapOf<String, Int>()
  private val list = LazyListState()

  // ---- What each piece of the page reads: it changes only when its own answer does. ----
  private val shown by derivedStateOf { ((if (resume.isEmpty()) emptyList() else listOf(Shelf(RESUME, resume.map { it.item }.toImmutableList()))) + (if (Device.tv && heroes.size > 3 && shelves.size > 2) listOf(Shelf(PICKS, heroes)) else emptyList()) + shelves).toImmutableList() }
  private val empty by derivedStateOf { shown.isEmpty() }
  private val free by derivedStateOf { panel.isEmpty() }
  /** The shelf the remote is on; -1 = the buttons. */
  private val at by derivedStateOf { if (row == "") -1 else shown.indexOfFirst { it.name == row }.let { if (it < 0) (if (shown.isEmpty()) -1 else 0) else it } }
  private val shelf by derivedStateOf { shown.getOrNull(at) ?: shown.getOrNull(last.coerceIn(0, (shown.size - 1).coerceAtLeast(0))) }
  private fun count(s: Shelf) = s.items.size + if (s.more) 1 else 0
  private fun col(s: Shelf) = (cols[s.name] ?: 0).coerceIn(0, count(s) - 1)
  private val here by derivedStateOf { shelf?.let(::col) ?: 0 }
  private val card by derivedStateOf { shelf?.items?.getOrNull(here) }
  private val hero by derivedStateOf { (star ?: card)?.let(::full) }
  private val begun by derivedStateOf { hero?.let { h -> resume.firstOrNull { it.item.key == h.key } } }
  private var mine by mutableStateOf(false)
  /** The buttons over the picture: the words and icon of each, and what it does. */
  private val acts by derivedStateOf {
    if (hero == null) persistentListOf() else buildList {
      val b = begun
      add(Button(if (b == null) L.watch else "${L.goOn} ${b.place}".trim(), Ic.play) { hero?.let(::watchNow) })
      add(Button(L.fav, if (mine) Ic.check else Ic.plus) { (star ?: hero)?.let { i -> val on = !mine; mine = on; scope.launch(Device.work) { Db.setFav(i, on) } } })
      if (b != null) add(Button(L.offShelf, null) { off = b.item; panel = "off" })
      if (silent) add(Button(L.retry, null, ::again))
    }.toImmutableList()
  }
  private val pressed by derivedStateOf { press.coerceIn(0, (acts.size - 1).coerceAtLeast(0)) }

  /** The catalogue unless the user picked a source; a source that is not ready yet is waited for. */
  private fun wanted(all: List<MainAPI>): Feed? = Prefs.homeSource.let { n -> if (n.isEmpty()) TmdbFeed(Prefs.cat) else all.firstOrNull { it.name == n }?.let { SourceFeed(it) } ?: if (Engine.ready) TmdbFeed(Prefs.cat) else null }

  private fun load(a: Feed?) {
    if (a?.key == feed?.key && (a as? SourceFeed)?.api === (feed as? SourceFeed)?.api && (shelves.isNotEmpty() || busy)) return
    val changed = a?.key != feed?.key
    feed = a; job?.cancel(); silent = false
    if (changed) { shelves = persistentListOf(); heroes = persistentListOf(); row = null }
    if (a == null) return
    busy = true
    job = scope.launch {
      withContext(Device.work) { Db.page("home:" + a.key) }?.let { if (shelves.isEmpty()) show(it) } // Saved page first.
      if (a.hasHome) {
        var fresh = emptyList<Shelf>(); val saved = shelves
        // Shelves that arrive close together are shown together.
        var due: Job? = null
        val err = a.home { s -> scope.launch { fresh = s; if (due?.isActive != true) due = launch { delay(120); if (saved.isEmpty() || fresh.size >= saved.size) show(fresh) } } }
        delay(50); due?.cancel()
        if (fresh.isNotEmpty()) { show(fresh); val f = fresh; launch(Device.work) { Db.savePage("home:" + a.key, f.map { it.copy(items = it.items.take(24).toImmutableList()) }) } }
        silent = fresh.isEmpty() && err != null
      }
      busy = false
    }
  }
  private fun again() { val a = feed; feed = null; load(a) }
  private fun show(s: List<Shelf>) {
    val used = HashSet<String>()
    shelves = s.map { x -> var n = x.name; var i = 2; while (!used.add(n)) n = "${x.name} ${i++}"; if (n == x.name) x else x.copy(name = n) }.toImmutableList()
    if (heroes.size < 4 && s.isNotEmpty()) {
      val seen = Prefs.lastHero.split("\n").toSet()
      val all = s.take(4).flatMap { it.items.take(12) }.filter { it.poster != null }.distinctBy { it.name }
      heroes = (all.filter { it.name !in seen }.shuffled() + all.filter { it.name in seen }).take(10).toImmutableList()
      Prefs.lastHero = heroes.joinToString("\n") { it.name }
    }
  }

  @Composable override fun Show() {
    Count("home")
    Loader()
    Box(Modifier.fillMaxSize()) { if (LocalUi.current.tv) Tv() else Phone(); Panels() }
  }
  /** Reads what the page shows; it draws nothing, so what it waits for never redraws the page. */
  @Composable private fun Loader() {
    val all = Engine.sources
    LaunchedEffect(all, Prefs.homeSource, Prefs.cat, L.code, Engine.ready) { wanted(all)?.let { load(it) } }
    WhileFront(Db.version) { resume = withContext(Device.work) { Db.resume().filter { it.part < 0.95f || it.label.isNotEmpty() }.toImmutableList() } }
  }
  @Composable private fun BoxScope.Panels() {
    val all = Engine.sources
    if (panel == "source") Panel(L.source, listOf(Tmdb.API) + all.map { it.name }, all.indexOfFirst { it.name == feed?.name } + 1, onClose = { panel = "" }) { panel = ""; row = null; Prefs.homeSource = if (it == 0) "" else all[it - 1].name }
    // The kinds come first, then the pages; a phone has its pages in the bar below.
    if (panel == "menu") {
      val go = L.cats.map { (k, n) -> n to { row = null; Prefs.homeSource = ""; Prefs.cat = k } } + (if (silent) listOf(L.retry to ::again) else emptyList()) +
        (if (Device.tv) listOf(L.search to { find() }) else emptyList()) + listOf<Pair<String, () -> Unit>>((if (inTmdb) L.source else "${L.source}: ${feed?.name}") to { panel = "source" }) +
        if (Device.tv) listOf(L.library to { Nav.open(LibraryPage()) }, L.liveTv to { Nav.open(LivePage()) }, L.settings to { Nav.open(SettingsPage()) }, L.exit to { panel = "exit" }) else emptyList()
      Panel(if (Device.tv) L.menu else L.category, go.map { it.first }, if (inTmdb) L.cats.indexOfFirst { it.first == Prefs.cat } else -1, line = L.cats.size, onClose = { panel = "" }) { panel = ""; go[it].second() }
    }
    if (panel == "off") Sure("${off?.name.orEmpty()}\n${L.offShelfQ}", { panel = "" }) { panel = ""; off?.let { i -> scope.launch(Device.work) { Db.hide(i.key) } } }
    if (panel == "exit") Sure(L.exitQ, { panel = "" }) { panel = ""; CommonActivity.activity?.finish() }
  }

  private fun find() = Nav.open(SearchPage(feed?.name))
  private val inTmdb get() = feed is TmdbFeed

  private fun name(s: Shelf) = if (s.name == RESUME) L.resume else if (s.name == PICKS) L.picks else s.name.removeSuffix("\u200b")
  private fun open(s: Shelf, i: Int) {
    if (s.name == RESUME) resume.getOrNull(i)?.let { Nav.title(it.item, it) }
    else if (i >= s.items.size) feed?.let { Nav.open(GridPage(it, s)) } else Nav.title(s.items[i])
  }

  /** The same work with the catalogue's picture and story, when its source gives none. */
  private fun full(i: Item): Item = known[i.key]?.let { k -> i.copy(wide = i.wide ?: k.wide, about = i.about.ifEmpty { k.about }, rate = i.rate.ifEmpty { k.rate }, tags = i.tags.ifEmpty { k.tags }, year = i.year ?: k.year) } ?: i
  private suspend fun learn(i: Item) { if (i.api != Tmdb.API && i.wide == null && i.key !in known) try { withContext(Device.work) { Tmdb.look(i) }?.let { known[i.key] = it } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) {} }
  private fun facts(i: Item) = listOf(i.note(), i.tags).filter { it.isNotEmpty() }.joinToString(" · ")
  private fun watchNow(i: Item) = resume.firstOrNull { it.item.key == i.key }.let { w -> Nav.title(w?.item ?: i, w, w == null) }

  // ---- TV: the work fills the screen, one shelf below it, and its first card stays in a fixed place --
  @Composable private fun BoxScope.Tv() {
    Count("home.tv")
    OnBack(free) { panel = "menu" }
    if (empty) { Box(Modifier.fillMaxSize(), Alignment.Center) { Nothing(free) {} }; return }
    TvRemote()
    TvPicture()
    if (busy) Busy(Modifier.align(Alignment.TopEnd).padding(4.6.u).size(3.6.u))
    Column(Modifier.fillMaxSize().padding(bottom = 4.6.u)) {
      Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = edge), Arrangement.spacedBy(1.4.u, Alignment.Bottom)) { TvWords(); TvButtons() }
      TvShelfName(); TvShelf(); TvNext()
    }
  }
  /** Keys, and what follows the card the remote rests on. Nothing here is drawn. */
  @Composable private fun TvRemote() {
    val rtl = isRtl()
    OnRemote(free) { g, _ ->
      val r = at; val s = shelf ?: return@OnRemote false
      when (g) {
        Go.Up -> if (r > 0) row = shown[r - 1].name else if (r == 0) { last = 0; card?.let { star = it }; row = "" }
        Go.Down -> if (r < 0) row = shown[last.coerceIn(0, shown.size - 1)].name else shown.getOrNull(r + 1)?.let { row = it.name }
        Go.Left, Go.Right -> if (r < 0) press = (pressed + g.step(rtl)).coerceIn(0, acts.size - 1) else cols[s.name] = (col(s) + g.step(rtl)).coerceIn(0, count(s) - 1)
        Go.Ok -> if (r < 0) acts.getOrNull(pressed)?.go?.invoke() else open(s, col(s))
        else -> return@OnRemote false
      }
      true
    }
    WhileFront(Unit) { snapshotFlow { card }.distinctUntilChanged { a, b -> a?.key == b?.key }.collectLatest { c -> if (c != null) { if (star != null) delay(260); star = c; delay(500); learn(c) } } }
    WhileFront(Unit) { snapshotFlow { hero?.key to Db.version }.distinctUntilChanged().collectLatest { (k, _) -> mine = k != null && withContext(Device.work) { Db.isFav(k) } } }
  }
  @Composable private fun TvPicture() { val h = hero; Scene(h?.wide ?: h?.poster, h?.headers ?: persistentMapOf()) }
  @Composable private fun TvWords() { val h = hero ?: return; Head(h.title, facts(h), h.rate, h.about) }
  @Composable private fun TvButtons() {
    if (acts.isEmpty()) return
    val on = if (at < 0 && free) pressed else -1
    Row(Modifier.padding(top = 1.4.u), Arrangement.spacedBy(3.2.u)) { acts.forEachIndexed { i, a -> Act(a.name, a.icon, i == on) } }
  }
  @Composable private fun TvShelfName() {
    val s = shelf ?: return
    Row(Modifier.fillMaxWidth().padding(horizontal = edge).padding(top = 3.2.u, bottom = 1.4.u), Arrangement.spacedBy(3.2.u), Alignment.CenterVertically) { T(name(s), sect, bold = true); if (s.name == RESUME) resume.getOrNull(here)?.let { Small(it.note(), color = Ink.soft) } }
  }
  @Composable private fun TvShelf() {
    val s = shelf ?: return; val begun = s.name == RESUME
    key(s.name) { Reel(s.items, here, at >= 0, 27.u, if (s.more) L.more else null) { i -> if (begun) resume.getOrNull(i)?.part ?: 0f else 0f } }
  }
  /** The name of the shelf below, so it is known that there is more. */
  @Composable private fun TvNext() {
    val s by remember { derivedStateOf { shown.getOrNull((if (at < 0) last.coerceIn(0, (shown.size - 1).coerceAtLeast(0)) else at) + 1) } }
    Row(Modifier.padding(horizontal = edge).padding(top = 3.2.u).height(4.6.u), Arrangement.spacedBy(1.4.u), Alignment.CenterVertically) { s?.let { T(name(it), color = Ink.dim); Icon(Ic.down, null, Modifier.size(3.2.u), Ink.dim) } }
  }
  @Composable private fun Nothing(active: Boolean, up: () -> Unit) {
    val f = feed
    if (f == null || busy) Busy()
    else if (silent) Notice(if (inTmdb) (if (Tmdb.ready) L.noNet else L.noKey) else L.silent, f.name, listOf(L.retry to ::again, L.sources to { panel = "source" }), active, onTop = up)
    else Notice(f.name, L.noHome, listOf(L.search to ::find, L.sources to { panel = "source" }), active, onTop = up)
  }

  // ---- Phone and tablet: a tall picture under the status bar, then the shelves -----------------------
  @Composable private fun Phone() = Box(Modifier.fillMaxSize()) {
    val wide = LocalUi.current.wide; val tall = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp
    LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(bottom = 7.u), verticalArrangement = Arrangement.spacedBy(4.6.u)) {
      item("hero") {
        Box(Modifier.fillMaxWidth()) {
          if (heroes.isNotEmpty()) Hero(if (wide) androidx.compose.ui.unit.Dp(tall * 0.46f) else androidx.compose.ui.unit.min(100.u, androidx.compose.ui.unit.Dp(tall * 0.46f)))
          Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = edge, vertical = 2.2.u), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.clip(CircleShape).background(Color(0x59141216)).border(0.3.u, Color(0x38FFFFFF), CircleShape).clickable { panel = "menu" }.padding(horizontal = 4.6.u, vertical = 2.2.u), Arrangement.spacedBy(1.4.u), Alignment.CenterVertically) { T(if (inTmdb) L.cats.first { it.first == Prefs.cat }.second else feed?.name ?: L.source, body, bold = true); Icon(Ic.down, L.category, Modifier.size(4.2.u), Ink.text) }
            if (busy) Busy(Modifier.padding(start = 3.2.u).size(4.6.u))
            Spacer(Modifier.weight(1f))
            Icon(Ic.search, L.search, Modifier.clip(CircleShape).background(Color(0x59141216)).border(0.3.u, Color(0x38FFFFFF), CircleShape).clickable { find() }.padding(2.2.u).size(5.4.u), Ink.text)
          }
        }
      }
      if (shown.isEmpty()) item("none") { Box(Modifier.fillMaxWidth().height(120.u), Alignment.Center) { Nothing(true) {} } }
      if (silent && shown.isNotEmpty()) item("silent") { Notice(if (inTmdb) (if (Tmdb.ready) L.noNet else L.noKey) else L.silent, feed?.name ?: "", listOf(L.retry to ::again, L.sources to { panel = "source" })) }
      items(shown, { it.name }, { if (it.wide) "wide" else "shelf" }) { s -> PhoneShelf(s) }
    }
    // Once the picture has left, the status bar gets the page's colour.
    val gone by remember { derivedStateOf { list.firstVisibleItemIndex > 0 } }
    if (gone) Box(Modifier.fillMaxWidth().background(Ink.bg).statusBarsPadding())
  }

  @Composable private fun PhoneShelf(s: Shelf) {
    val cont = s.name == RESUME; val top by remember(s) { derivedStateOf { inTmdb && s.name == shelves.firstOrNull()?.name && s.items.size >= 5 } }
    Column(verticalArrangement = Arrangement.spacedBy(2.2.u)) {
      Row(Modifier.fillMaxWidth().padding(horizontal = edge), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        T(name(s), sect, bold = true, modifier = Modifier.weight(1f)); if (s.more) Small(L.more, modifier = Modifier.clickable { open(s, s.items.size) }.padding(1.4.u))
      }
      if (cont) { val l = resume; Rail(l, { it.item.key }, "begun") { i, w -> val flat = s.wide || w.item.wide != null; Poster(w.item, flat, 23.u, false, w.part, w.note(), { off = w.item; panel = "off" }) { open(s, i) } } }
      else if (top) TopTen(s) else Rail(s.items, { it.key }, if (s.wide) "wide" else "card") { i, x -> Poster(x, s.wide, if (s.wide) 23.u else 37.u, false) { open(s, i) } }
    }
  }

  /** The first ten carry their place in a corner. */
  @Composable private fun TopTen(s: Shelf) = Rail(remember(s) { s.items.take(10).toImmutableList() }, { it.key }, "ten") { i, x ->
    Box { Poster(x, false, 37.u, false) { open(s, i) }; Box(Modifier.padding(1.4.u).clip(round()).background(Ink.veil).widthIn(min = 5.u).padding(horizontal = 1.4.u, vertical = 0.3.u), Alignment.Center) { T("${i + 1}", fine, Color.White, true) } }
  }

  @Composable private fun Hero(h: androidx.compose.ui.unit.Dp) {
    val wide = LocalUi.current.wide; val n = heroes.size
    // Endless: after the last work comes the first, one step forward like every other.
    val pager = androidx.compose.foundation.pager.rememberPagerState(n * 200) { heroes.size * 400 }
    val held by pager.interactionSource.collectIsDraggedAsState()
    WhileFront(pager, n) { snapshotFlow { pager.settledPage to held }.collectLatest { (p, h) -> if (!h && n > 1) { delay(8000); if (list.firstVisibleItemIndex == 0) pager.animateScrollToPage(p + 1) } } }
    fun at(p: Int) = heroes[((p % n) + n) % n]
    val clean = remember { mutableStateMapOf<String, String>() }
    LaunchedEffect(heroes) { snapshotFlow { pager.currentPage }.collectLatest { now -> for (p in listOf(0, 1, -1)) { val i = at(now + p); if (wide || i.api != Tmdb.API) learn(i) else if (i.key !in clean) try { clean[i.key] = Tmdb.tall(i).orEmpty() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) {} } } }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
      androidx.compose.foundation.pager.HorizontalPager(pager, Modifier.fillMaxWidth().height(h)) { p ->
        val i by remember(p, heroes) { derivedStateOf { full(at(p)) } }; val tall by remember(p, heroes) { derivedStateOf { clean[at(p).key]?.ifEmpty { null } } }
        HeroPage(i, tall)
      }
      HeroActs(pager)
      HeroDots(pager, n)
    }
  }
  @Composable private fun HeroPage(i: Item, tall: String?) {
    val wide = LocalUi.current.wide; val flat = if (wide) i.wide?.replace("/t/p/w780/", "/t/p/w1280/") else null
        Box(Modifier.fillMaxSize().clickable(null, null) { Nav.title(heroes.firstOrNull { it.key == i.key } ?: i) }) {
          Pic(flat ?: tall ?: i.poster?.replace("/t/p/w342/", "/t/p/w780/"), i.headers, Modifier.fillMaxSize(), top = true)
          Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color(0x590B0A10), 0.18f to Color.Transparent, 0.55f to Color.Transparent, 0.84f to Color(0xBF0B0A10), 1f to Ink.bg)))
          Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 7.u).padding(bottom = 2.2.u), Arrangement.spacedBy(1.4.u), Alignment.CenterHorizontally) {
            // A poster that already carries its name is not written over.
            if (wide || tall != null) androidx.compose.material3.Text(i.title, color = Color.White, fontSize = big, lineHeight = big, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Row(horizontalArrangement = Arrangement.spacedBy(2.2.u)) { T(facts(i), body, Ink.soft); if (i.rate.isNotEmpty()) T("★ ${i.rate}", body, Ink.star) }
          }
        }
  }
  // What never moves: the buttons and the dots.
  @Composable private fun HeroActs(pager: androidx.compose.foundation.pager.PagerState) {
    val l = heroes; val n = l.size; if (n == 0) return
    val cur by remember(l) { derivedStateOf { l[((pager.currentPage % n) + n) % n] } }
    Row(Modifier.padding(top = 1.4.u).padding(horizontal = 12.u).widthIn(max = 90.u), Arrangement.spacedBy(gap)) { Btn(L.watch, false, true, Ic.play, Modifier.weight(1f)) { watchNow(cur) }; HeroFav(cur, Modifier.weight(1f)) }
  }
  @Composable private fun HeroDots(pager: androidx.compose.foundation.pager.PagerState, n: Int) = Row(Modifier.padding(top = 3.2.u), Arrangement.spacedBy(1.4.u), Alignment.CenterVertically) {
    for (x in 0 until n) { val on by remember(x, n) { derivedStateOf { x == ((pager.currentPage % n) + n) % n } }; Dot(on) }
  }
  @Composable private fun Dot(on: Boolean) = Box(Modifier.size(if (on) 4.6.u else 1.3.u, 1.3.u).clip(CircleShape).background(if (on) Color.White else Ink.line))
  @Composable private fun HeroFav(i: Item, m: Modifier) {
    var on by remember(i.key) { mutableStateOf(false) }
    WhileFront(i.key, Db.version) { on = withContext(Device.work) { Db.isFav(i.key) } }
    Btn(L.fav, false, icon = if (on) Ic.check else Ic.plus, modifier = m) { val v = !on; on = v; scope.launch(Device.work) { Db.setFav(i, v) } }
  }
  private companion object { const val RESUME = "\u0000resume"; const val PICKS = "\u0000picks" }
}

/** A button over the picture. */
@androidx.compose.runtime.Stable class Button(val name: String, val icon: androidx.compose.ui.graphics.vector.ImageVector?, val go: () -> Unit)

/** Everything of one shelf, page after page. */
class GridPage(private val feed: Feed, private val shelf: Shelf) : Page() {
  private var items by mutableStateOf<ImmutableList<Item>>(shelf.items)
  private var more by mutableStateOf(shelf.more)
  private var busy by mutableStateOf(false)
  private var failed by mutableStateOf(false)
  private var page = 1
  private val st = PadState()
  private fun next() {
    if (busy || !more || failed) return
    busy = true
    scope.launch {
      try { val (l, m) = feed.more(shelf, page + 1); page++; val add = l.filter { n -> items.none { it.url == n.url } }; items = (items + add).toImmutableList(); more = m && add.isNotEmpty() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { failed = true }
      busy = false
    }
  }
  @Composable override fun Show() = Grid(shelf.name, items, shelf.wide, st, busy, if (failed) ({ failed = false; next() }) else null, ::next)
}

@Composable fun Grid(title: String, items: ImmutableList<Item>, wide: Boolean, st: PadState, busy: Boolean, again: (() -> Unit)?, onEnd: () -> Unit) = androidx.compose.foundation.layout.BoxWithConstraints(Modifier.screen()) {
  val tv = LocalUi.current.tv
  val h0 = if (wide) pick(26, 24).u else pick(42, 32).u
  val room = maxWidth - edge * 2
  val n = ((room + gap) / ((if (wide) h0 * 16 / 9 else h0 * 2 / 3) + gap)).toInt().coerceAtLeast(2)
  val w = (room - gap * (n - 1)) / n; val h = if (wide) w * 9 / 16 else w * 3 / 2
  val rows = remember(items, n) { items.chunked(n).map { it.toImmutableList() } }; val retry = rememberUpdatedState(again); val stuck = again != null
  val low by remember { derivedStateOf { (st.list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= st.list.layoutInfo.totalItemsCount - 3 } }
  LaunchedEffect(low, items.size) { if (low) onEnd() }
  Column {
    Row(Modifier.padding(horizontal = edge, vertical = pick(4.6, 4.6).u), Arrangement.spacedBy(gap), Alignment.CenterVertically) { if (!tv) Back(); Head(title, Modifier.weight(1f, false)); if (busy) Busy(Modifier.size(5.u)) }
    val lines = remember(rows, wide, h, stuck) {
      rows.mapIndexed { r, l -> Line("$r", l.size, "grid", { Nav.title(l[it]) }) { s -> GridRow(l, wide, h, s) } } +
        (if (!stuck) emptyList() else listOf(Line("again", ok = { retry.value?.invoke() }) { s -> Row(Modifier.fillMaxWidth().padding(vertical = 2.2.u), Arrangement.spacedBy(3.2.u, Alignment.CenterHorizontally), Alignment.CenterVertically) { Small(L.moreFail); if (LocalUi.current.tv) Act(L.retry, null, s >= 0) else Btn(L.retry, false) { retry.value?.invoke() } } }))
    }
    Pad(st, lines, Modifier.weight(1f).fillMaxWidth(), pad = PaddingValues(start = edge, end = edge, bottom = 7.u), space = gap)
    if (tv) GridWords(rows, st)
  }
}
@Composable fun GridRow(l: ImmutableList<Item>, wide: Boolean, h: Dp, sel: Int, side: Dp = 0.u) = Row(Modifier.padding(horizontal = side), Arrangement.spacedBy(gap)) { l.forEachIndexed { c, i -> Poster(i, wide, h, sel == c) { Nav.title(i) } } }
/** What the card under the remote is. */
@Composable private fun GridWords(rows: List<ImmutableList<Item>>, st: PadState) {
  val i by remember(rows, st) { derivedStateOf { rows.getOrNull(st.at?.toIntOrNull() ?: 0)?.let { l -> l.getOrNull((st.cols["grid"] ?: 0).coerceAtMost(l.size - 1)) } } }
  Small(i?.let { "${it.title} · ${it.note()}" } ?: "", modifier = Modifier.padding(horizontal = edge, vertical = 2.2.u), color = Ink.text)
}

@Composable fun Back() = Icon(Ic.back, L.home, Modifier.clip(CircleShape).clickable { Nav.back() }.padding(3.2.u).size(6.u), Ink.text)
