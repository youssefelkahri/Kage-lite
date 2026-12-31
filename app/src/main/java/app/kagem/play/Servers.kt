package app.kagem.play

import app.kagem.engine.Match
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.nicehttp.ignoreAllSSLErrors
import okhttp3.Cookie
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.util.concurrent.ConcurrentHashMap

/** What a video server hands out with its list it wants back with each piece. What the extension itself wrote comes first. */
private class Crumbs : Interceptor {
  private val kept = ConcurrentHashMap<String, Cookie>()
  override fun intercept(chain: Interceptor.Chain): Response {
    val r = chain.request(); val now = System.currentTimeMillis(); val mine = r.header("Cookie").orEmpty().trim().trimEnd(';')
    val names = mine.split(';').map { it.substringBefore('=').trim() }.toSet()
    val more = kept.values.filter { it.expiresAt > now && it.name !in names && it.matches(r.url) }.joinToString("; ") { "${it.name}=${it.value}" }
    val answer = chain.proceed(if (more.isEmpty()) r else r.newBuilder().header("Cookie", listOf(mine, more).filter { it.isNotEmpty() }.joinToString("; ")).build())
    Cookie.parseAll(r.url, answer.headers).forEach { c -> if (kept.size > 400) kept.clear(); kept["${c.domain}|${c.path}|${c.name}"] = c }
    return answer
  }
}

/** For video hosts only: many of them have a certificate Android does not know. */
fun OkHttpClient.Builder.forVideo() = cache(null).addNetworkInterceptor(Crumbs()).ignoreAllSSLErrors()
internal val videoClient: OkHttpClient by lazy { app.baseClient.newBuilder().forVideo().build() }

private val HEIGHT = Regex("\\d{3,4}\\s*p?\\b|\\b(?:hd|fhd|uhd|sd|4k|auto)\\b|[^\\p{L}\\p{N}]+", RegexOption.IGNORE_CASE)
/** A server's name without the height of its picture: the same server from one episode to the next. */
internal val ExtractorLink.server get() = "$source ${name.replace(HEIGHT, " ")}".trim().lowercase()

/** What stands in an episode's place and is not it. */
object Decoys {
  private val OWN = listOf("alyoon")
  private val WORDS = Regex("(^| )(ال)?(اعلان|اعلانات|تريلر|برومو|trailer|teaser|promo|advert|advertisement)( |$)")
  /** A link that is an advert by its address, or by the name its own site gives it. */
  fun link(url: String, name: String): Boolean { val u = url.lowercase(); val n = Match.flat(name); return OWN.any { it in u || it in n } || WORDS.containsMatchIn(n) }
  /** A video of [ms] is too short to be an episode of [minutes]: a third of it or less, or a minute and a half where nothing is known. A film cut in two halves passes. */
  fun short(ms: Long, minutes: Int?, special: Boolean): Boolean {
    if (ms <= 0) return false
    val own = (minutes ?: 0) * 60_000L
    return when { special -> ms < 60_000; own >= 600_000 -> ms * 100 < own * 35; own > 0 -> ms < minOf(90_000, own * 3 / 10); else -> ms < 90_000 }
  }
}
