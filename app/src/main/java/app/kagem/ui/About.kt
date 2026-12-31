package app.kagem.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.kagem.BuildConfig
import app.kagem.R
import app.kagem.engine.Update
import com.lagradost.cloudstream3.CommonActivity

/** Kept left to right inside Arabic words. */
private val handle = "\u2066@${BuildConfig.CHANNEL.substringAfterLast('/')}\u2069"

private fun visit(u: String) { val a = CommonActivity.activity ?: return; runCatching { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { CommonActivity.showToast(u, 1) } }

/** An address as a square for a phone's camera (about.properties): the side, a dot, one bit for each cell; the cells overlap by a hair, so no light shows between them. */
private fun square(s: String): ImageVector? {
  val n = s.substringBefore('.').toIntOrNull() ?: return null; val hex = s.substringAfter('.')
  val dark = buildString { for (i in 0 until n * n) if (hex[i / 4].digitToInt(16) shr (3 - i % 4) and 1 == 1) append("M${i % n},${i / n}h1.04v1.04h-1.04z") }
  return ImageVector.Builder("code", n.dp, n.dp, n.toFloat(), n.toFloat()).addPath(PathParser().parsePathString(dark).toNodes(), fill = SolidColor(Ink.bg)).build()
}
private class Link(val key: String, val url: String, code: String) { val code by lazy { square(code) }; val name get() = when (key) { "channel" -> L.channel; "github" -> L.codeAt; else -> L.support } }
private val CHANNEL = Link("channel", BuildConfig.CHANNEL, BuildConfig.CHANNEL_CODE)
private val LINKS = listOf(CHANNEL, Link("github", BuildConfig.GITHUB, BuildConfig.GITHUB_CODE), Link("support", BuildConfig.SUPPORT, BuildConfig.SUPPORT_CODE), Link("support2", BuildConfig.SUPPORT2, BuildConfig.SUPPORT2_CODE)).filter { it.url.isNotEmpty() }
@Composable private fun Code(l: Link, size: Double) = l.code?.let { Image(it, l.url, Modifier.clip(round()).background(Color.White).padding((size / 12).u).size(size.u)) }

/** Told once, over the home page of a new install. A television has no Telegram, so it shows a code; the remote has one button and Back closes it too. */
@Composable internal fun Join(end: () -> Unit) = Box(Modifier.fillMaxSize().background(Color(0xB3000000)).clickable(null, null, onClick = {})) {
  androidx.activity.compose.BackHandler { end() }
  OnRemote(over = true) { g, _ -> if (g == Go.Ok) end(); true }
  if (LocalUi.current.tv) Row(Modifier.align(Alignment.Center).clip(round()).background(Ink.card).padding(7.u), Arrangement.spacedBy(7.u), Alignment.CenterVertically) {
    Column(Modifier.width(66.u)) {
      Sect(L.joinT); T(L.joinNote, body, Ink.dim, lines = 3, modifier = Modifier.padding(top = 1.4.u)); if (CHANNEL.code != null) T(L.scan, body, Ink.dim, lines = 2)
      T(handle, body, Ink.accentText, modifier = Modifier.padding(top = 2.2.u, bottom = 4.6.u)); Act(L.fineOk, null, true)
    }
    Code(CHANNEL, 38.0)
  }
  else Column(Modifier.align(Alignment.BottomCenter).widthIn(max = 110.u).fillMaxWidth().clip(RoundedCornerShape(topStart = 5.u, topEnd = 5.u)).background(Ink.card).navigationBarsPadding().padding(horizontal = 7.u, vertical = 7.u), horizontalAlignment = Alignment.CenterHorizontally) {
    Icon(Ic.plane, null, Modifier.size(9.u), Ink.accentText)
    Text(L.joinT, Modifier.padding(top = 2.2.u), Ink.text, fontSize = sect, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, textAlign = TextAlign.Center)
    Text(L.joinNote, Modifier.padding(top = 1.4.u), Ink.dim, fontSize = body, lineHeight = body * 1.4f, textAlign = TextAlign.Center)
    T(handle, body, Ink.accentText, modifier = Modifier.padding(top = 1.4.u, bottom = 4.6.u))
    Btn(L.joinGo, false, main = true, modifier = Modifier.fillMaxWidth()) { end(); visit(CHANNEL.url) }
    Btn(L.tgLater, false, modifier = Modifier.padding(top = 2.2.u).fillMaxWidth(), onClick = end)
  }
}

/** A new version: what it brings, then the download, then Android's own question. The remote starts on "later", like every question. */
@Composable internal fun Newer() = Box(Modifier.fillMaxSize().background(Color(0xB3000000)).clickable(null, null, onClick = {})) {
  val n = Update.news ?: return@Box; val step = Update.step; val tv = LocalUi.current.tv; val rtl = isRtl()
  val loading = step == Update.Step.Loading || step == Update.Step.Installing // One button then.
  val go = when (step) { Update.Step.Ready -> L.installIt; Update.Step.Failed -> L.retry; else -> L.updateIt }
  var c by remember { mutableIntStateOf(0) }
  androidx.activity.compose.BackHandler { Update.later() }
  OnRemote(over = true) { g, _ -> when (g) { Go.Left, Go.Right -> if (!loading) c = (c + g.step(rtl)).coerceIn(0, 1); Go.Ok -> if (loading || c == 0) Update.later() else { c = 0; Update.get() }; else -> {} }; true }
  Column((if (tv) Modifier.align(Alignment.Center).width(100.u).clip(round()) else Modifier.align(Alignment.BottomCenter).widthIn(max = 110.u).fillMaxWidth().clip(RoundedCornerShape(topStart = 5.u, topEnd = 5.u))).background(Ink.card).then(if (tv) Modifier else Modifier.navigationBarsPadding()).padding(7.u), Arrangement.spacedBy(2.2.u)) {
    Sect("${L.newV} \u2066${n.version}\u2069")
    Small("${L.youHave} \u2066${BuildConfig.VERSION_NAME}\u2069" + if (n.size > 0) " · \u2066${"%.1f".format(java.util.Locale.US, n.size / 1e6)}\u2069 ${L.mb}" else "")
    when (step) {
      Update.Step.Loading -> { T("${L.loadingV} \u2066${(Update.part * 100).toInt()}%\u2069", body, Ink.soft, modifier = Modifier.padding(top = 1.4.u)); Box(Modifier.fillMaxWidth().height(1.2.u).clip(round()).background(Ink.high)) { Box(Modifier.fillMaxWidth(Update.part).fillMaxHeight().background(Ink.accent)) } }
      Update.Step.Installing -> { T(L.puttingV, body, Ink.soft, lines = 3, modifier = Modifier.padding(top = 1.4.u)); Busy(Modifier.size(pick(6, 5).u)) }
      Update.Step.Ready -> T(L.readyV, body, Ink.soft, lines = 4, modifier = Modifier.padding(top = 1.4.u))
      Update.Step.Failed -> T(L.badV, body, Ink.bad, lines = 3, modifier = Modifier.padding(top = 1.4.u))
      else -> n.notes.forEach { Row(horizontalArrangement = Arrangement.spacedBy(2.2.u)) { T("•", body, Ink.accentText); T(it, body, Ink.soft, lines = 2) } }
    }
    val no = if (step == Update.Step.Loading) L.cancel1 else L.tgLater
    if (tv) Row(Modifier.padding(top = 2.2.u), Arrangement.spacedBy(3.2.u)) { Act(no, null, loading || c == 0); if (!loading) Act(go, null, c == 1) }
    else { if (!loading) Btn(go, false, main = true, modifier = Modifier.padding(top = 2.2.u).fillMaxWidth()) { Update.get() }; Btn(no, false, modifier = Modifier.fillMaxWidth()) { Update.later() } }
  }
}

/** The app itself: its channel, who makes it, what it is built on. */
class AboutPage : Page() {
  private val st = PadState()
  @Composable private fun Logo(w: Double, modifier: Modifier = Modifier) = Image(painterResource(if (L.code == "ar") R.drawable.word_ar else R.drawable.word_en), "Kage Lite", modifier.width(w.u), contentScale = ContentScale.FillWidth)
  private fun place(l: Link) = when { l.key == "channel" -> handle; l.key == "github" -> "GitHub"; "paypal" in l.url -> "PayPal"; "ko-fi" in l.url -> "Ko-fi"; else -> "" }
  private fun link(l: Link, tv: Boolean) = row(l.key, l.name, place(l), more = !tv) { if (tv && l.code != null) CommonActivity.showToast(L.scan, 0) else visit(l.url) }
  private fun lines(tv: Boolean) = LINKS.filter { it === CHANNEL }.map { link(it, tv) } + listOfNotNull(if (BuildConfig.MAKER.isEmpty()) null else row("maker", L.maker, BuildConfig.MAKER) {}) + LINKS.filter { it !== CHANNEL }.map { link(it, tv) } +
    listOf(row("libs", L.libs, "GPL-3.0", more = true) { Nav.open(LibsPage()) }, row("version", L.version, BuildConfig.VERSION_NAME) {}) + listOfNotNull(if (Update.place.isEmpty()) null else row("update", L.lookV, if (Update.step == Update.Step.Looking) "…" else Update.news?.version.orEmpty()) { Update.ask() })
  /** The square follows the remote, and stays on the last link it stood on. */
  @Composable private fun Square() { val l = LINKS.firstOrNull { it.key == st.at }?.also { last = it } ?: last; if (l?.code != null) Column(horizontalAlignment = Alignment.CenterHorizontally) { Code(l, 38.0); T(if (l.key.startsWith("support")) "${l.name} \u2066(${place(l)})\u2069" else l.name, body, modifier = Modifier.padding(top = 2.2.u)); T(L.scan, fine, Ink.dim) } }
  private var last = LINKS.firstOrNull()
  @Composable override fun Show() = if (LocalUi.current.tv) Row(Modifier.fillMaxSize(), Arrangement.spacedBy(12.u, Alignment.CenterHorizontally), Alignment.CenterVertically) {
    Column(Modifier.width(74.u)) {
      Logo(44.0, Modifier.padding(start = 2.2.u)); T(L.whatIs, body, Ink.dim, modifier = Modifier.padding(start = 2.2.u, top = 2.2.u, bottom = 3.2.u))
      Pad(st, lines(true), Modifier.fillMaxWidth(), space = 0.6.u)
    }
    Square()
  }
  else Column(Modifier.screen(), horizontalAlignment = Alignment.CenterHorizontally) {
    Row(Modifier.fillMaxWidth().padding(horizontal = edge, vertical = 4.6.u), Arrangement.spacedBy(gap), Alignment.CenterVertically) { Back(); Head(L.about) }
    Pad(st, listOf(Line("logo", 0) { Column(Modifier.fillMaxWidth().padding(vertical = 7.u), Arrangement.spacedBy(3.2.u), Alignment.CenterHorizontally) { Logo(52.0); T(L.whatIs, body, Ink.dim) } }) + lines(false), Modifier.widthIn(max = 130.u).fillMaxSize(), pad = PaddingValues(horizontal = 2.3.u), space = 0.6.u)
  }
}

/** What the app is built on, and the terms it comes under. */
class LibsPage : Page() {
  private val st = PadState()
  @Composable override fun Show() = Plain(L.libs, st, false) {
    listOf(say("own", L.license), say("tmdb", L.tmdbNote)) + LIBS.map { (n, t) -> row(n, n, t) {} }
  }
  private companion object {
    val LIBS = listOf("CloudStream" to "GPL-3.0", "NiceHttp" to "GPL-3.0") + listOf("AndroidX, Jetpack Compose", "Media3 ExoPlayer", "Material Components", "Kotlin, kotlinx", "OkHttp", "Coil", "Conscrypt", "Jackson", "Gson").map { it to "Apache-2.0" }
  }
}
