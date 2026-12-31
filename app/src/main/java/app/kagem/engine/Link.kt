package app.kagem.engine

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.kagem.core.Db
import app.kagem.core.Device
import app.kagem.core.Ep
import app.kagem.core.Item
import app.kagem.core.Prefs
import app.kagem.core.Work
import com.lagradost.cloudstream3.MainAPI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Finds a catalogue work on the sources' sites, and each of its episodes when it is wanted. */
class Link(private val scope: CoroutineScope, private val card: Card) {
  enum class State { Asking, Here, Absent }
  private val item = card.work.item
  val state = mutableStateMapOf<String, State>()
  private val pages = HashMap<String, List<Item>>()
  private val loaded = HashMap<String, Work>()
  /** Results of a source that did not match by themselves, for choosing by hand. */
  val loose = HashMap<String, List<Item>>()
  /** The source in use: the user's choice, else the first that has the work. */
  var chosen by mutableStateOf<String?>(null); private set
  private var running by mutableIntStateOf(0)
  private val jobs = ArrayList<Job>()
  private var saved = false
  /** Pages the user pointed at himself are believed. */
  private val sure = HashSet<String>()
  private var round = 0
  val asking get() = running > 0

  private suspend fun restore() {
    if (saved) return
    saved = true
    withContext(Device.work) { Db.links(item.key) }.forEach { l -> if (Engine.source(l.api) != null) { pages[l.api] = l.items; state[l.api] = State.Here; if (l.picked) { chosen = l.api; if (l.items.size == 1) sure += l.items[0].key } } }
    if (chosen == null) chosen = here().firstOrNull()
  }

  /** The most used sources come first. */
  private fun order() = Engine.sources.sortedByDescending { Prefs.str("use:" + it.name)?.toIntOrNull() ?: 0 }
  fun here() = order().map { it.name }.filter { state[it] == State.Here }

  /** Prepares the work as soon as its page opens: two by two on TV until two sources have it, all together elsewhere. */
  fun begin() {
    jobs += scope.launch {
      Engine.await()
      restore()
      while (here().size < 2 && wave()) while (running > 0 && !(Device.tv && here().size >= 2)) delay(100)
    }
  }
  private fun wave(): Boolean {
    val next = order().filter { state[it.name] == null }.take(Device.askTogether)
    next.forEach { ask(it) }
    return next.isNotEmpty()
  }
  /** Background asking gives way to the video on TV. */
  fun rest() { if (!Device.tv) return; jobs.forEach { it.cancel() }; jobs.clear(); round++; running = 0; state.entries.filter { it.value == State.Asking }.map { it.key }.forEach { state.remove(it) } }

  private fun ask(api: MainAPI) { state[api.name] = State.Asking; running++; val mine = round; jobs += scope.launch { try { if (withTimeoutOrNull(25_000) { find(api) } == null) state[api.name] = State.Absent } finally { if (mine == round) { if (state[api.name] == State.Asking) state[api.name] = State.Absent; running-- } } } }

  private suspend fun find(api: MainAPI) {
    var other = emptyList<Item>()
    for (q in card.ask) {
      val r = try { Ask.search(api, q) } catch (e: CancellationException) { throw e } catch (_: Exception) { continue }
      val good = r.map { it to Match.fits(card.names, item.year, card.work.series, it.name, it.year, it.kind) }.filter { it.second >= 70 }.sortedByDescending { it.second }.map { it.first }
      if (good.isNotEmpty()) { keep(api.name, good, false); return }
      if (other.isEmpty()) other = r
    }
    loose[api.name] = other; state[api.name] = State.Absent
  }
  private fun keep(api: String, l: List<Item>, picked: Boolean) {
    pages[api] = l; state[api] = State.Here; if (chosen == null || picked) chosen = api
    scope.launch(Device.work) { Db.saveLink(Db.Linked(item.key, api, l.take(40), picked)) }
  }

  /** The user's own choice of source; true when the work is there. */
  suspend fun choose(name: String): Boolean {
    val api = Engine.source(name) ?: return false
    if (state[name] != State.Here) { state[name] = State.Asking; try { withTimeoutOrNull(60_000) { find(api) } } finally { if (state[name] == State.Asking) state.remove(name) } }
    val l = pages[name] ?: return false
    keep(name, l, true); return true
  }
  /** The user points at the right page himself. */
  fun choose(hit: Item) { loaded.clear(); sure += hit.key; keep(hit.api, listOf(hit), true) }

