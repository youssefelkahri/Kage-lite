package com.lagradost.cloudstream3.network

import android.webkit.CookieManager
import com.lagradost.cloudstream3.app
import kotlinx.coroutines.runBlocking
import okhttp3.Headers
import okhttp3.Headers.Companion.toHeaders
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

/** Passes a site's browser check once in a hidden WebView, then reuses its cookie for that host. */
class CloudflareKiller : Interceptor {
  val savedCookies: MutableMap<String, Map<String, String>> = ConcurrentHashMap()
  private val gates = ConcurrentHashMap<String, Any>()

  fun getCookieHeaders(url: String): Headers = buildMap {
    WebViewResolver.webViewUserAgent?.let { put("user-agent", it) }
    savedCookies[URI(url).host]?.let { put("Cookie", join(it)) }
  }.toHeaders()

  override fun intercept(chain: Interceptor.Chain): Response {
    val request = chain.request()
    val host = request.url.host
    if (savedCookies[host] == null) {
      val first = chain.proceed(request)
      if (!first.isBlocked()) return first
      first.close()
      solve(request, null)
    }
    val used = savedCookies[host] ?: return chain.proceed(request)
    val answer = withCookies(request, used)
    if (!answer.isBlocked()) return answer
    // The saved cookie has expired: solve once more, then hand back whatever the site says.
    answer.close()
    solve(request, used)
    return savedCookies[host]?.let { withCookies(request, it) } ?: chain.proceed(request)
  }

  private fun Response.isBlocked() = code in intArrayOf(403, 503) && header("Server")?.startsWith("cloudflare") == true

  /** One WebView per host at a time; the others wait for its cookie. */
  private fun solve(request: Request, stale: Map<String, String>?) = synchronized(gates.getOrPut(request.url.host) { Any() }) {
    val host = request.url.host
    if (savedCookies[host] != null && savedCookies[host] != stale) return@synchronized
    savedCookies.remove(host)
    if (stale == null && readCookie(request, null)) return@synchronized
    runCatching {
      runBlocking {
        WebViewResolver(interceptUrl = Regex(".^"), additionalUrls = listOf(Regex(".")), userAgent = null, useOkhttp = false)
          .resolveUsingWebView(request.url.toString()) { readCookie(request, stale) }
      }
    }
  }

  private fun readCookie(request: Request, stale: Map<String, String>?): Boolean {
    val raw = runCatching { CookieManager.getInstance().getCookie(request.url.toString()) }.getOrNull() ?: return false
    val map = raw.split(";").mapNotNull { p -> p.split("=", limit = 2).takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim() } }.toMap()
    val pass = map["cf_clearance"] ?: return false
    if (pass == stale?.get("cf_clearance")) return false
    savedCookies[request.url.host] = map
    return true
  }

  private fun withCookies(request: Request, cookies: Map<String, String>): Response {
    val own = request.header("Cookie")
    val b = request.newBuilder().header("Cookie", listOfNotNull(join(cookies), own).joinToString("; "))
    runCatching { runBlocking { WebViewResolver.getWebViewUserAgent() } }.getOrNull()?.let { b.header("user-agent", it) }
    return app.baseClient.newCall(b.build()).execute()
  }

  private fun join(c: Map<String, String>) = c.entries.joinToString("; ") { "${it.key}=${it.value}" }
}
