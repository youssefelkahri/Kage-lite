package app.kagem.ui

import androidx.compose.runtime.remember
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.ImmutableList
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.kagem.core.Db
import app.kagem.core.Device
import app.kagem.core.Item
import app.kagem.core.Watch
import kotlinx.coroutines.withContext

/** My list, what was watched, and what was finished. */
class LibraryPage : Page() {
  override val tab get() = true
  private var seen by mutableStateOf<ImmutableList<Watch>?>(null)
  private var favs by mutableStateOf<ImmutableList<Item>>(persistentListOf())
  private var done by mutableStateOf<ImmutableList<Item>>(persistentListOf())
  private var part by mutableIntStateOf(-1)
  /** The remote is on the words above. */
  private var up by mutableStateOf(false)
  private val cols = mutableStateMapOf<Int, Int>()
  private val pads = List(3) { PadState() }

  @Composable override fun Show() {
    WhileFront(Db.version) { withContext(Device.work) { Triple(Db.recent(100).toImmutableList(), Db.favs().toImmutableList(), Db.done().toImmutableList()) }.let { if (part < 0) part = if (it.second.isEmpty() && it.first.isNotEmpty()) 1 else 0; favs = it.second; done = it.third; seen = it.first } }
    val s = seen ?: return
    val names = listOf(L.fav, L.history, L.done); val items = listOf(favs, remember(s) { s.map { it.item }.toImmutableList() }, done)[part]; val watch = if (part == 1) s else null
    fun open(i: Int) { items.getOrNull(i)?.let { Nav.title(it, watch?.getOrNull(i)) } }
    val note: @Composable () -> Unit = { Notice(if (part == 0) L.emptyLib else L.emptyHere, L.emptyLibNote, listOf(L.search to { Nav.open(SearchPage(app.kagem.engine.Tmdb.API)) }), LocalUi.current.tv && !up, onTop = { up = true }) }
    if (LocalUi.current.tv) {
      val rtl = isRtl(); val c = (cols[part] ?: 0).coerceIn(0, (items.size - 1).coerceAtLeast(0))
      if (up || items.isNotEmpty()) OnRemote { g, _ ->
        when (g) {
          Go.Up -> up = true; Go.Down -> up = false
          Go.Left, Go.Right -> if (up) part = (part + g.step(rtl)).coerceIn(0, 2) else cols[part] = (c + g.step(rtl)).coerceIn(0, items.size - 1)
          Go.Ok -> if (up) up = false else open(c)
          else -> return@OnRemote false
        }
        true
      }
      OnBack(!up) { up = true }
      Column(Modifier.fillMaxSize().padding(top = 4.6.u)) {
        Row(Modifier.fillMaxWidth().padding(bottom = 7.u), Arrangement.Center) { Words(names, if (up) part else -1, chosen = part, space = 8.u) }
        if (items.isEmpty()) Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) { note() } else Column(Modifier.weight(1f).padding(bottom = 7.u), Arrangement.Center) { Showcase(names[part], items, c, !up, 40.u, watch) }
      }
    } else Column(Modifier.screen()) {
      Head(L.library, Modifier.padding(horizontal = edge, vertical = 4.6.u))
      Pills(names, part, Modifier.padding(bottom = 4.6.u)) { part = it }
      if (items.isEmpty()) Box(Modifier.fillMaxSize(), Alignment.Center) { note() }
      else BoxWithConstraints(Modifier.fillMaxSize()) {
        val n = ((maxWidth - edge * 2 + gap) / (28.u + gap)).toInt().coerceAtLeast(3); val w = (maxWidth - edge * 2 - gap * (n - 1)) / n
        val lines = remember(items, watch, n, w) { items.indices.chunked(n).mapIndexed { r, l -> Line("$r", 0, "grid") { Row(Modifier.padding(horizontal = edge), Arrangement.spacedBy(gap)) { l.forEach { i -> Poster(items[i], false, w * 1.5f, false, watch?.get(i)?.part ?: 0f, watch?.get(i)?.note() ?: "") { Nav.title(items[i], watch?.getOrNull(i)) } } } } } }
        Pad(pads[part], lines,
          Modifier.fillMaxSize(), pad = PaddingValues(bottom = 7.u), space = 4.u)
      }
    }
  }
}
