package app.kagem.ui

import kotlinx.coroutines.flow.collectLatest
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.remember
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.State
import androidx.compose.runtime.Immutable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import android.view.KeyEvent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection

// ---- Remote ----------------------------------------------------------------------------------------
enum class Go { Up, Down, Left, Right, Ok, PlayPause, Forward, Rewind }

/** The whole app has one remote: the topmost page or panel answers it. Nothing depends on screen focus, so the mark can never get lost. */
object Remote {
  private val sinks = ArrayList<(Go, Int) -> Boolean>()
  /** While the user types, keys belong to the keyboard. */
  var typing = 0
  private var last = 0L
  fun add(f: (Go, Int) -> Boolean) { sinks += f }
  fun drop(f: (Go, Int) -> Boolean) { sinks -= f }
  fun key(e: KeyEvent): Boolean {
    val go = when (e.keyCode) {
      KeyEvent.KEYCODE_DPAD_UP -> Go.Up; KeyEvent.KEYCODE_DPAD_DOWN -> Go.Down; KeyEvent.KEYCODE_DPAD_LEFT -> Go.Left; KeyEvent.KEYCODE_DPAD_RIGHT -> Go.Right
      KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> Go.Ok
      KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> Go.PlayPause
      KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> Go.Forward; KeyEvent.KEYCODE_MEDIA_REWIND -> Go.Rewind
      else -> return false
    }
    if (typing > 0) return false
    val top = sinks.lastOrNull() ?: return false
    if (e.action != KeyEvent.ACTION_DOWN) return true
    if (e.repeatCount > 0) { // Held key: steady steps; OK never repeats.
      if (go == Go.Ok || go == Go.PlayPause || e.eventTime - last < 90) return true
    }
    last = e.eventTime
    top(go, e.repeatCount)
    return true
  }
}

@Composable fun OnRemote(on: Boolean = true, over: Boolean = false, f: (Go, Int) -> Boolean) {
  if (!LocalUi.current.tv || !on || !LocalFront.current || !over && Nav.covered) return
  val now by rememberUpdatedState(f)
  DisposableEffect(Unit) { val sink: (Go, Int) -> Boolean = { g, n -> now(g, n) }; Remote.add(sink); onDispose { Remote.drop(sink) } }
}

/** The Back key for the page in front. */
@Composable fun OnBack(on: Boolean = true, f: () -> Unit) = androidx.activity.compose.BackHandler(on && LocalFront.current && !Nav.covered, f)

/** Runs only while its page is in front. It is a piece of its own, so stepping behind another page redraws nothing. */
@Composable fun WhileFront(a: Any?, b: Any? = null, c: Any? = null, f: suspend kotlinx.coroutines.CoroutineScope.() -> Unit) { if (LocalFront.current) LaunchedEffect(a, b, c, f) }

/** Left and right as "previous / next" for the current reading direction. */
fun Go.step(rtl: Boolean): Int = when (this) { Go.Left -> if (rtl) 1 else -1; Go.Right -> if (rtl) -1 else 1; else -> 0 }
@Composable @ReadOnlyComposable fun isRtl() = LocalLayoutDirection.current == LayoutDirection.Rtl

// ---- Pad: a page made of lines ---------------------------------------------------------------------
/** What an ordinary list line says. Equal words are the same line, so a list made again redraws only what changed. */
@Immutable data class Face(val name: String, val note: String = "", val value: String = "", val mark: Boolean = false, val more: Boolean = false, val big: Boolean = false, val button: Boolean = false, val badge: String? = null)
/** Its place on a card: first, last, or between with a thin line above. */
enum class Edge { None, Only, First, Mid, Last }

/** [count] choices side by side (0 = text that is only scrolled through). Lines of the same [group] share their column. A line is a [face] or draws itself. */
class Line(val key: String, val count: Int = 1, val group: String = key, val ok: (Int) -> Unit = {}, val face: Face? = null, val edge: Edge = Edge.None, val rule: Boolean = false, val draw: @Composable (sel: Int) -> Unit = {}) {
  fun on(e: Edge) = Line(key, count, group, ok, face, e, rule, draw)
}

