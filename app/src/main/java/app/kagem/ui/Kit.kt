package app.kagem.ui

import kotlinx.coroutines.flow.collectLatest
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Brush
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.State
import androidx.compose.foundation.lazy.rememberLazyListState
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kagem.core.Item
import coil.compose.AsyncImage
import coil.request.ImageRequest

// ---- Look ------------------------------------------------------------------------------------------
object Ink {
  val bg = Color(0xFF0B0A10); val card = Color(0xFF17151F); val high = Color(0xFF282534)
  val text = Color(0xFFF6F3F0); val dim = Color(0xFFA9A4B4); val dark = Color(0xFF55505F)
  /** The logo's two purples: marks and lines, and words on the dark page. */
  val accent = Color(0xFF8F7BFF); val accentText = Color(0xFFB4A8FF); val bad = Color(0xFFFF7A80)
  /** Words that are neither the main ones nor quiet, thin lines, the rating, and the sheet over a video. */
  val soft = Color(0xFFD0CCD6); val line = Color(0xFF5A5566); val star = Color(0xFFF0C04E); val veil = Color(0xF20B0A10)
}

/** Every size is a share of the screen: 1.u is 1 % of the height on TV and of the short side elsewhere. */
@Stable data class Ui(val tv: Boolean, val unit: Dp, val wide: Boolean, val font: Float)
val LocalUi = staticCompositionLocalOf { Ui(false, 4.dp, false, 1f) }
val Number.u: Dp @Composable @ReadOnlyComposable get() = LocalUi.current.unit * toFloat()
val Number.us: TextUnit @Composable @ReadOnlyComposable get() = LocalUi.current.let { (it.unit.value * toFloat() * if (it.tv) 1f / it.font else 1f).sp }
@Composable @ReadOnlyComposable fun <T> pick(phone: T, tv: T): T = if (LocalUi.current.tv) tv else phone
val edge: Dp @Composable @ReadOnlyComposable get() = pick(4.5, 7.0).u
val gap: Dp @Composable @ReadOnlyComposable get() = pick(2.2, 1.4).u

// Five sizes of text and one corner for the whole app; room between things is .8, 1.4, 2.2, 3.2, 4.6 or 7.
/** A work's name on its picture. */
val big: TextUnit @Composable @ReadOnlyComposable get() = pick(6.8, 6.6).us
/** A page's title, or a work's name beside other things. */
val head: TextUnit @Composable @ReadOnlyComposable get() = pick(5.2, 4.4).us
/** A row's or a section's name. */
val sect: TextUnit @Composable @ReadOnlyComposable get() = pick(4.2, 3.5).us
val body: TextUnit @Composable @ReadOnlyComposable get() = pick(3.6, 3.0).us
val fine: TextUnit @Composable @ReadOnlyComposable get() = pick(3.1, 2.6).us

@Composable fun T(s: String, size: TextUnit = body, color: Color = Ink.text, bold: Boolean = false, lines: Int = 1, modifier: Modifier = Modifier) =
  Text(s, modifier, color, fontSize = size, fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, maxLines = lines, overflow = TextOverflow.Ellipsis, lineHeight = size * 1.4f)
@Composable fun Small(s: String, lines: Int = 1, modifier: Modifier = Modifier, color: Color = Ink.dim) = T(s, fine, color, lines = lines, modifier = modifier)
@Composable fun Head(s: String, modifier: Modifier = Modifier) = T(s, head, bold = true, modifier = modifier)
@Composable fun Sect(s: String, modifier: Modifier = Modifier) = T(s, sect, bold = true, modifier = modifier)

// ---- Pieces ----------------------------------------------------------------------------------------
@Composable fun Modifier.tap(f: () -> Unit) = if (LocalUi.current.tv) this else clickable(onClick = f)
@Composable fun round(n: Double = 1.8) = RoundedCornerShape(n.u)

