package app.kagem.ui

import app.kagem.R
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.Image
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import app.kagem.core.Device
import app.kagem.core.Prefs
import app.kagem.engine.Starter
import com.lagradost.cloudstream3.CommonActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The first start: the language, how the app works, then its extensions. Nothing here holds the user up. */
class WelcomePage : Page() {
  private var step by mutableStateOf(0)
  private var busy by mutableStateOf(false)
  /** TV: the row of buttons the remote is on, and the place in each. */
  private var row by mutableStateOf(0)
  private val cols = mutableStateMapOf<String, Int>()
  private val langs = listOf("ar" to "العربية", "en" to "English", "fr" to "Français")

  /** The last step, when this build suggests extensions. */
  private val end = if (Starter.total > 0) 2 else 1
  private fun go(n: Int) { if (n > end) return finish(); step = n; row = 0; cols.remove("1/0"); if (n == 2) Starter.begin() }
  private fun finish() { CommonActivity.activity?.runOnUiThread { Nav.begin() } }
  private fun load(u: Uri?) {
    if (busy) return; busy = true
    scope.launch {
      try { val s = withContext(Device.work) { restore(u) }; CommonActivity.showToast(s, 1); finish() }
      catch (e: CancellationException) { throw e } catch (e: Exception) { CommonActivity.showToast(if (e.message == "format") L.badFile else e.message ?: e.toString(), 1) }
      busy = false
    }
  }