@Stable class PadState(start: String? = null) {
  var at by mutableStateOf(start)
  val cols = mutableStateMapOf<String, Int>()
  val list = LazyListState()
}

/** Up/down move between lines, left/right stay inside one, every line remembers its place and the ends stop. A step redraws the line it leaves and the one it reaches. */
@Composable fun Pad(st: PadState, lines: List<Line>, modifier: Modifier = Modifier, active: Boolean = true, pad: PaddingValues = PaddingValues(), space: Dp = gap, snap: Boolean = false, onSide: ((Int) -> Unit)? = null, onTop: (() -> Unit)? = null) {
  Count("list")
  val tv = LocalUi.current.tv; val rtl = isRtl()
  val all = rememberUpdatedState(lines); val live = rememberUpdatedState(active)
  val spot = remember(st) { derivedStateOf { val l = all.value; l.indexOfFirst { it.key == st.at }.let { i -> if (i >= 0) i else l.indexOfFirst { it.count > 0 }.coerceAtLeast(0) } } }
  val col = remember(st) { { l: Line -> (st.cols[l.group] ?: 0).coerceIn(0, (l.count - 1).coerceAtLeast(0)) } }
  OnRemote(active && lines.isNotEmpty()) { go, _ ->
    val now = all.value; val i = spot.value; val line = now.getOrNull(i) ?: return@OnRemote false
    when (go) {
      Go.Down -> now.getOrNull(i + 1)?.let { st.at = it.key }
      Go.Up -> now.getOrNull(i - 1)?.let { st.at = it.key } ?: onTop?.invoke()
      Go.Left, Go.Right -> { val to = col(line) + go.step(rtl); if (onSide != null && (line.count <= 1 || to < 0)) onSide(go.step(rtl)) else if (line.count > 1) st.cols[line.group] = to.coerceIn(0, line.count - 1) }
      Go.Ok -> if (line.count > 0) line.ok(col(line))
      else -> return@OnRemote false
    }
    true
  }
  if (tv) LaunchedEffect(st) {
    snapshotFlow { spot.value to all.value.size }.collectLatest { (i, _) ->
      val info = st.list.layoutInfo; val seen = info.visibleItemsInfo.firstOrNull { it.index == i }
      val low = info.viewportEndOffset - info.afterContentPadding; val high = info.viewportStartOffset + info.beforeContentPadding
      if (seen == null || seen.offset < high || seen.offset + seen.size > low) st.list.animateScrollToItem(i, if (snap) 0 else -(info.viewportSize.height * 0.3f).toInt())
    }
  }
  LazyColumn(modifier, st.list, pad, verticalArrangement = Arrangement.spacedBy(space), userScrollEnabled = !tv) {
    itemsIndexed(lines, key = { _, l -> l.key }, contentType = { _, l -> if (l.face != null) "face" else l.group }) { i, l ->
      val sel = remember(st, i, l.group, l.count) { derivedStateOf { if (tv && live.value && l.count > 0 && spot.value == i) (st.cols[l.group] ?: 0).coerceIn(0, l.count - 1) else -1 } }
      PadLine(l, sel)
    }
  }
}
@Composable private fun PadLine(l: Line, sel: State<Int>) {
  val ok = rememberUpdatedState(l.ok); val go = remember { { ok.value(0) } }
  OnCard(l.edge) {
    if (l.rule) Box(Modifier.padding(horizontal = 3.2.u, vertical = 1.u).fillMaxWidth().height(0.3.u).background(Ink.high))
    if (l.face != null) FaceLine(l.face, sel, go) else l.draw(sel.value)
  }
}
@Composable private fun FaceLine(f: Face, sel: State<Int>, go: () -> Unit) = Entry(f, sel.value >= 0, onClick = go)
/** The lines of one section, with a thin line between them. */
@Composable private inline fun OnCard(e: Edge, body: @Composable () -> Unit) {
  if (e == Edge.None) { body(); return }
  Column {
    if (e == Edge.Mid || e == Edge.Last) Box(Modifier.padding(horizontal = 2.2.u).fillMaxWidth().height(0.2.u).background(Ink.high))
    body()
  }
}