@Composable fun Btn(s: String, sel: Boolean, main: Boolean = false, icon: ImageVector? = null, modifier: Modifier = Modifier, onClick: () -> Unit) {
  val lit = sel || main && !LocalUi.current.tv
  Row(modifier.clip(round()).background(if (lit) Ink.text else Ink.high).tap(onClick).padding(horizontal = 3.2.u, vertical = pick(2.2, 1.4).u), Arrangement.spacedBy(1.4.u, Alignment.CenterHorizontally), Alignment.CenterVertically) {
    val c = if (lit) Ink.bg else Ink.text
    icon?.let { Icon(it, null, Modifier.size(pick(4.4, 3.2).u), c) }
    if (s.isNotEmpty()) T(s, color = c, bold = main || sel)
  }
}

/** Choices as plain words; the remote's place is white like every other button. */
@Composable fun Words(names: List<String>, sel: Int, modifier: Modifier = Modifier, chosen: Int = -1, space: Dp = 5.u) = Row(modifier, Arrangement.spacedBy((space - WORD.u).coerceAtLeast(0.8.u))) {
  names.forEachIndexed { i, n -> Word(n, i == sel, i == chosen) }
}
@Composable fun Word(s: String, sel: Boolean, chosen: Boolean) = T(s, body, if (sel) Ink.bg else if (chosen) Ink.accentText else Ink.soft, bold = sel || chosen, modifier = Modifier.clip(round()).background(if (sel) Color.White else Color.Transparent).padding(horizontal = WORD.u, vertical = 0.8.u))
/** The room beside a word inside its white mark; a row at the page's edge starts this much earlier. */
const val WORD = 2.2

@Composable internal fun Choice(name: String, note: String, sel: Boolean, chosen: Boolean, onClick: () -> Unit) = Row(Modifier.fillMaxWidth().clip(round()).background(if (sel) Color.White else Color.Transparent).tap(onClick).padding(horizontal = 2.2.u, vertical = pick(2.2, 1.4).u), Arrangement.spacedBy(1.4.u), Alignment.CenterVertically) {
  Column(Modifier.weight(1f)) { T(name, body, if (sel) Ink.bg else if (chosen) Ink.accentText else Ink.soft, bold = sel || chosen); if (note.isNotEmpty()) Small(note, color = if (sel) Ink.dark else Ink.dim) }
  if (chosen) Icon(Ic.check, null, Modifier.size(pick(4.4, 3.4).u), if (sel) Ink.bg else Ink.accentText)
}

/** A list line: name, a note under it, and a value or an arrow ([Face.more]: it opens a page) at the end. */
@Composable fun Entry(f: Face, sel: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
  Count("line")
  val tv = LocalUi.current.tv; val small = if (sel) Ink.dark else Ink.dim
  Row(modifier.fillMaxWidth().clip(round()).background(if (sel) Color.White else Color.Transparent).tap(onClick).padding(horizontal = 2.2.u, vertical = pick(2.2, 1.4).u), Arrangement.spacedBy(gap), Alignment.CenterVertically) {
    if (f.badge != null) Badge(f.badge, f.name, pick(8.6, 6.0).u)
    Column(Modifier.weight(1f)) {
      T(f.name, body, if (sel) Ink.bg else if (f.mark) Ink.accentText else if (!tv) Color.White else Ink.soft, bold = f.mark || sel)
      if (f.note.isNotEmpty()) Small(f.note, 2, color = small)
    }
    if (f.value.isNotEmpty()) Small(f.value, color = if (sel) Ink.bg else if (f.button) Ink.text else small, modifier = if (f.button && !tv) Modifier.border(0.3.u, Ink.line, androidx.compose.foundation.shape.CircleShape).padding(horizontal = 3.2.u, vertical = 1.4.u) else Modifier)
    if (f.more) Icon(Ic.go, null, Modifier.size(pick(4.2, 3.2).u), small)
  }
}

/** An extension's own picture, or its first letter on a quiet colour until it arrives. */
@Composable fun Badge(url: String, name: String, size: Dp) {
  var seen by remember(url) { mutableStateOf(false) }
  Box(Modifier.size(size).clip(round()).background(if (seen) Ink.high else TINTS[(name.hashCode() and 0xffff) % TINTS.size]), Alignment.Center) {
    if (!seen) T((name.removePrefix("Mk").trim().firstOrNull { it.isLetterOrDigit() } ?: '?').uppercase(), sect, bold = true)
    if (url.isNotEmpty()) AsyncImage(url, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, onSuccess = { seen = true })
  }
}
private val TINTS = listOf(Color(0xFF334B5C), Color(0xFF5B4038), Color(0xFF51406B), Color(0xFF2F5A45), Color(0xFF6A4A24), Color(0xFF63303F))

