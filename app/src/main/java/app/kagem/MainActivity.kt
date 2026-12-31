package app.kagem

import app.kagem.core.Prefs
import android.util.Rational
import android.content.res.Configuration
import android.content.pm.PackageManager
import android.app.PictureInPictureParams
import android.os.Build
import app.kagem.core.Popups
import app.kagem.core.Strays
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.kagem.core.Device
import app.kagem.ui.L
import app.kagem.ui.LocalUi
import app.kagem.ui.Nav
import app.kagem.ui.Remote
import app.kagem.ui.Ui
import com.lagradost.cloudstream3.CommonActivity

class MainActivity : AppCompatActivity() {
  /** The opening film is on; the pages get ready under it. */
  private var opening by mutableStateOf(false)
  /** Hidden pages that sources open must never throw the user into a browser. */
  override fun startActivity(i: Intent, o: Bundle?) { if (!Popups.stops(i)) super.startActivity(i, o) }
  override fun startActivity(i: Intent) { if (!Popups.stops(i)) super.startActivity(i) }
  override fun onCreate(b: Bundle?) {
    super.onCreate(b)
    enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0)) // The app is always dark, so the system's icons are always light.
    CommonActivity.activity = this; Strays.watch(this)
    if (b == null) take(intent)
    // Only when the user opens the app himself: not after a link, nor when Android brings it back.
    opening = b == null && intent?.action == Intent.ACTION_MAIN && Prefs.intro
    if (Build.VERSION.SDK_INT >= 31) splashScreen.setSplashScreenTheme(if (Prefs.intro) R.style.Film else R.style.Kage)
    setContent {
      val tv = Device.tv
      BoxWithConstraints(Modifier.fillMaxSize()) {
        val short = min(maxWidth, maxHeight); val tablet = short >= 600.dp
        val ui = Ui(tv, if (tv) maxHeight / 100 else short / 100 * (if (tablet) 0.6f else 1f), maxWidth > maxHeight, LocalDensity.current.fontScale)
        CompositionLocalProvider(LocalUi provides ui, LocalLayoutDirection provides if (L.code == "ar") LayoutDirection.Rtl else LayoutDirection.Ltr) {
          BackHandler(Nav.deep) { Nav.back() }
          Nav.Show()
          app.kagem.ui.Intro(opening, Prefs.introSound) { opening = false }
        }
      }
    }
  }
  override fun getSystemService(name: String): Any? { if (name == WINDOW_SERVICE) Popups.asked(); return super.getSystemService(name) }
  override fun onNewIntent(i: Intent) { super.onNewIntent(i); take(i) }
  private fun take(i: Intent?) { val u = i?.data ?: return; if (i.action == Intent.ACTION_VIEW && (u.scheme == "cloudstreamrepo" || u.host == "cs.repo")) Nav.link(u.toString()) }

  /** Leaving the app in the middle of a video keeps it in Android's small window. */
  override fun onUserLeaveHint() {
    super.onUserLeaveHint()
    if (Build.VERSION.SDK_INT < 26 || Device.tv || !Nav.playing || !packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return
    runCatching { enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build()) }
  }
  override fun onPictureInPictureModeChanged(on: Boolean, c: Configuration) { super.onPictureInPictureModeChanged(on, c); Device.small = on }

  /** A TV has no system bars to show; a phone keeps them outside the full screen player. */
  override fun onWindowFocusChanged(has: Boolean) { super.onWindowFocusChanged(has); if (has && Device.tv) WindowCompat.getInsetsController(window, window.decorView).apply { systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE; hide(WindowInsetsCompat.Type.systemBars()) } }
  /** A box that calls itself a phone: a remote's arrow on the first steps tells what it is. */
  private fun reveal(e: KeyEvent) { if (!Prefs.setup && !Device.tv && Prefs.device == "auto" && e.keyCode in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_CENTER) { Prefs.device = "tv"; Device.refresh() } }
  /** The film is never cut: every button waits for its end but the volume, which stays the device's. One still held when it ends is not heard by the page either. */
  private var held = 0
  private fun film(e: KeyEvent): Boolean {
    val k = e.keyCode; val down = e.action == KeyEvent.ACTION_DOWN
    if (k == KeyEvent.KEYCODE_VOLUME_UP || k == KeyEvent.KEYCODE_VOLUME_DOWN || k == KeyEvent.KEYCODE_VOLUME_MUTE) return false
    if (opening) { held = if (down) k else 0; return true }
    if (held == 0 || k != held) return false
    if (down && e.repeatCount == 0) { held = 0; return false }
    if (!down) held = 0
    return true
  }
  override fun dispatchTouchEvent(e: android.view.MotionEvent): Boolean { app.kagem.engine.Engine.touched = e.eventTime; return super.dispatchTouchEvent(e) }
  override fun dispatchKeyEvent(e: KeyEvent): Boolean = reveal(e).let { app.kagem.engine.Engine.touched = e.eventTime; false } || film(e) || Device.tv && Remote.key(e) || super.dispatchKeyEvent(e)
  override fun onResume() { super.onResume(); CommonActivity.activity = this }
  override fun onStart() { super.onStart(); if (Prefs.setup) app.kagem.engine.Update.peek() }
  override fun onStop() { super.onStop(); Nav.pause() }
  override fun onDestroy() { if (isFinishing) Nav.reset(); super.onDestroy() }
}
