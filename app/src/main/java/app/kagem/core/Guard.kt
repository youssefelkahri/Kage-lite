package app.kagem.core

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Message
import android.view.KeyEvent
import android.webkit.ClientCertRequest
import android.webkit.HttpAuthHandler
import android.webkit.RenderProcessGoneDetail
import android.webkit.SafeBrowsingResponse
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import java.lang.ref.WeakReference

/** Extensions run inside the app. A fault in their code is written in the error log and the app goes on; a fault of its own closes it as always. */
object Guard {
  private val SYSTEM = listOf("java.", "javax.", "android.", "androidx.", "kotlin", "com.android.", "dalvik.", "jdk.", "sun.", "libcore.", "app.kagem.")
  /** Code that came from an extension: a class the app itself does not have. */
  private fun outside(n: String) = SYSTEM.none { n.startsWith(it) } && runCatching { Class.forName(n, false, Guard::class.java.classLoader) }.exceptionOrNull() is ClassNotFoundException
  fun foreign(e: Throwable) = generateSequence(e) { it.cause }.take(6).any { x -> x.stackTrace.take(40).any { outside(it.className) } }

  private var last = 0L
  private var row = 0
  /** Too many in a moment means the app cannot go on. */
  private fun survives(e: Throwable): Boolean {
    if (e is VirtualMachineError && e !is StackOverflowError || !foreign(e)) return false
    val now = SystemClock.elapsedRealtime()
    row = if (now - last < 1000) row + 1 else 0; last = now
    return row < 25
  }

  fun start() {
    val old = Thread.getDefaultUncaughtExceptionHandler(); val main = Looper.getMainLooper()
    Thread.setDefaultUncaughtExceptionHandler { t, e ->
      when {
        t !== main.thread && runCatching { survives(e) }.getOrDefault(false) -> Errors.note("extension", e)
        // Android 7 and 8 close an app whose cleaning was held up for ten seconds, as happens when a box sleeps: nothing is wrong with it.
        e is java.util.concurrent.TimeoutException && t.name == "FinalizerWatchdogDaemon" -> {}
        else -> { runCatching { Errors.crash(e) }; old?.uncaughtException(t, e) }
      }
    }
    if (Build.FINGERPRINT == "robolectric") return // The tests turn the main thread by hand.
    Handler(main).post { while (true) try { Looper.loop(); break } catch (e: Throwable) { if (!survives(e)) throw e; Errors.note("extension", e) } }
  }
}

/** Windows that extensions open by themselves (a donation, an advert) are not shown. A web page or a field to type in stays, because a source may be waiting for it. */
object Popups {
  @Volatile private var until = 0L
  /** The user opened an extension's own settings: its windows are theirs for a while. */
  fun allow() { until = SystemClock.elapsedRealtime() + 10 * 60_000 }
  private val on get() = SystemClock.elapsedRealtime() > until

  private var known: Set<Int> = emptySet(); private var ends = 0L; private var looking = false
  private val hidden = ArrayList<WeakReference<View>>()
  private fun id(v: View) = System.identityHashCode(v)

  /** A window is being made on the app's screen: when an extension's code makes it, what appears next is looked at before it is drawn. */
  fun asked() {
    if (Looper.myLooper() != Looper.getMainLooper() || !on || !Guard.foreign(Throwable())) return
    if (!looking) known = roots().map(::id).toSet()
    ends = SystemClock.elapsedRealtime() + 8000
    if (looking) return
    looking = true; Handler(Looper.getMainLooper()).postAtFrontOfQueue { look() }
  }
  private fun look() {
    for (v in roots()) if (id(v) !in known && hidden.none { it.get() === v }) { if (!on || v.layoutParams !is WindowManager.LayoutParams || needed(v)) known = known + id(v) else { hide(v); hidden += WeakReference(v) } }
    if (SystemClock.elapsedRealtime() < ends) Choreographer.getInstance().postFrameCallback { look() } else { looking = false; hidden.removeAll { it.get() == null } }
  }
  private fun needed(v: View): Boolean = v is WebView || v is android.widget.EditText || v is ViewGroup && (0 until v.childCount).any { needed(v.getChildAt(it)) }
  /** The window lives on unseen and untouchable, so its extension is not disturbed. */
  private fun hide(v: View) { runCatching {
    val p = v.layoutParams as WindowManager.LayoutParams
    p.flags = (p.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) and WindowManager.LayoutParams.FLAG_DIM_BEHIND.inv()
    p.dimAmount = 0f; p.alpha = 0f; p.windowAnimations = 0; v.visibility = View.GONE
    (v.context.getSystemService(android.content.Context.WINDOW_SERVICE) as WindowManager).updateViewLayout(v, p)
  } }
  @Suppress("UNCHECKED_CAST") private fun roots(): List<View> = runCatching {
    if (Build.VERSION.SDK_INT >= 29) android.view.inspector.WindowInspector.getGlobalWindowViews()
    else { val c = Class.forName("android.view.WindowManagerGlobal"); c.getDeclaredField("mViews").apply { isAccessible = true }.get(c.getMethod("getInstance").invoke(null)).let { (it as? List<View>)?.toList().orEmpty() } }
  }.getOrDefault(emptyList())

  /** A page that a hidden page or an extension opens in the browser without being asked. */
  fun stops(i: Intent) = i.action == Intent.ACTION_VIEW && (i.hasCategory(Intent.CATEGORY_BROWSABLE) || on && i.data?.scheme?.startsWith("http") == true && Guard.foreign(Throwable()))
}

