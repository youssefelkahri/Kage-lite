package app.kagem.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight

/** One column of a [Sheet]. */
class Col(val key: String, val title: String, val names: List<String>, val chosen: Int = -1, val notes: List<String>? = null, val weight: Float = 1f, val busy: Boolean = false, val pick: (Int) -> Unit)
const val SHEET = 0.5f

/** Lists side by side at the bottom of the picture. Up and down stay in a column, left and right change it, each starts on its current choice. */
@Composable fun BoxScope.Sheet(cols: List<Col>, start: Int = 0, onClose: () -> Unit) {
  val ui = LocalUi.current; val rtl = isRtl(); val on = androidx.compose.ui.platform.LocalConfiguration.current.let { it.screenWidthDp > it.screenHeightDp }
  androidx.activity.compose.BackHandler { onClose() }
  var at by remember { mutableStateOf(cols.getOrNull(start)?.key ?: "") }
  val rows = remember { mutableStateMapOf<String, Int>() }
  val c = cols.indexOfFirst { it.key == at }.let { i -> if (i >= 0 && cols[i].names.isNotEmpty()) i else cols.indexOfFirst { it.names.isNotEmpty() } }
  fun row(x: Col) = (rows[x.key] ?: x.chosen).coerceIn(0, (x.names.size - 1).coerceAtLeast(0))
  OnRemote { g, _ ->
    val x = cols.getOrNull(c)
    if (x != null) when (g) {
      Go.Up, Go.Down -> rows[x.key] = (row(x) + if (g == Go.Up) -1 else 1).coerceIn(0, x.names.size - 1)
      Go.Left, Go.Right -> { rows[x.key] = row(x); var i = c + g.step(rtl); while (i in cols.indices && cols[i].names.isEmpty()) i += g.step(rtl); cols.getOrNull(i)?.let { at = it.key } }
      Go.Ok -> { rows[x.key] = row(x); x.pick(row(x)) }
      else -> {}
    }
    true
  }
  if (!ui.tv) Box(Modifier.matchParentSize().clickable(null, null) { onClose() })
  Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(if (on) SHEET else 0.62f).clip(if (ui.tv) androidx.compose.ui.graphics.RectangleShape else RoundedCornerShape(topStart = 5.u, topEnd = 5.u)).background(if (ui.tv) Ink.veil else Ink.card).clickable(null, null) {}) {
    if (on) Row(Modifier.fillMaxSize().padding(horizontal = pick(4.6, 7.0).u).padding(top = 3.2.u), Arrangement.spacedBy(3.2.u, Alignment.CenterHorizontally)) {
      cols.forEachIndexed { i, x -> Column(Modifier.weight(x.weight), Arrangement.spacedBy(1.4.u)) {
        Row(Modifier.padding(horizontal = 2.2.u), Arrangement.spacedBy(gap), Alignment.CenterVertically) { Small(x.title); if (x.busy) Busy(Modifier.size(3.u)) }
        val here = row(x); val st = remember(x.key) { LazyListState((here - 2).coerceAtLeast(0)) }
        if (ui.tv) LaunchedEffect(here, x.names.size) { val f = st.layoutInfo; val v = f.visibleItemsInfo.firstOrNull { it.index == here }; if (v == null || v.offset < 0 || v.offset + v.size > f.viewportEndOffset - f.afterContentPadding) st.animateScrollToItem((here - 2).coerceAtLeast(0)) }
        LazyColumn(Modifier.fillMaxSize(), st, PaddingValues(bottom = 4.6.u), userScrollEnabled = !ui.tv) { itemsIndexed(x.names) { n, s -> Choice(s, x.notes?.getOrNull(n).orEmpty(), ui.tv && i == c && n == here, n == x.chosen) { x.pick(n) } } }
      } }
    }
    else LazyColumn(Modifier.fillMaxSize().navigationBarsPadding(), contentPadding = PaddingValues(horizontal = 2.2.u, vertical = 4.6.u)) {
      cols.forEach { x ->
        item { Row(Modifier.padding(horizontal = 2.2.u, vertical = 1.4.u), Arrangement.spacedBy(gap), Alignment.CenterVertically) { Small(x.title); if (x.busy) Busy(Modifier.size(4.u)) } }
        itemsIndexed(x.names) { n, s -> Choice(s, x.notes?.getOrNull(n).orEmpty(), false, n == x.chosen) { x.pick(n) } }
      }
    }
  }
}

