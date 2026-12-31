package app.kagem.ui

import kotlinx.coroutines.flow.collectLatest
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.draw.drawBehind
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.DisposableEffect
import app.kagem.core.Device
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import app.kagem.core.Prefs
import app.kagem.play.Phase
import app.kagem.play.Play
import com.lagradost.cloudstream3.CommonActivity
import kotlinx.coroutines.delay

private val plain = CaptionStyleCompat(android.graphics.Color.WHITE, android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT, CaptionStyleCompat.EDGE_TYPE_OUTLINE, android.graphics.Color.BLACK, Typeface.DEFAULT_BOLD)
private val backed = CaptionStyleCompat(android.graphics.Color.WHITE, 0x99000000.toInt(), android.graphics.Color.TRANSPARENT, CaptionStyleCompat.EDGE_TYPE_NONE, android.graphics.Color.BLACK, Typeface.DEFAULT_BOLD)
private var shape by mutableIntStateOf(AspectRatioFrameLayout.RESIZE_MODE_FIT)

private fun clock(ms: Long): String { val s = ms / 1000; return if (s >= 3600) "%d:%02d:%02d".format(java.util.Locale.US, s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(java.util.Locale.US, s / 60, s % 60) }

/** The picture and its controls. The bar always runs left to right; names and lists follow the language. */
@Composable fun BoxScope.PlayerView(p: Play, title: String, full: Boolean, free: Boolean, hasEps: Boolean, next: (() -> Unit)?, onFull: () -> Unit, onBack: () -> Unit, onPanel: (String) -> Unit) {
  Count("player")
  val tv = LocalUi.current.tv; val dir = LocalLayoutDirection.current
  var show by remember { mutableStateOf(true) }; val touch = remember { mutableIntStateOf(0) }
  // The remote's place: 0 = the bar, 1 = the words above it.
  var line by remember { mutableIntStateOf(0) }; var col by remember { mutableIntStateOf(0) }
  val stuck = p.phase == Phase.Failed || p.phase == Phase.NoLinks
  val idle = rememberUpdatedState(free)
  LaunchedEffect(p) { snapshotFlow { Triple(show && p.playing && idle.value, touch.intValue, 0) }.collectLatest { if (it.first) { delay(4000); show = false; line = 0 } } }

  val names = buildList {
    if (next != null) add(Triple(L.next, Ic.next, "next"))
    if (hasEps) add(Triple(L.episodes, Ic.list, "eps"))
    if (p.subs.isNotEmpty() || p.texts.isNotEmpty() || p.audio.size > 1) add(Triple(L.subsAudio, Ic.cc, "subs"))
    add(Triple(L.source, Ic.swap, "source"))
    add(Triple(L.others, Ic.dots, "more"))
  }
  fun pick(k: String) { touch.intValue++; if (k == "next") next?.invoke() else onPanel(k) }
  if (!stuck) OnRemote(free) { g, n ->
    touch.intValue++
    val c = col.coerceIn(0, names.size - 1); val words = show && (line == 1 || p.live)
    fun jump(d: Int) { if (!p.live) p.nudge(d * Prefs.seek * if (n > 25) 6 else if (n > 8) 3 else 1); show = true }
    when (g) {
      Go.PlayPause -> { p.toggle(); show = true }
      Go.Forward -> jump(1); Go.Rewind -> jump(-1)
      Go.Ok -> if (words) pick(names[c].third) else { p.toggle(); show = true }
      Go.Up -> if (!show) { show = true; line = 0 } else line = 1
      Go.Down -> if (!show) { show = true; line = 0 } else line = 0
      Go.Left, Go.Right -> if (words) col = (c + g.step(false)).coerceIn(0, names.size - 1) else jump(if (g == Go.Right) 1 else -1)
    }
    true
  }
  OnBack(tv && free && show && p.phase == Phase.Playing) { show = false; line = 0 }

  AndroidView({ c -> androidx.media3.ui.PlayerView(c).apply { useController = false; setShutterBackgroundColor(android.graphics.Color.BLACK); keepScreenOn = true; isFocusable = false; setKeepContentOnPlayerReset(true); subtitleView?.visibility = android.view.View.GONE; player = p.exo } }, Modifier.fillMaxSize(),
    onRelease = { it.player = null }) { v ->
    if (v.player !== p.exo) v.player = p.exo
    v.resizeMode = if (full) shape else AspectRatioFrameLayout.RESIZE_MODE_FIT
    v.keepScreenOn = p.playing || p.phase != Phase.Playing
  }
  val lift = when { Device.small -> 0.07f; !free && (tv || full) -> SHEET + 0.04f; show && !stuck && tv -> 0.38f; show && !stuck -> if (full) 0.28f else 0.2f; else -> 0.07f }
  AndroidView({ c -> SubtitleView(c).apply { setApplyEmbeddedFontSizes(false) } }, Modifier.fillMaxSize()) { v ->
    v.setStyle(if (Prefs.subBack) backed else plain); v.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * Prefs.subSize / 100f); v.setBottomPaddingFraction(lift); v.setCues(if (stuck) emptyList() else p.cues)
  }

  if (!tv) Box(Modifier.fillMaxSize().pointerInput(p) {
    detectTapGestures(onTap = { show = !show; touch.intValue++ }, onDoubleTap = { o -> if (!p.live) { val f = o.x / size.width; if (f < 0.4f) p.nudge(-Prefs.seek) else if (f > 0.6f) p.nudge(Prefs.seek) else p.toggle() }; touch.intValue++ })
  })

  if (stuck && !Device.small) Box(Modifier.fillMaxSize().background(Ink.veil), Alignment.Center) {
    if (free || !tv && !full) Notice(if (p.phase == Phase.NoLinks) L.noLinks else L.failed, title, buildList<Pair<String, () -> Unit>> {
      add(L.otherSource to { onPanel("source") }); add(L.retry to { p.ep?.let { p.open(it, p.label, p.pos) } })
    }, free)
    return
  }
  if (p.phase != Phase.Playing) Column(Modifier.align(Alignment.Center), Arrangement.spacedBy(2.2.u), Alignment.CenterHorizontally) { Busy(); if (p.phase == Phase.Finding) T(L.finding) }
  val small = !full && !tv; val bar = !(Device.small || !show || !free && !small)
  DisposableEffect(p, bar) { p.watched = bar; onDispose { p.watched = false } }
  if (!bar) return

  val tag = listOf(p.label, if (p.height > 0) "\u2066${p.height}p\u2069" else "", if (p.live) L.live else "").filter { it.isNotEmpty() }.joinToString(" · ")
  if (tv) {
    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(0.46f).background(Brush.verticalGradient(0f to Color.Transparent, 0.6f to Color(0xB3000000), 1f to Color(0xF2000000))))
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
      Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = edge).padding(bottom = 4.6.u), Arrangement.spacedBy(2.2.u)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.2.u)) { T(title, head, bold = true, modifier = Modifier.weight(1f, false)); if (tag.isNotEmpty()) T(tag, fine, Ink.soft) }
        Row(Modifier.offset(x = -WORD.u), Arrangement.spacedBy((5 - WORD).u)) { val on = if (free && (line == 1 || p.live)) col.coerceIn(0, names.size - 1) else -1; names.forEachIndexed { i, n -> Word(n.first, i == on, false) } }
        if (!p.live) {
          Bar(p, line == 0, Modifier.fillMaxWidth()) {}
          Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(1.4.u)) { Clock(p); if (!p.wants) Icon(Ic.pause, null, Modifier.size(3.6.u), Color.White) }
            Whole(p)
          }
        }
      }
    }
    return
  }
  Box(Modifier.fillMaxSize().background(Color(if (small) 0x59000000 else 0x80000000)).pointerInput(p) { detectTapGestures(onTap = { show = false }, onDoubleTap = { o -> if (!p.live) p.nudge(if (o.x < size.width / 2) -Prefs.seek else Prefs.seek); touch.intValue++ }) }) {
    Row(Modifier.align(Alignment.TopStart).fillMaxWidth().padding(horizontal = if (small) 0.8.u else edge, vertical = if (small) 0.8.u else 2.2.u), Arrangement.spacedBy(if (small) 0.u else gap), Alignment.CenterVertically) {
      Icon(Ic.back, L.exit, Modifier.clip(CircleShape).clickable(onClick = onBack).padding(3.2.u).size(6.u), Color.White)
      Column(Modifier.weight(1f)) { if (!small) T(title, sect, bold = true); Small(tag, color = Ink.text) }
      if (small) names.filter { it.third == "subs" || it.third == "more" }.forEach { (n, i, k) -> Icon(i, n, Modifier.clip(CircleShape).clickable { pick(k) }.padding(3.2.u).size(6.u), Color.White) }
    }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
      if (p.phase == Phase.Playing) Row(Modifier.align(Alignment.Center), Arrangement.spacedBy(if (small) 7.u else 11.u), Alignment.CenterVertically) {
        val big = if (small) 11.u else 13.u
        if (!p.live) Icon(Ic.rew, "-${Prefs.seek}", Modifier.clip(CircleShape).clickable { p.nudge(-Prefs.seek); touch.intValue++ }.padding(3.2.u).size(8.u), Color.White)
        Icon(if (p.wants) Ic.pause else Ic.play, null, Modifier.clip(CircleShape).clickable { p.toggle(); touch.intValue++ }.padding(2.2.u).size(big), Color.White)
        if (!p.live) Icon(Ic.fwd, "+${Prefs.seek}", Modifier.clip(CircleShape).clickable { p.nudge(Prefs.seek); touch.intValue++ }.padding(3.2.u).size(8.u), Color.White)
      }
      Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = if (small) 0.u else 1.4.u), Arrangement.spacedBy(0.u)) {
        Row(Modifier.padding(start = if (small) 3.2.u else edge, end = if (small) 0.u else 0.8.u), Arrangement.spacedBy(2.2.u), Alignment.CenterVertically) {
          if (!p.live) { Clock(p); Bar(p, false, Modifier.weight(1f)) { touch.intValue++ }; Whole(p) } else Box(Modifier.weight(1f))
          Icon(Ic.full, L.fill, Modifier.clip(CircleShape).clickable(onClick = onFull).padding(3.2.u).size(5.6.u), Color.White)
        }
        if (!small) CompositionLocalProvider(LocalLayoutDirection provides dir) {
          Row(Modifier.fillMaxWidth().padding(horizontal = edge), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
            names.forEach { (n, i, k) -> Row(Modifier.clip(round()).clickable { pick(k) }.padding(horizontal = 3.2.u, vertical = 4.6.u), Arrangement.spacedBy(1.4.u), Alignment.CenterVertically) { Icon(i, null, Modifier.size(5.u), Color.White); T(n, body) } }
          }
        }
      }
    }
  }
}