/** Pages that extensions put unseen in the app's own window. The device is told to take them before the app, and none stays for good. */
object Strays {
  private class Page(val web: WebView, val since: Long)
  private val main = Handler(Looper.getMainLooper()); private val all = ArrayList<Page>()
  private fun now() = SystemClock.elapsedRealtime()

  fun watch(a: Activity) {
    a.findViewById<ViewGroup>(android.R.id.content)?.setOnHierarchyChangeListener(object : ViewGroup.OnHierarchyChangeListener {
      override fun onChildViewAdded(p: View?, v: View?) {
        if (v !is WebView || all.any { it.web === v }) return
        all += Page(v, now()); guard(v)
        main.post { guard(v) }; main.removeCallbacks(round); main.postDelayed(round, 2000) // The extension may still be making it ready.
      }
      override fun onChildViewRemoved(p: View?, v: View?) { all.removeAll { it.web === v } }
    })
  }
  private val round = object : Runnable { override fun run() {
    all.filter { now() - it.since > 90_000 && !seen(it.web) }.forEach { shut(it.web) }
    all.forEach { guard(it.web) }
    if (all.isNotEmpty()) main.postDelayed(this, 2000)
  } }
  /** A page the user is shown, to answer a site's question, is left alone. */
  private fun seen(w: WebView) = w.width > 60 && w.height > 60 && w.alpha > .05f && w.isShown && w.getGlobalVisibleRect(android.graphics.Rect())
  fun drop() = all.filter { !seen(it.web) }.forEach { shut(it.web) }
  private fun shut(w: WebView) { all.removeAll { it.web === w }; runCatching { w.stopLoading(); (w.parent as? ViewGroup)?.removeView(w); w.destroy() } }
  private fun guard(w: WebView) { if (Build.VERSION.SDK_INT >= 26) runCatching { val c = w.webViewClient; if (c !is Kept) w.webViewClient = Kept(c); w.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_WAIVED, true) } }

  /** The extension's own answers, and one it did not give: what happens when the device takes the page away. */
  @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
  private class Kept(private val c: WebViewClient) : WebViewClient() {
  override fun onRenderProcessGone(w: WebView, d: RenderProcessGoneDetail): Boolean {
    if (Build.VERSION.SDK_INT >= 26) runCatching { c.onRenderProcessGone(w, d) }
    main.post { shut(w) }
    return true
  }
  override fun shouldOverrideUrlLoading(w: WebView, u: String?) = c.shouldOverrideUrlLoading(w, u)
  @SuppressLint("NewApi") override fun shouldOverrideUrlLoading(w: WebView, r: WebResourceRequest) = c.shouldOverrideUrlLoading(w, r)
  override fun onPageStarted(w: WebView, u: String?, i: Bitmap?) = c.onPageStarted(w, u, i)
  override fun onPageFinished(w: WebView, u: String?) = c.onPageFinished(w, u)
  override fun onLoadResource(w: WebView, u: String?) = c.onLoadResource(w, u)
  @SuppressLint("NewApi") override fun onPageCommitVisible(w: WebView, u: String?) = c.onPageCommitVisible(w, u)
  override fun shouldInterceptRequest(w: WebView, u: String?): WebResourceResponse? = c.shouldInterceptRequest(w, u)
  override fun shouldInterceptRequest(w: WebView, r: WebResourceRequest): WebResourceResponse? = c.shouldInterceptRequest(w, r)
  override fun onReceivedError(w: WebView, n: Int, s: String?, u: String?) = c.onReceivedError(w, n, s, u)
  @SuppressLint("NewApi")
  override fun onReceivedError(w: WebView, r: WebResourceRequest, e: WebResourceError) = c.onReceivedError(w, r, e)
  @SuppressLint("NewApi")
  override fun onReceivedHttpError(w: WebView, r: WebResourceRequest, e: WebResourceResponse) = c.onReceivedHttpError(w, r, e)
  override fun onFormResubmission(w: WebView, a: Message, b: Message) = c.onFormResubmission(w, a, b)
  override fun doUpdateVisitedHistory(w: WebView, u: String?, r: Boolean) = c.doUpdateVisitedHistory(w, u, r)
  @SuppressLint("WebViewClientOnReceivedSslError")
  override fun onReceivedSslError(w: WebView, h: SslErrorHandler, e: SslError) = c.onReceivedSslError(w, h, e)
  override fun onReceivedClientCertRequest(w: WebView, r: ClientCertRequest) = c.onReceivedClientCertRequest(w, r)
  override fun onReceivedHttpAuthRequest(w: WebView, h: HttpAuthHandler, a: String?, b: String?) =
    c.onReceivedHttpAuthRequest(w, h, a, b)
  override fun shouldOverrideKeyEvent(w: WebView, e: KeyEvent) = c.shouldOverrideKeyEvent(w, e)
  override fun onUnhandledKeyEvent(w: WebView, e: KeyEvent) = c.onUnhandledKeyEvent(w, e)
  override fun onScaleChanged(w: WebView, a: Float, b: Float) = c.onScaleChanged(w, a, b)
  override fun onReceivedLoginRequest(w: WebView, a: String?, b: String?, x: String?) = c.onReceivedLoginRequest(w, a, b, x)
  @SuppressLint("NewApi")
  override fun onSafeBrowsingHit(w: WebView, r: WebResourceRequest, t: Int, b: SafeBrowsingResponse) = c.onSafeBrowsingHit(w, r, t, b)
  }
}