/** A picture's request is made once and asks for one fixed size, so moving or growing a card never loads it again. */
@Composable fun request(url: String, headers: ImmutableMap<String, String>, w: Dp = Dp.Unspecified, h: Dp = Dp.Unspecified): ImageRequest {
  val ctx = LocalContext.current; val d = LocalDensity.current
  return remember(url, headers, w, h, d) { ImageRequest.Builder(ctx).data(url).apply { headers.forEach { (k, v) -> runCatching { addHeader(k, v) } }; if (w != Dp.Unspecified && h != Dp.Unspecified) with(d) { size(w.roundToPx(), h.roundToPx()) } }.build() }
}
/** [w] × [h] = the size it is asked in, when the card's size is known. */
@Composable fun Pic(url: String?, headers: ImmutableMap<String, String>, modifier: Modifier, name: String = "", top: Boolean = false, clear: Boolean = false, w: Dp = Dp.Unspecified, h: Dp = Dp.Unspecified) {
  Box(if (clear) modifier else modifier.background(Ink.card), Alignment.Center) {
    if (name.isNotEmpty()) Small(name, 3, Modifier.padding(1.4.u))
    if (!url.isNullOrBlank()) {
      AsyncImage(request(url, headers, w, h), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = if (top) Alignment.TopCenter else Alignment.Center)
    }
  }
}

@Composable fun Poster(i: Item, wide: Boolean, h: Dp, sel: Boolean, part: Float = 0f, note: String = "", onMore: (() -> Unit)? = null, onClick: () -> Unit) {
  Count("card")
  val w = if (wide) h * 16 / 9 else h * 2 / 3
  Column(Modifier.width(w).tap(onClick)) {
    Box(Modifier.size(w, h).clip(round())) {
      Pic(if (wide) i.wide ?: i.poster else i.poster, i.headers, Modifier.fillMaxSize(), if (LocalUi.current.tv) i.title else "", w = w, h = h)
      if (part > 0) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(0.9.u).background(Ink.high)) { Box(Modifier.fillMaxWidth(part).fillMaxHeight().background(Ink.accent)) }
      if (onMore != null) Icon(Ic.close, L.offShelf, Modifier.align(Alignment.TopEnd).clip(androidx.compose.foundation.shape.CircleShape).clickable(onClick = onMore).padding(2.2.u).clip(androidx.compose.foundation.shape.CircleShape).background(Color(0xB30B0A10)).padding(1.4.u).size(3.8.u), Color.White)
      if (sel) Box(Modifier.fillMaxSize().border(0.7.u, Color.White, round()))
    }
    if (!LocalUi.current.tv) { T(i.title, fine, modifier = Modifier.padding(top = 1.4.u)); if (note.isNotEmpty()) Small(note) }
  }
}