/** The time says a new thing once a second, and only these words change. */
@Composable private fun Clock(p: Play) { Count("player.clock"); val s by remember(p) { derivedStateOf { clock(p.aim ?: p.time) } }; T(s, fine) }
@Composable private fun Whole(p: Play) { val s by remember(p) { derivedStateOf { clock(p.dur) } }; T(s, fine) }

/** The bar is composed once; time, buffer and finger are read while drawing. It always runs left to right. */
@Composable private fun Bar(p: Play, sel: Boolean, modifier: Modifier, onTouch: () -> Unit) {
  Count("player.bar")
  val drag = remember { mutableStateOf<Float?>(null) }; val touched = rememberUpdatedState(onTouch)
  val h = pick(0.9, if (sel) 1.4 else 0.8).u; val dot = pick(3.4, if (sel) 3.2 else 0.0).u
  Box(modifier.height(pick(8, 4).u).then(if (LocalUi.current.tv) Modifier else Modifier
    .pointerInput(p) { detectTapGestures { p.seekTo((it.x / size.width * p.dur).toLong()); touched.value() } }
    .pointerInput(p) { detectHorizontalDragGestures({ drag.value = it.x / size.width }, { drag.value?.let { d -> p.seekTo((d * p.dur).toLong()) }; drag.value = null; touched.value() }, { drag.value = null }) { c, _ -> drag.value = (c.position.x / size.width).coerceIn(0f, 1f); touched.value() } })
    .drawBehind {
      val dur = p.dur; val f = drag.value ?: if (dur > 0) ((p.aim ?: p.time).toFloat() / dur).coerceIn(0f, 1f) else 0f
      val t = h.toPx(); val y = (size.height - t) / 2; val round = CornerRadius(t / 2)
      fun line(c: Color, part: Float) { if (part > 0) drawRoundRect(c, Offset(0f, y), Size(size.width * part, t), round) }
      line(Color(0x4DFFFFFF), 1f); if (dur > 0) line(Color(0x66FFFFFF), (p.buffered.toFloat() / dur).coerceIn(0f, 1f)); line(Ink.accent, f)
      val d = dot.toPx(); if (d > 0) drawCircle(Color.White, d / 2, Offset((size.width - d) * f + d / 2, size.height / 2))
    })
}