/** Choices on a side panel; on a phone they rise from the bottom. The remote starts on the current one. */
@Composable fun BoxScope.Panel(title: String, names: List<String>, chosen: Int = -1, notes: List<String>? = null, busy: Boolean = false, line: Int = -1, onClose: () -> Unit, onPick: (Int) -> Unit) {
  val ui = LocalUi.current
  androidx.activity.compose.BackHandler { onClose() }
  Box(Modifier.matchParentSize().background(Color(0x99000000)).then(if (ui.tv) Modifier else Modifier.clickable(null, null) { onClose() }))
  val side = ui.tv || ui.wide
  Column((if (side) Modifier.align(Alignment.CenterStart).fillMaxHeight().fillMaxWidth(if (ui.tv) 0.34f else 0.42f) else Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.62f))
    .clip(if (side) androidx.compose.ui.graphics.RectangleShape else RoundedCornerShape(topStart = 5.u, topEnd = 5.u)).background(if (side) Ink.bg else Ink.card).clickable(null, null) {}.padding(top = pick(5, if (line >= 0) 3.4 else 6).toFloat().u), Arrangement.spacedBy(gap)) {
    Row(Modifier.padding(horizontal = pick(7.0, 7.0).u), Arrangement.spacedBy(gap), Alignment.CenterVertically) { Sect(title); if (busy) Busy(Modifier.size(4.u)) }
    val st = remember { PadState(chosen.takeIf { it >= 0 }?.toString()) }
    if (!ui.tv) LaunchedEffect(Unit) { if (chosen > 3) st.list.scrollToItem(chosen - 2) }
    Pad(st, names.mapIndexed { i, n -> Line(i.toString(), ok = { onPick(i) }, face = Face(n, notes?.getOrNull(i).orEmpty(), mark = i == chosen), rule = i == line) }, Modifier.fillMaxSize().then(if (side) Modifier else Modifier.navigationBarsPadding()), pad = PaddingValues(start = pick(3.2, 4.6).u, end = pick(3.2, 4.6).u, bottom = pick(4.6, 2.2).u), space = if (line >= 0) 0.u else 0.6.u)
    if (names.isEmpty()) OnRemote { _, _ -> true }
  }
}

/** Yes / no question: the remote always starts on "No". */
@Composable fun BoxScope.Sure(q: String, onNo: () -> Unit, onYes: () -> Unit) {
  androidx.activity.compose.BackHandler { onNo() }
  var c by remember { mutableStateOf(0) }; val rtl = isRtl()
  OnRemote { g, _ -> when (g) { Go.Left, Go.Right -> c = (c + g.step(rtl)).coerceIn(0, 1); Go.Ok -> if (c == 0) onNo() else onYes(); else -> {} }; true }
  Box(Modifier.matchParentSize().background(Color(0xB3000000)).clickable(null, null) {}, Alignment.Center) {
    Column(Modifier.clip(round()).background(Ink.card).padding(7.u), Arrangement.spacedBy(4.6.u), Alignment.CenterHorizontally) {
      T(q, sect, bold = true, lines = 3)
      if (LocalUi.current.tv) Row(horizontalArrangement = Arrangement.spacedBy(3.2.u)) { Act(L.no, null, c == 0); Act(L.yes, null, c == 1) } else Row(horizontalArrangement = Arrangement.spacedBy(3.2.u)) { Btn(L.no, false, onClick = onNo); Btn(L.yes, false, onClick = onYes) }
    }
  }
}

/** Something went wrong or is missing: always with something to press. */
@Composable fun Notice(title: String, note: String = "", acts: List<Pair<String, () -> Unit>>, active: Boolean = true, modifier: Modifier = Modifier, onTop: (() -> Unit)? = null) {
  var c by remember { mutableStateOf(0) }; val rtl = isRtl(); val tv = LocalUi.current.tv
  OnRemote(active && acts.isNotEmpty()) { g, _ -> when (g) { Go.Left, Go.Right -> c = (c + g.step(rtl)).coerceIn(0, acts.size - 1); Go.Ok -> acts.getOrNull(c)?.second?.invoke(); Go.Up -> onTop?.invoke(); else -> {} }; true }
  Column(modifier.fillMaxWidth().padding(edge), Arrangement.spacedBy(gap), Alignment.CenterHorizontally) {
    Text(title, color = Ink.text, fontSize = sect, fontWeight = FontWeight.Bold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    if (note.isNotEmpty()) Text(note, color = Ink.dim, fontSize = body, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    if (tv) Row(Modifier.padding(top = 3.2.u), Arrangement.spacedBy(3.2.u)) { acts.forEachIndexed { i, a -> Act(a.first, null, active && i == c) } } else if (acts.size > 2) Column(Modifier.padding(top = 2.2.u).width(64.u), Arrangement.spacedBy(gap)) { acts.forEachIndexed { i, a -> Btn(a.first, false, main = i == 0, modifier = Modifier.fillMaxWidth(), onClick = a.second) } }
    else Row(Modifier.padding(top = 2.2.u), Arrangement.spacedBy(gap)) { acts.forEachIndexed { i, a -> Btn(a.first, false, main = i == 0, onClick = a.second) } }
  }
}