  @Composable override fun Show() {
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(::load) }
    val old = L.haveSaved to { if (!busy) try { file.launch(arrayOf("*/*")) } catch (_: Exception) { load(null) } }
    OnBack(step > 0 && !busy) { go(step - 1) }
    if (LocalUi.current.tv) Tv(old) else Phone(old)
  }

  private val title get() = when { busy -> L.restoring; step == 0 -> L.pickLang; step == 1 -> L.howTo; Starter.running -> L.putting; else -> L.allReady }
  private val state get() = if (Starter.offline) L.waitNet else L.count(Starter.done, Starter.total) + if (Starter.missed > 0) " · ${Starter.missed} ${L.notInst}" else ""

  /** The name as drawn in the logo, Arabic letters for an Arabic screen. */
  @Composable private fun Logo(w: Double) = Image(painterResource(if (L.code == "ar") R.drawable.word_ar else R.drawable.word_en), "Kage Lite", Modifier.width(w.u), contentScale = ContentScale.FillWidth)
  @Composable private fun Dots(w: Double, h: Double) = Row(horizontalArrangement = Arrangement.spacedBy(1.4.u)) { repeat(end + 1) { Box(Modifier.size(w.u, h.u).clip(CircleShape).background(if (it <= step) Ink.accent else Ink.high)) } }
  @Composable private fun Bar(modifier: Modifier, h: Double) = Box(modifier.height(h.u).clip(CircleShape).background(Ink.high)) { Box(Modifier.fillMaxWidth(Starter.done / Starter.total.toFloat()).fillMaxHeight().background(Ink.accent)) }

  // ---- TV: everything in the middle; left and right between the buttons of a row, up and down between rows ----
  @Composable private fun Tv(old: Pair<String, () -> Unit>) {
    val rtl = isRtl()
    val rows: List<List<Pair<String, () -> Unit>>> = when (step) {
      0 -> listOf(langs.map { (k, n) -> n to { Prefs.lang = k; go(1) } }, listOf(old))
      1 -> listOf(listOf((if (end == 1) L.begin else L.goNext) to { go(2) }, L.goBack to { go(0) }))
      else -> listOf(listOf(L.begin to ::finish))
    }
    val r = row.coerceIn(0, rows.size - 1)
    fun col(i: Int) = (cols["$step/$i"] ?: if (step == 0 && i == 0) langs.indexOfFirst { it.first == L.code }.coerceAtLeast(0) else 0).coerceIn(0, rows[i].size - 1)
    OnRemote { g, _ ->
      if (!busy) when (g) {
        Go.Up, Go.Down -> row = (r + if (g == Go.Up) -1 else 1).coerceIn(0, rows.size - 1)
        Go.Left, Go.Right -> cols["$step/$r"] = (col(r) + g.step(rtl)).coerceIn(0, rows[r].size - 1)
        Go.Ok -> rows[r][col(r)].second()
        else -> {}
      }
      true
    }
    Column(Modifier.fillMaxSize().padding(edge), Arrangement.spacedBy(2.2.u, Alignment.CenterVertically), Alignment.CenterHorizontally) {
      Logo(if (L.code == "ar") 32.0 else 42.0); Dots(5.0, 0.9)
      T(title, big, bold = true, modifier = Modifier.padding(top = 4.6.u))
      if (busy) { Busy(); return@Column }
      when (step) {
        0 -> T(L.pickLangNote, body, Ink.dim)
        1 -> Column(Modifier.padding(vertical = 0.8.u), Arrangement.spacedBy(2.2.u)) { L.hows.forEachIndexed { i, s -> Row(horizontalArrangement = Arrangement.spacedBy(3.2.u), verticalAlignment = Alignment.CenterVertically) { T("${i + 1}", head, Ink.accentText, true); T(s, sect, lines = 2) } } }
        else -> { T(state + (Starter.now?.let { " · ${it.name}" } ?: ""), body, Ink.dim); Bar(Modifier.width(80.u), 1.2) }
      }
      rows.forEachIndexed { i, x -> Row(Modifier.padding(top = if (i == 0) 3.2.u else 0.u), Arrangement.spacedBy(3.2.u)) { x.forEachIndexed { n, b -> Act(b.first, null, i == r && n == col(i)) } } }
      if (step == 2) T(if (Starter.running) L.behind else " ", fine, Ink.dim)
    }
  }

  // ---- Phone and tablet ----
  @Composable private fun Phone(old: Pair<String, () -> Unit>) = Box(Modifier.fillMaxSize().systemBarsPadding(), Alignment.TopCenter) {
    Column(Modifier.widthIn(max = 110.u).fillMaxSize().padding(horizontal = 7.u, vertical = 7.u)) {
      Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.6.u), Alignment.CenterHorizontally) { Logo(if (L.code == "ar") 36.0 else 48.0); Dots(6.0, 1.1) }
      Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = if (LocalUi.current.wide) 4.6.u else 9.u, bottom = 4.6.u)) {
        T(title, big, bold = true, lines = 2, modifier = Modifier.align(Alignment.CenterHorizontally))
        if (busy) { Busy(Modifier.align(Alignment.CenterHorizontally).padding(top = 10.u)); return@Column }
        when (step) {
          0 -> { T(L.pickLangNote, body, Ink.dim, lines = 2, modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 1.4.u, bottom = 4.6.u))
            // A phone on its side has no room for a list.
            if (LocalUi.current.wide) Row(horizontalArrangement = Arrangement.spacedBy(3.2.u)) { langs.forEach { (k, n) -> Btn(n, k == L.code) { Prefs.lang = k } } } else langs.forEach { (k, n) -> val on = k == L.code
            Row(Modifier.fillMaxWidth().clickable { Prefs.lang = k }.padding(vertical = 4.6.u), Arrangement.SpaceBetween, Alignment.CenterVertically) { T(n, head, if (on) Color.White else Ink.soft, on); if (on) Icon(Ic.check, null, Modifier.size(5.6.u), Ink.accentText) }
            Box(Modifier.fillMaxWidth().height(0.3.u).background(Ink.high)) } }
          1 -> L.hows.forEachIndexed { i, s -> Row(Modifier.padding(top = 7.u), Arrangement.spacedBy(4.6.u)) { T("${i + 1}", big, Ink.accentText, true); T(s, sect, lines = 4, modifier = Modifier.padding(top = 0.8.u)) } }
          else -> {
            T(state, body, Ink.dim, lines = 3, modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 1.4.u, bottom = 4.6.u)); Bar(Modifier.fillMaxWidth(), 1.5)
            Column(Modifier.padding(top = 4.6.u), Arrangement.spacedBy(3.2.u)) {
              val now = Starter.now
              (listOfNotNull(now) + Starter.recent.filter { it.id != now?.id }).take(5).forEach { x -> Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(3.2.u), Alignment.CenterVertically) {
                Badge(x.icon, x.name, 9.6.u); T(x.name, sect, modifier = Modifier.weight(1f)); if (x === now) Busy(Modifier.size(4.6.u)) else Icon(Ic.check, null, Modifier.size(5.u), Ink.dim) } }
            }
          }
        }
      }
      if (busy) return@Column
      Btn(if (step == end) L.begin else L.goNext, false, true, modifier = Modifier.fillMaxWidth()) { if (step == end) finish() else { if (step == 0) Prefs.lang = L.code; go(step + 1) } }
      val under = when (step) { 0 -> old; 1 -> L.goBack to { go(0) }; else -> null }
      Box(Modifier.fillMaxWidth().then(if (under == null) Modifier else Modifier.clickable { under.second() }).padding(vertical = 3.2.u), Alignment.Center) { T(under?.first ?: if (Starter.running) L.behind else " ", body, Ink.soft) }
    }
  }
}
