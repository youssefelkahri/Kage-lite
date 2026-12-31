package app.kagem.ui

import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import app.kagem.core.Prefs
import app.kagem.BuildConfig
import app.kagem.engine.Update
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.kagem.core.Item
import app.kagem.core.Watch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/** A page keeps its own state, so coming back always lands where the user was. */
abstract class Page {
  val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  open val tab get() = false
  /** While another page is in front this one stays ready behind it, so going back draws nothing anew. A page with a video does not. */
  open val keep get() = true
  @Composable abstract fun Show()
  /** A video is running on this page. */
  open val playing get() = false
  open fun pause() {}
  open fun close() { scope.cancel() }
}

/** False on a page that waits behind another one: it keeps its picture, and its remote, Back key, timers and database reads rest. */
val LocalFront = compositionLocalOf { true }

object Nav {
  private val stack = mutableStateListOf<Page>()
  val deep get() = stack.size > 1
  private fun home() = stack.firstOrNull() ?: (if (Prefs.setup) HomePage() else WelcomePage()).also { stack += it }
  /** The first steps end here. */
  fun begin() { Prefs.setup = true; Prefs.tell = true; reset() }
  /** The word about the channel stands over the home page, and the page under it hears neither the remote nor Back. */
  val telling get() = Prefs.tell && BuildConfig.CHANNEL.isNotEmpty() && atHome
  private val atHome get() = stack.size == 1 && stack[0] is HomePage
  /** A new version is told over the home page, or wherever the user asked for it. */
  private val updating get() = Update.shown && (Update.asked || atHome) && !telling
  /** Something stands over the page: only that hears the remote and Back. */
  val covered get() = telling || updating

  fun open(p: Page) { stack.lastOrNull()?.pause(); come = if (stack.isEmpty()) 1f else 0f; stack += p }
  fun title(i: Item, resume: Watch? = null, go: Boolean = false) = open(TitlePage(i, resume, go))
  val playing get() = stack.lastOrNull()?.playing == true
  /** A repository link opened from a browser: its page opens with the link filled in, and the user decides. */
  fun link(u: String) { home(); open(ExtPage(u)) }
  fun back() { come = 1f; if (deep) stack.removeAt(stack.lastIndex).close() }
  /** Main sections sit directly above the home page. */
  /** The title pages below stay as they are; [q] starts the search at once. */
  fun find(q: String) = open(SearchPage(null, q))
  fun section(p: Page?) { while (deep) back(); if (p != null) open(p) }
  fun pause() { stack.lastOrNull()?.pause() }
  fun reset() { stack.forEach { it.close() }; stack.clear() }

  /** 0 → 1 while a new page comes in over the one before it. Read only where the layers are drawn. */
  private var come by mutableFloatStateOf(1f)

  @Composable fun Show() {
    if (stack.isEmpty()) androidx.compose.runtime.SideEffect { home() }
    val top = stack.lastOrNull() ?: return
    LaunchedEffect(top) { if (come < 1f) animate(come, 1f, animationSpec = tween(140)) { v, _ -> come = v } }
    val under = stack.getOrNull(stack.size - 2)?.takeIf { it.keep }
    // One call place for both, so a page that steps back or forward stays the same composition.
    for (p in listOfNotNull(under, top)) key(p) { Frame(p, p === top) }
    if (telling) Join { Prefs.tell = false } else if (updating) Newer()
  }

  /** One page on its own layer. The one behind is drawn only until the one in front covers it, and nothing reaches it. */
  @Composable private fun Frame(p: Page, front: Boolean) = CompositionLocalProvider(LocalFront provides front) {
    val now by rememberUpdatedState(front)
    Column(Modifier.fillMaxSize().graphicsLayer { alpha = if (now) come else if (come < 1f) 1f else 0f }.background(Ink.bg)
      .then(if (front) Modifier else Modifier.clearAndSetSemantics {}).pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }) {
      Box(Modifier.weight(1f)) { p.Show() }
      if (p.tab && !LocalUi.current.tv) Tabs(p)
    }
  }

  @Composable private fun Tabs(top: Page) = Row(Modifier.fillMaxWidth().background(Ink.bg).navigationBarsPadding().padding(vertical = 2.2.u), Arrangement.SpaceEvenly) {
    listOf(Triple(L.home, Ic.home, top is HomePage) to { section(null) }, Triple(L.live, Ic.tv, top is LivePage) to { if (top !is LivePage) section(LivePage()) }, Triple(L.library, Ic.shelf, top is LibraryPage) to { if (top !is LibraryPage) section(LibraryPage()) },
      Triple(L.settings, Ic.gear, top is SettingsPage) to { if (top !is SettingsPage) section(SettingsPage()) }).forEach { (t, go) ->
      val c = if (t.third) Ink.text else Ink.dim
      Column(Modifier.weight(1f).clickable(onClick = go).padding(vertical = 0.8.u), Arrangement.spacedBy(0.8.u), Alignment.CenterHorizontally) { Icon(t.second, null, Modifier.clip(androidx.compose.foundation.shape.CircleShape).background(if (t.third) Color(0x338F7BFF) else Color.Transparent).padding(horizontal = 4.6.u, vertical = 0.8.u).size(5.8.u), if (t.third) Ink.accentText else c); T(t.first, fine, c, t.third) }
    }
  }
}