/** The picture of a work over the whole TV screen with its shade, in one layer: what moves over it never draws it again. [high] = words stand higher on it. */
@Composable fun Scene(url: String?, headers: ImmutableMap<String, String>, high: Boolean = false) = Box(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }) {
  Backdrop(url?.replace("/t/p/w780/", "/t/p/w1280/")?.replace("/t/p/w342/", "/t/p/w780/"), headers)
  Shade(high)
}
@Composable private fun Shade(high: Boolean) {
  val rtl = isRtl()
  val side = remember(rtl) { listOf(Color(0xF00B0A10), Color(0x8C0B0A10), Color.Transparent).let { Brush.horizontalGradient(if (rtl) it.reversed() else it) } }
  val low = remember(high) { Brush.verticalGradient(0f to Color.Transparent, (if (high) 0.25f else 0.45f) to Color(0x400B0A10), (if (high) 0.56f else 0.72f) to Color(0xE60B0A10), 1f to Ink.bg) }
  Box(Modifier.fillMaxSize().background(side)); Box(Modifier.fillMaxSize().background(low))
}
/** The new picture comes in over the old one, which stays until the new one is drawn. */
@Composable private fun Backdrop(url: String?, headers: ImmutableMap<String, String>) {
  val layers = remember { mutableStateListOf<String>() }
  LaunchedEffect(url) { androidx.compose.runtime.snapshots.Snapshot.withMutableSnapshot { if (url == null) layers.clear() else { while (layers.size > 1) layers.removeAt(0); if (url !in layers) layers += url } } }
  val done = remember { { u: String -> if (layers.lastOrNull() == u) while (layers.size > 1) layers.removeAt(0) } }
  layers.forEach { u -> androidx.compose.runtime.key(u) { Layer(u, headers, done) } }
}
@Composable private fun Layer(u: String, headers: ImmutableMap<String, String>, done: (String) -> Unit) {
  val a = remember { androidx.compose.animation.core.Animatable(0f) }; val scope = androidx.compose.runtime.rememberCoroutineScope()
  AsyncImage(request(u, headers), null, Modifier.fillMaxSize().graphicsLayer { alpha = a.value }, contentScale = ContentScale.Crop, alignment = FACE,
    onSuccess = { scope.launch { a.animateTo(1f, androidx.compose.animation.core.tween(120)); done(u) } })
}
private val FACE = androidx.compose.ui.BiasAlignment(0f, -0.6f)
/** A button over the picture; the remote's place is white. */
@Composable fun Act(s: String, icon: ImageVector?, sel: Boolean) = Row(Modifier.clip(round()).background(if (sel) Color.White else Color(0x2EFFFFFF)).padding(horizontal = 3.2.u, vertical = 1.4.u), Arrangement.spacedBy(1.4.u), Alignment.CenterVertically) {
  val c = if (sel) Ink.bg else Color.White; if (icon != null) Icon(icon, null, Modifier.size(3.2.u), c); T(s, body, c, bold = sel)
}
/** Name, facts and story of a work above its buttons, the same on the home page and on its own. */
@Composable fun Head(name: String, facts: String, rate: String, about: String) {
  T(name, big, bold = true, modifier = Modifier.fillMaxWidth(0.6f))
  Row(horizontalArrangement = Arrangement.spacedBy(2.2.u)) { T(facts, body, Ink.soft); if (rate.isNotEmpty()) T("★ $rate", body, Ink.star) }
  if (about.isNotEmpty()) T(about, body, Ink.soft, lines = 2, modifier = Modifier.fillMaxWidth(0.48f))
}

/** An ordinary row for a finger. It keeps its place when it leaves the screen and comes back. */
@Composable fun <X : Any> Rail(items: ImmutableList<X>, key: (X) -> Any, kind: String = "card", item: @Composable (Int, X) -> Unit) {
  Count("row")
  LazyRow(state = rememberLazyListState(), contentPadding = PaddingValues(horizontal = edge), horizontalArrangement = Arrangement.spacedBy(gap)) {
    itemsIndexed(items, { _, x -> key(x) }, { _, _ -> kind }) { i, x -> item(i, x) }
  }
}

@Composable fun Busy(modifier: Modifier = Modifier) = if (LocalFront.current) CircularProgressIndicator(modifier.size(pick(8, 7).u), Ink.accent, 0.7.u) else Box(modifier.size(pick(8, 7).u))

/** A text box. On TV it only opens the keyboard after OK. */
@Composable fun Field(value: String, hint: String, sel: Boolean, typing: Boolean, onType: (Boolean) -> Unit, modifier: Modifier = Modifier, onChange: (String) -> Unit, onDone: () -> Unit) {
  val tv = LocalUi.current.tv
  val f = remember { FocusRequester() }; val kb = LocalSoftwareKeyboardController.current
  if (tv && typing) DisposableEffect(Unit) { Remote.typing++; onDispose { Remote.typing--; kb?.hide() } }
  Column(modifier.fillMaxWidth()) { Box(Modifier.fillMaxWidth().clip(round()).background(if (tv) Ink.high else Ink.card).then(if (tv && (sel || typing)) Modifier.border(0.6.u, if (typing) Ink.accent else Color.White, round()) else Modifier).padding(horizontal = 3.2.u, vertical = pick(3.2, 1.4).u), Alignment.CenterStart) {
    val size = body
    if (value.isEmpty()) T(hint, size, if (sel) Ink.soft else Ink.dim)
    if (tv && !typing) T(value, size)
    else {
      BasicTextField(value, onChange, Modifier.fillMaxWidth().focusRequester(f), singleLine = true, textStyle = TextStyle(Ink.text, size), cursorBrush = SolidColor(Ink.accent),
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { kb?.hide(); onType(false); onDone() }))
      if (tv) { LaunchedEffect(Unit) { f.requestFocus(); kb?.show() }; androidx.activity.compose.BackHandler { onType(false) } }
    }
  } }
}

