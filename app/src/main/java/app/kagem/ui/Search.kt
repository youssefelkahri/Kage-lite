package app.kagem.ui

import app.kagem.core.Shelf
import androidx.compose.runtime.remember
import androidx.compose.runtime.derivedStateOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.ImmutableList
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.kagem.core.Device
import app.kagem.core.Item
import app.kagem.core.Prefs
import app.kagem.engine.Ask
import app.kagem.engine.Engine
import app.kagem.engine.Tmdb
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Looks in the catalogue or one source ([where]), or in every source at once; each asked the words exactly as typed. */
class SearchPage(where: String?, start: String = "") : Page() {
  private var where by mutableStateOf(where)
  private var q by mutableStateOf(start)
  private var asked by mutableStateOf("")
  private var typing by mutableStateOf(false)
  private var left by mutableIntStateOf(0)
  private var found by mutableStateOf<ImmutableList<Shelf>>(persistentListOf())
  private var popular by mutableStateOf<ImmutableList<Item>>(persistentListOf())
  private var job: Job? = null
  /** Why nothing came: no connection or silent sources, which is not the same as "no results". */
  private var trouble by mutableStateOf("")
  private val st = PadState()
  // TV: "field", "words" or a shelf; null = wherever the page wants the remote first, which is never the text box.
  private var at by mutableStateOf<String?>(null)
  private var word by mutableIntStateOf(0)
  private val cols = mutableStateMapOf<String, Int>()