  /** The episode from the chosen source, else from any other that has it. Null when nobody has it. */
  suspend fun provide(e: Ep, only: String? = null, skip: Set<String> = emptySet()): Pair<MainAPI, Ep>? {
    Engine.await()
    restore()
    val tried = HashSet(skip); var since = System.currentTimeMillis()
    while (true) {
      val name = only ?: (listOfNotNull(chosen) + here()).firstOrNull { it !in tried && state[it] == State.Here }
      if (name != null) {
        tried += name
        val api = Engine.source(name)
        val got = if (api == null) null else try { episode(api, e) } catch (x: CancellationException) { throw x } catch (_: Exception) { null }
        if (got != null) { if (only == null && (chosen !in here() || chosen in skip)) chosen = name; return api!! to e.copy(data = got.data) }
        if (only != null) return null
        continue
      }
      // One slow site does not hold the others back.
      if (running > 0 && System.currentTimeMillis() - since < 6_000) { delay(100); continue }
      if (wave()) since = System.currentTimeMillis() else if (running > 0) delay(100) else return null
    }
  }

  private suspend fun load(api: MainAPI, i: Item): Work { val w = loaded[i.key] ?: Ask.work(api, i).also { loaded[i.key] = it }; if (i.key !in sure && stranger(w, i)) throw java.io.IOException("another work"); return w }

  /** The opened page tells what its name did not: another year, or far more episodes than the work ever had. */
  fun stranger(w: Work, i: Item): Boolean {
    val year = item.year; val got = w.year; val told = i.year ?: Match.year(i.name)
    if (year != null && got != null && (told == null || told == got) && (if (card.work.series) got < year - 1 else kotlin.math.abs(got - year) > 1)) return true
    if (!card.work.series) return false
    val total = card.counts.values.sum(); if (total == 0) return false
    val most = w.seasons.groupBy { it.name.substringBefore('|') }.values.maxOfOrNull { l -> l.flatMap { it.eps }.distinctBy { it.season to it.number }.count { (it.season ?: 1) in 1..99 } } ?: 0
    return most > total * 1.3 + 6
  }

  private suspend fun episode(api: MainAPI, e: Ep): Ep? {
    val l = pages[api.name] ?: return null
    val s = e.season; val n = e.number
    if (s == null || n == null) return l.firstNotNullOfOrNull { i -> runCatching { load(api, i).eps.firstOrNull() }.getOrNull() }
    return order(l, s, n).take(4).firstNotNullOfOrNull { i -> try { pick(load(api, i), i, s, n) } catch (x: CancellationException) { throw x } catch (_: Exception) { null } }
  }

  /** Pages worth opening for one episode: its own page, its season's page, then the whole work's page. */
  fun order(l: List<Item>, s: Int, n: Int): List<Item> {
    val t = l.map { Triple(it, Match.season(card.names, it.name), Match.episode(it.name)) }
    val one = t.filter { it.third == n && it.second == s || it.second == null && it.third == absolute(s, n) }
    val season = t.filter { it.third == null && it.second == s }
    val whole = t.filter { it.third == null && it.second == null }
    val first = if (s != 1) t.filter { it.third == null && it.second == 1 } else emptyList()
    // The subtitled page comes before the dubbed one.
    return listOf(one, season, whole, first).flatMap { g -> g.map { it.first }.sortedBy { Match.dubbed(it.name) } }
  }

  /** The number an episode has when the seasons are counted on without starting over. */
  private fun absolute(s: Int, n: Int): Int { val before = card.counts.filterKeys { it < s }.values.sum(); return if (n > (card.counts[s] ?: 0) && n > before) n else before + n }

  fun pick(w: Work, i: Item, s: Int, n: Int): Ep? {
    if (Match.episode(i.name) != null && w.eps.size == 1) return w.eps.first()
    val all = w.seasons.sortedBy { when (it.name.substringBefore('|')) { "S" -> 0; "" -> 1; else -> 2 } }.flatMap { it.eps }
    val tag = Match.season(card.names, i.name)
    // Seasons 0 and 100+ are where sites put specials.
    val nums = all.map { it.season ?: 1 }.filter { it in 1..99 }.toSet()
    if (tag == null && another(all)) return null
    if (tag != null && nums.size <= 1) return if (tag == s) all.firstOrNull { it.number == n } else null
    all.firstOrNull { (it.season ?: 1) == s && it.number == n }?.let { return it }
    if (s in nums || 1 !in nums || nums.size > 1 && all.count { (it.season ?: 1) == 1 } <= (card.counts[1] ?: 0)) return null
    // The site keeps every episode in one list.
    return if (s == 1) null else absolute(s, n).let { a -> all.firstOrNull { (it.season ?: 1) == 1 && it.number == a } }
  }

  /** Same name, another work: a remake or a live version, told apart by how long its seasons are. */
  private fun another(all: List<Ep>): Boolean {
    val first = card.counts[1] ?: return false
    val total = card.counts.values.sum()
    val one = all.count { (it.season ?: 1) == 1 }; val more = all.any { (it.season ?: 1) == 2 }
    return more && one > 0 && one * 3 < first || one > 50 && one > total * 10
  }
}