/** Sections on one side, their content on the other. Left and right go between the two, Back returns to the section, and each section keeps its place. */
@Stable class SplitState(start: String? = null) { val side = PadState(start); var inside by mutableStateOf(false); private val pads = HashMap<String, PadState>(); fun pad(k: String) = pads.getOrPut(k) { PadState() } }
@Composable fun Split(title: String, st: SplitState, sections: List<Pair<String, String>>, active: Boolean, busy: Boolean = false, has: (String) -> Boolean = { true }, body: @Composable (key: String, active: Boolean, out: (Int) -> Unit) -> Unit) {
  if (sections.isEmpty()) return
  val list = rememberUpdatedState(sections); val can = rememberUpdatedState(has)
  val at = remember(st) { derivedStateOf { st.side.at?.takeIf { k -> list.value.any { it.first == k } } ?: list.value.first().first } }
  val inside = remember(st) { derivedStateOf { st.inside && can.value(at.value) } }
  OnBack(active && inside.value) { st.inside = false }
  Box(Modifier.fillMaxSize(), Alignment.Center) {
    Column(Modifier.fillMaxWidth(0.68f).fillMaxHeight(if (sections.size > 4) 0.62f else 0.78f), Arrangement.spacedBy(3.2.u)) {
      Row(Modifier.padding(horizontal = 2.2.u), Arrangement.spacedBy(gap), Alignment.CenterVertically) { Head(title); if (busy) Busy(Modifier.size(3.2.u)) }
      Row(Modifier.fillMaxSize(), Arrangement.spacedBy(4.6.u)) {
        Side(st, sections, inside, at, { can.value(it) }, active, Modifier.weight(0.32f).fillMaxHeight())
        Box(Modifier.weight(0.68f).fillMaxHeight()) { body(at.value, active && inside.value) { if (it < 0) st.inside = false } }
      }
    }
  }
}
@Composable private fun Side(st: SplitState, sections: List<Pair<String, String>>, inside: State<Boolean>, at: State<String>, has: (String) -> Boolean, active: Boolean, modifier: Modifier) {
  val mark = remember(st) { derivedStateOf { if (inside.value) at.value else null } }
  Pad(st.side, sections.map { (k, n) -> Line(k, ok = { st.inside = has(k) }, face = Face(n, mark = mark.value == k, big = true)) }, modifier, active && !inside.value, PaddingValues(bottom = 7.u), 0.6.u, onSide = { if (it > 0) st.inside = has(at.value) })
}

