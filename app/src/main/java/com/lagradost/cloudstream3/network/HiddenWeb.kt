package com.lagradost.cloudstream3.network

import android.annotation.SuppressLint
import android.content.Context
import android.net.http.SslError
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import app.kagem.core.Device
import app.kagem.core.Errors
import com.lagradost.cloudstream3.CloudStreamApp
import com.lagradost.cloudstream3.app
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response

/**
 * Some sites give their links only to a browser, so extensions open their pages in one that nobody sees. The library's own way of doing it
 * leaves that browser open for good when the search is called off (a server was chosen, the page was left), and opens one more to ask for
 * its name: each goes on working and holds much memory. Here it always ends with the one who asked for it, only a few are open at once, and
 * when Android takes the browser's own process away the app goes on. The library's class is led here by the build (ClassFixes).
 */
object HiddenWeb {
    private val gate by lazy { Semaphore(if (Device.tv) 1 else 3) }
    private val skipped =
        listOf(
            ".jpg",
            ".png",
            ".webp",
            ".mpg",
            ".mpeg",
            ".jpeg",
            ".webm",
            ".mp4",
            ".mp3",
            ".gifv",
            ".flv",
            ".asf",
            ".mov",
            ".mng",
            ".mkv",
            ".ogg",
            ".avi",
            ".wav",
            ".woff2",
            ".woff",
            ".ttf",
            ".css",
            ".vtt",
            ".srt",
            ".ts",
            ".gif",
            "wss://",
        )

    /** The browser's name for itself, without opening one. */
    @JvmStatic
    fun agent(): String? =
        WebViewResolver.webViewUserAgent
            ?: runCatching { WebSettings.getDefaultUserAgent(CloudStreamApp.context!!) }.getOrNull()?.also { WebViewResolver.webViewUserAgent = it }

    /** A request that was called off does not leave its page behind. */
    @JvmStatic
    fun intercept(r: WebViewResolver, chain: Interceptor.Chain): Response {
        val q = chain.request()
        val fixed = runBlocking {
            val job = async(Dispatchers.Default) { r.resolveUsingWebView(q).first }
            val watch =
                launch(Dispatchers.Default) {
                    while (true) {
                        delay(250)
                        if (chain.call().isCanceled()) job.cancel()
                    }
                }
            try {
                job.await()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw IOException("Canceled")
            } finally {
                watch.cancel()
            }
        }
        return chain.proceed(fixed ?: q)
    }

    @JvmStatic
    suspend fun resolve(r: WebViewResolver, request: Request, back: (Request) -> Boolean): Pair<Request?, List<Request>> = gate.withPermit {
        val more = java.util.Collections.synchronizedList(ArrayList<Request>())
        val over = CompletableDeferred<Request?>()
        var web: WebView? = null
        try {
            withContext(Dispatchers.Main) {
                runCatching {
                        val w =
                            page(
                                com.lagradost.api.getContext() as? Context ?: CloudStreamApp.context!!,
                                Want(r.interceptUrl, r.additionalUrls, r.userAgent, r.useOkhttp, r.script),
                                request,
                                { x, main ->
                                    if (main) {
                                        if (x != null) runCatching { back(x) }.onFailure { Errors.note("WebView", it) }
                                        over.complete(x)
                                        true
                                    } else {
                                        if (x != null) {
                                            more += x
                                            if (runCatching { back(x) }.getOrDefault(false)) over.complete(null)
                                        }
                                        over.isCompleted
                                    }
                                },
                                { x -> runCatching { r.scriptCallback?.invoke(x) }.onFailure { Errors.note("WebView", it) } },
                                {
                                    over.complete(null)
                                },
                            )
                        web = w
                    }
                    .onFailure {
                        Errors.note("WebView", it)
                        over.complete(null)
                    }
            }
            val found = withTimeoutOrNull(r.timeout) { over.await() }
            found to synchronized(more) { more.toList() }
        } finally {
            over.complete(null)
            withContext(NonCancellable + Dispatchers.Main) {
                web?.let { w ->
                    shut(w)
                }
            }
        }
    }

    /** What a page is opened for. */
    class Want(val main: Regex, val more: List<Regex>, val agent: String?, val own: Boolean, val script: String?)

    fun shut(w: WebView) {
        runCatching {
            w.stopLoading()
            w.webViewClient = WebViewClient()
            w.destroy()
        }
    }

    /** [hit]: an address that was looked for (the main one, or one beside it); its answer says that no more is needed. */
    @SuppressLint("SetJavaScriptEnabled")
    internal fun page(
        c: Context,
        r: Want,
        first: Request,
        hit: (Request?, Boolean) -> Boolean,
        said: (String) -> Unit,
        lost: () -> Unit,
    ): WebView {
        val v = WebView(c)
        val done = java.util.concurrent.atomic.AtomicBoolean()
        v.settings.javaScriptEnabled = true
        v.settings.domStorageEnabled = true
        v.settings.loadsImagesAutomatically = false
        WebViewResolver.webViewUserAgent = v.settings.userAgentString
        r.agent?.let { v.settings.userAgentString = it }
        v.webViewClient =
            object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, q: WebResourceRequest): WebResourceResponse? {
                    val u = q.url.toString()
                    if (done.get()) return WebResourceResponse("text/plain", null, null)
                    r.script?.let { s -> view.post { if (!done.get()) runCatching { view.evaluateJavascript(s) { x -> said(x) } } } }
                    if (r.main.containsMatchIn(u)) {
                        done.set(true)
                        hit(q.toRequest(), true)
                        return null
                    }
                    if (r.more.any { it.containsMatchIn(u) }) q.toRequest()?.let { x -> if (hit(x, false)) done.set(true) }
                    val path = runCatching {
                        java.net.URLDecoder.decode(q.url.encodedPath.orEmpty(), "UTF-8")
                    }.getOrDefault(q.url.path.orEmpty())
                    return try {
                        when {
                            skipped.any { it in path } || u.endsWith("/favicon.ico") -> WebResourceResponse("image/png", null, null)
                            "recaptcha" in u || "/cdn-cgi/" in u -> null
                            r.own && q.method == "GET" ->
                                runBlocking { app.get(u, headers = q.requestHeaders).okhttpResponse.toWebResourceResponse() }
                            r.own && q.method == "POST" ->
                                runBlocking { app.post(u, headers = q.requestHeaders).okhttpResponse.toWebResourceResponse() }
                            else -> null
                        }
                    } catch (_: Exception) {
                        null
                    }
                }

                @SuppressLint("WebViewClientOnReceivedSslError")
                override fun onReceivedSslError(view: WebView?, h: SslErrorHandler?, e: SslError?) {
                    h?.proceed()
                }

                override fun onRenderProcessGone(view: WebView, d: RenderProcessGoneDetail): Boolean {
                    done.set(true)
                    lost()
                    return true
                }
            }
        v.loadUrl(first.url.toString(), first.headers.toMap())
        return v
    }
}