  private fun go(s: String = q) {
    val w = s.trim(); if (w.isEmpty()) return
    q = w; at = null; cols.clear(); job?.cancel(); asked = w; found = persistentListOf(); trouble = ""; word = 0
    Prefs.asked = (listOf(w) + Prefs.asked.split("\n").filter { it.isNotEmpty() && it != w }).take(8).joinToString("\n")
    if (where == Tmdb.API) {
      left = 1
      job = scope.launch {
        val r = try { Tmdb.search(w) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { trouble = if (Tmdb.ready) L.noNet else L.noKey; emptyList() }
        left = 0; val (m, t) = r.partition { it.url.startsWith("movie/") }
        found = listOf(Shelf(L.series, t.toImmutableList()), Shelf(L.films, m.toImmutableList())).filter { it.items.isNotEmpty() }.sortedByDescending { it.items.first() === r.first() }.toImmutableList()
      }
      return
    }
    left = 1
    job = scope.launch {
      Engine.await()
      val all = Engine.sources.filter { where == null || it.name == where }; left = all.size; var bad = 0
      if (all.isEmpty()) trouble = L.noExt
      Ask.searchAll(all, w) { api, r -> scope.launch { if (asked == w) { left--; r.exceptionOrNull()?.let { e -> if (++bad == all.size) trouble = if (generateSequence(e) { it.cause }.take(5).any { it is java.net.UnknownHostException || it is java.net.ConnectException }) L.noNet else L.silentAll }; r.getOrNull()?.takeIf { it.isNotEmpty() }?.let { found = (found + Shelf(api.name, it.toImmutableList())).toImmutableList() } } } }
    }
  }
  private fun everywhere() { where = null; if (q.isBlank()) typing = Device.tv else go() }
  init {
    if (start.isNotBlank()) go()
    scope.launch { popular = try { Tmdb.list("trending/all/day", 1).first.toImmutableList() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { persistentListOf() } }
  }

  private val recent get() = Prefs.asked.split("\n").filter { it.isNotEmpty() }
  private val shelves by derivedStateOf { if (asked.isEmpty()) (if (popular.isEmpty()) persistentListOf() else persistentListOf(Shelf(L.popular, popular))) else found }
  private val hint get() = where?.let { "${L.find} · $it" } ?: "${L.find} · ${L.searchAll}"

  @Composable override fun Show() = if (LocalUi.current.tv) Tv() else Phone()

  @Composable private fun Tv() {
    val rtl = isRtl(); val rows = shelves
    val words = buildList<Pair<String, () -> Unit>> {
      if (trouble == L.noExt) add(L.openExt to { Nav.open(ExtPage()) }) else if (trouble.isNotEmpty()) add(L.retry to { go(asked) })
      recent.take(5).forEach { s -> add(s.take(22) to { go(s) }) }
      if (where != null) add(L.searchAll to { everywhere() })
      if (isEmpty()) add(L.typeIt to { typing = true })
    }
    val r = rows.indexOfFirst { it.name == at }.let { i -> if (i >= 0) i else if (at == null && asked.isNotEmpty() && rows.isNotEmpty()) 0 else -1 }
    val spot = if (r >= 0) "row" else if (at == "field") "field" else "words"
    val c = word.coerceIn(0, words.size - 1)
    OnRemote(!typing) { g, _ ->
      when (g) {
        Go.Up -> at = when { r > 0 -> rows[r - 1].name; r == 0 -> "words"; else -> "field" }
        Go.Down -> if (spot == "field") at = "words" else rows.getOrNull(r + 1)?.let { at = it.name }
        Go.Left, Go.Right -> if (r >= 0) cols[rows[r].name] = ((cols[rows[r].name] ?: 0) + g.step(rtl)).coerceIn(0, rows[r].items.size - 1) else if (spot == "words") word = (c + g.step(rtl)).coerceIn(0, words.size - 1)
        Go.Ok -> when (spot) { "field" -> typing = true; "words" -> words[c].second(); else -> rows[r].items.getOrNull(cols[rows[r].name] ?: 0)?.let { Nav.title(it) } }
        else -> return@OnRemote false
      }
      true
    }
    Column(Modifier.fillMaxSize().padding(top = 4.6.u), horizontalAlignment = Alignment.CenterHorizontally) {
      Field(q, hint, spot == "field", typing, { typing = it }, Modifier.fillMaxWidth(0.56f), { q = it }, ::go)
      Row(Modifier.padding(top = 2.2.u).height(7.4.u), Arrangement.spacedBy(4.6.u), Alignment.CenterVertically) {
        Words(words.map { it.first }, if (spot == "words" && !typing) c else -1)
        if (left > 0) { Busy(Modifier.size(3.6.u)); Small("${L.asking} ($left)") }
      }
      val shown = rows.getOrNull(r.coerceAtLeast(0))
      Column(Modifier.weight(1f).fillMaxWidth(), Arrangement.Center) {
        if (shown != null) Showcase(shown.name, shown.items, cols[shown.name] ?: 0, r >= 0 && !typing, 36.u, next = rows.getOrNull(r.coerceAtLeast(0) + 1)?.name)
        else Box(Modifier.fillMaxWidth().height(50.u), Alignment.Center) { if (asked.isNotEmpty() && left == 0) T(trouble.ifEmpty { L.nothing }, sect) }
      }
    }
  }

  @Composable private fun Phone() = Column(Modifier.screen()) {
    Row(Modifier.padding(horizontal = edge, vertical = 3.2.u), Arrangement.spacedBy(gap), Alignment.CenterVertically) { Back(); Field(q, hint, false, typing, { typing = it }, Modifier.weight(1f), { q = it }, ::go) }
    if (where != null) Pills(listOf(where!!, L.searchAll), 0, Modifier.padding(bottom = 3.2.u)) { if (it == 1) everywhere() }
    val rows = shelves; val catalogue = asked.isEmpty() || where == Tmdb.API
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f)) {
      val n = ((maxWidth - edge * 2 + gap) / (28.u + gap)).toInt().coerceAtLeast(3); val w = (maxWidth - edge * 2 - gap * (n - 1)) / n
      val fresh = asked.isEmpty(); val before = if (fresh) Prefs.asked else ""
      val lines = remember(rows, catalogue, n, w, fresh, before) { buildList {
        if (fresh && recent.isNotEmpty()) {
          add(Line("recent", 0) { Sect(L.recentQ, Modifier.padding(horizontal = edge)) })
          recent.forEach { s -> add(Line("q:$s", 0) { Row(Modifier.fillMaxWidth().clickable { go(s) }.padding(horizontal = edge, vertical = 0.8.u)) { T(s, sect) } }) }
        }
        rows.forEach { s -> val name = s.name; val items = s.items
          add(Line("n:$name", 0) { Sect(name, Modifier.padding(horizontal = edge).padding(top = 2.2.u)) })
          if (catalogue) items.chunked(n).forEachIndexed { i, c -> val l = c.toImmutableList(); add(Line("$name:$i", 0, "grid") { GridRow(l, false, w * 1.5f, -1, edge) }) }
          else add(Line("s:$name", 0, "rail") { Rail(items, { it.key }) { _, x -> Poster(x, false, 37.u, false) { Nav.title(x) } } })
        }
      } }
      Pad(st, lines, Modifier.fillMaxSize(), pad = PaddingValues(bottom = 7.u), space = 3.u)
    }
    if (asked.isNotEmpty() && (left > 0 || found.isEmpty())) Row(Modifier.align(Alignment.CenterHorizontally).padding(3.2.u), Arrangement.spacedBy(gap), Alignment.CenterVertically) {
      if (left > 0) { Busy(Modifier.size(5.u)); Small("${L.asking} ($left)") } else { T(trouble.ifEmpty { L.nothing }, modifier = Modifier.weight(1f, false)); if (trouble == L.noExt) Btn(L.openExt, false) { Nav.open(ExtPage()) } else if (trouble.isNotEmpty()) Btn(L.retry, false) { go(asked) } }
    }
  }
}