/** A long list that builds only what is on screen. */
@Composable fun Down(count: Int, at: () -> Int, onAt: (Int) -> Unit, active: Boolean, onSide: (Int) -> Unit, onOk: (Int) -> Unit, modifier: Modifier = Modifier, space: Dp = 0.u, onTop: (() -> Unit)? = null, key: (Int) -> Any = { it }, item: @Composable (n: Int, on: Boolean, here: Boolean) -> Unit) {
  val tv = LocalUi.current.tv; val rtl = isRtl(); val size = rememberUpdatedState(count); val place = rememberUpdatedState(at); val live = rememberUpdatedState(active)
  val here = remember { derivedStateOf { place.value().coerceIn(0, (size.value - 1).coerceAtLeast(0)) } }
  val st = remember { LazyListState((here.value - 3).coerceAtLeast(0)) }
  OnRemote(active) { g, n ->
    val i = here.value
    when (g) {
      Go.Up, Go.Down -> if (g == Go.Up && i == 0) onTop?.invoke() else if (count > 0) onAt((i + (if (g == Go.Up) -1 else 1) * (if (n > 30) 5 else 1)).coerceIn(0, count - 1))
      Go.Left, Go.Right -> onSide(g.step(rtl))
      Go.Ok -> if (count > 0) onOk(i)
      else -> return@OnRemote false
    }
    true
  }
  if (tv) LaunchedEffect(Unit) {
    snapshotFlow { here.value to size.value }.collectLatest { (i, _) ->
      val f = st.layoutInfo; val v = f.visibleItemsInfo.firstOrNull { it.index == i }
      if (v == null || v.offset < 0 || v.offset + v.size > f.viewportEndOffset - f.afterContentPadding) { if (v == null) st.scrollToItem((i - 3).coerceAtLeast(0)) else st.animateScrollToItem((i - 3).coerceAtLeast(0)) }
    }
  }
  val draw = rememberUpdatedState(item)
  LazyColumn(modifier.fillMaxSize(), st, PaddingValues(bottom = 10.u), verticalArrangement = Arrangement.spacedBy(space), userScrollEnabled = !tv) {
    items(count, { key(it) }, { "line" }) { n ->
      val mine = remember(n) { derivedStateOf { here.value == n } }; val on = remember(n) { derivedStateOf { here.value == n && live.value } }
      draw.value(n, on.value, mine.value)
    }
  }
}

/** One big card that stays in its place while the next works slide towards it. Only the pictures change, so nothing is measured again. */
@Composable fun Reel(items: ImmutableList<Item>, at: Int, sel: Boolean, h: Dp, end: String? = null, part: (Int) -> Float = { 0f }) {
  Count("row.tv")
  val rtl = isRtl(); val count = items.size + if (end != null) 1 else 0; if (count == 0) return
  val here = at.coerceIn(0, count - 1); val big = h * 1.78f; val small = h * 0.667f; val space = 2.6.u
  val slide = sliding(here)
  Box(Modifier.fillMaxWidth().height(h)) {
    Row(Modifier.wrapContentWidth(Alignment.Start, true).graphicsLayer { translationX = slide.value * (small + space).toPx() * if (rtl) -1 else 1 }.padding(start = edge), Arrangement.spacedBy(space)) {
      for (i in here until minOf(count, here + 8)) androidx.compose.runtime.key(items.getOrNull(i)?.key ?: "end") { ReelCard(items.getOrNull(i), end.orEmpty(), i == here, sel && i == here, big, small, h, part(i)) }
    }
  }
  // The next wide picture is fetched while the remote rests, so it is ready when it is reached.
  val ctx = LocalContext.current
  LaunchedEffect(here) { kotlinx.coroutines.delay(500); items.getOrNull(here + 1)?.wide?.let { coil.Coil.imageLoader(ctx).enqueue(ImageRequest.Builder(ctx).data(it).size((big.value * ctx.resources.displayMetrics.density).toInt(), (h.value * ctx.resources.displayMetrics.density).toInt()).build()) } }
}
/** How far the row still has to slide, in cards; it is read only while drawing. Quick steps do not slide. */
@Composable fun sliding(here: Int): androidx.compose.animation.core.Animatable<Float, androidx.compose.animation.core.AnimationVector1D> {
  val past = remember { longArrayOf(here.toLong(), 0L) }
  val slide = remember(here) { val d = here - past[0].toInt(); val now = android.os.SystemClock.uptimeMillis(); val calm = now - past[1] > 170; past[0] = here.toLong(); past[1] = now; androidx.compose.animation.core.Animatable(if (calm && d in -1..1) d.toFloat() else 0f) }
  LaunchedEffect(slide) { if (slide.value != 0f) slide.animateTo(0f, androidx.compose.animation.core.tween(150)) }
  return slide
}
/** One card of the row: it is drawn again only when it becomes the big one or stops being it. */
@Composable private fun ReelCard(x: Item?, end: String, on: Boolean, sel: Boolean, big: Dp, small: Dp, h: Dp, part: Float) {
  Count("card.tv")
  Box(Modifier.size(if (on) big else small, h).clip(round()).background(Ink.card), Alignment.Center) {
    if (x == null) T(end, if (on) head else body, bold = on)
    else {
      Pic(x.poster ?: x.wide, x.headers, Modifier.fillMaxSize(), x.title, top = on, w = if (x.wide == null && on) big else small, h = h)
      if (on && x.wide != null) Wide(x.wide, x.headers, big, h)
      if (part > 0) Box(Modifier.align(Alignment.BottomStart).padding(if (on) 2.2.u else 0.u).fillMaxWidth().height(1.u).background(Color(0xB3454147))) { Box(Modifier.fillMaxWidth(part).fillMaxHeight().background(Ink.accent)) }
    }
    if (sel) Box(Modifier.fillMaxSize().border(0.8.u, Color.White, round()))
  }
}
/** The wide picture comes once the remote rests on the card. */
@Composable private fun Wide(url: String, headers: ImmutableMap<String, String>, w: Dp, h: Dp) {
  var rest by remember { mutableStateOf(false) }; LaunchedEffect(Unit) { kotlinx.coroutines.delay(180); rest = true }
  if (rest) Pic(url, headers, Modifier.fillMaxSize(), clear = true, w = w, h = h)
}