private val sizes = listOf(80, 100, 130, 160)
private fun flat(l: List<String>) = l.mapIndexed { i, n -> val same = l.take(i).count { it == n }; if (same > 0) "$n ${same + 1}" else n }

/** The player's lists: one kind of sheet at the bottom, and the video goes on behind it. */
@Composable fun BoxScope.PlayerSheet(which: String, p: Play, title: String, more: List<Col>, onClose: () -> Unit) {
  when (which) {
    "subs" -> {
      val inside = p.texts; val files = p.subs.sortedByDescending { p.wanted(it) }
      val now = when { !p.textOn -> 0; p.sub != null -> 1 + inside.size + files.indexOfFirst { it.url == p.sub?.url }; else -> 1 + inside.indexOfFirst { it.on } }
      val cols = buildList {
        if (inside.isNotEmpty() || files.isNotEmpty()) add(Col("subs", L.subs, flat(listOf(L.none) + inside.map { it.label } + files.map { it.lang }), now, weight = 1.3f) { i ->
          when { i == 0 -> p.pickSub(null); i <= inside.size -> p.pickText(inside[i - 1]); else -> p.pickSub(files[i - 1 - inside.size]) } })
        if (p.audio.size > 1) add(Col("audio", L.audio, flat(p.audio.map { it.label }), p.audio.indexOfFirst { it.on }) { p.pickAudio(p.audio[it]) })
        if (inside.isNotEmpty() || files.isNotEmpty()) add(Col("size", L.textSize, sizes.map { "$it%" }, sizes.indexOf(Prefs.subSize)) { Prefs.subSize = sizes[it] })
        if (p.sub != null) add(Col("time", L.timing + if (p.shift != 0L) " \u2066%+.1f\u2069 ".format(java.util.Locale.US, p.shift / 1000f) + L.sec else "", listOf(L.earlier, L.later, L.reset)) { p.shiftBy(when (it) { 0 -> -250L; 1 -> 250L; else -> 0L }) })
      }
      Sheet(cols, onClose = onClose)
    }
    "source" -> { val l = p.ordered
      Sheet(listOf(Col("servers", L.servers, l.map { it.name.ifBlank { it.source } }, l.indexOfFirst { it.url == p.link?.url }, l.map { x -> listOf(if (x.quality in 1..5000 && x.quality != 400) "\u2066${x.quality}p\u2069" else "", if (p.isDead(x)) L.failedDot else "").filter { it.isNotEmpty() }.joinToString(" · ") }, 1.2f) { p.pick(l[it]); onClose() }) + more, if (l.isEmpty()) 1 else 0, onClose) }
    "eps" -> Sheet(more, more.size - 1, onClose)
    "more" -> {
      val rates = listOf(0.75f, 1f, 1.25f, 1.5f, 2f); val shapes = listOf(AspectRatioFrameLayout.RESIZE_MODE_FIT, AspectRatioFrameLayout.RESIZE_MODE_ZOOM, AspectRatioFrameLayout.RESIZE_MODE_FILL)
      Sheet(listOf(Col("speed", L.speed, rates.map { "$it×" }, rates.indexOf(p.speed)) { p.rate(rates[it]) }, Col("shape", L.shape, listOf(L.fit, L.fill, L.stretch), shapes.indexOf(shape)) { shape = shapes[it] }, Col("out", L.others, listOf(L.outside), weight = 1.3f) { onClose(); outside(p, title) }), onClose = onClose)
    }
  }
}

private fun outside(p: Play, title: String) {
  val l = p.link ?: return; val a = CommonActivity.activity ?: return
  p.pause()
  val heads = l.getAllHeaders()
  val i = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(l.url), if (l.isM3u8) "application/x-mpegURL" else "video/*").putExtra("title", title).putExtra("position", p.pos.toInt())
    .putExtra("headers", heads.flatMap { listOf(it.key, it.value) }.toTypedArray()).putExtra("android.media.intent.extra.HTTP_HEADERS", Bundle().apply { heads.forEach { (k, v) -> putString(k, v) } })
  try { a.startActivity(Intent.createChooser(i, L.outside)) } catch (_: Exception) { CommonActivity.showToast(L.noOutside) }
}