/** One shelf on a TV: its name, the big card and what it is. [next] is the shelf that comes below. */
@Composable fun Showcase(title: String, items: ImmutableList<Item>, at: Int, sel: Boolean, h: Dp, watch: ImmutableList<app.kagem.core.Watch>? = null, more: Boolean = false, next: String? = null) {
  val c = at.coerceIn(0, (items.size - if (more) 0 else 1).coerceAtLeast(0)); val item = items.getOrNull(c); val w = watch?.getOrNull(c)
  Sect(title, Modifier.padding(horizontal = edge).padding(bottom = 2.2.u))
  androidx.compose.runtime.key(title) { Reel(items, c, sel, h, if (more) L.more else null) { watch?.getOrNull(it)?.part ?: 0f } }
  Row(Modifier.fillMaxWidth().padding(horizontal = edge).padding(top = 2.2.u), Arrangement.spacedBy(3.2.u)) {
    Column(Modifier.weight(1f), Arrangement.spacedBy(0.4.u)) {
      if (item != null) {
        Row(horizontalArrangement = Arrangement.spacedBy(3.2.u)) { T(item.title, head, bold = true, modifier = Modifier.weight(1f, false).alignByBaseline()); Small(w?.note() ?: item.note(), modifier = Modifier.alignByBaseline(), color = Ink.soft) }
        if (w == null && item.about.isNotEmpty()) T(item.about, fine, Ink.dim, lines = 2)
      } else T(L.more, head, bold = true)
    }
    if (next != null) Row(Modifier.padding(top = 2.2.u), Arrangement.spacedBy(0.8.u), Alignment.CenterVertically) { Small(next); Icon(Ic.down, null, Modifier.size(3.2.u), Ink.dim) }
  }
}

/** Rounded choices in one row for a finger. */
@Composable fun Pills(names: List<String>, chosen: Int, modifier: Modifier = Modifier, inset: Dp = edge, onPick: (Int) -> Unit) {
  val st = remember { LazyListState((chosen - 1).coerceAtLeast(0)) }; val pick = rememberUpdatedState(onPick)
  LazyRow(modifier.fillMaxWidth(), st, PaddingValues(horizontal = inset), horizontalArrangement = Arrangement.spacedBy(gap)) {
    itemsIndexed(names, contentType = { _, _ -> "pill" }) { i, n -> Pill(n, i == chosen) { pick.value(i) } }
  }
}
@Composable private fun Pill(n: String, on: Boolean, onClick: () -> Unit) = Box(Modifier.clip(androidx.compose.foundation.shape.CircleShape).then(if (on) Modifier.background(Ink.text) else Modifier.border(0.3.u, Ink.line, androidx.compose.foundation.shape.CircleShape)).clickable(onClick = onClick).padding(horizontal = 4.6.u, vertical = 1.4.u)) { T(n, body, if (on) Ink.bg else Ink.text) }

@Composable fun Modifier.screen() = if (LocalUi.current.tv) fillMaxSize() else fillMaxSize().statusBarsPadding().imePadding()
