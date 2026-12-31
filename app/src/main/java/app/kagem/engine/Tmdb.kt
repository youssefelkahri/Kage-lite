package app.kagem.engine

import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import app.kagem.BuildConfig
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.async
import android.content.Context
import app.kagem.core.Device
import app.kagem.core.Ep
import app.kagem.core.Item
import app.kagem.core.Season
import app.kagem.core.Shelf
import app.kagem.core.Work
import app.kagem.ui.L
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.MainAPI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What a home page can be filled from: the catalogue or one source. */
interface Feed {
  val key: String
  val name: String
  val hasHome: Boolean
  suspend fun home(on: (List<Shelf>) -> Unit): Throwable?
  suspend fun more(s: Shelf, page: Int): Pair<List<Item>, Boolean>
}
class SourceFeed(val api: MainAPI) : Feed {
  override val key get() = api.name
  override val name get() = api.name
  override val hasHome get() = api.hasMainPage
  override suspend fun home(on: (List<Shelf>) -> Unit) = Ask.home(api, on)
  override suspend fun more(s: Shelf, page: Int) = Ask.more(api, s, page)
}
class TmdbFeed(val cat: String) : Feed {
  private val lang = L.code
  override val key get() = "${Tmdb.API}/$cat/$lang"
  override val name get() = Tmdb.API
  override val hasHome get() = true
  override suspend fun home(on: (List<Shelf>) -> Unit) = Tmdb.home(cat, on)
  override suspend fun more(s: Shelf, page: Int) = Tmdb.list(s.data, page)
}

/** A catalogue work with everything needed to find it on the sources' sites. */
data class Card(val work: Work, val names: List<String>, val ask: List<String>, val counts: Map<Int, Int>)

/** The catalogue: names, pictures, seasons and episodes from themoviedb.org. It never gives a video. */
object Tmdb {
  const val API = "TMDB"
  private const val KEY = BuildConfig.TMDB_KEY
  /** A build made without a key has no catalogue; it runs from the extensions alone. */
  val ready get() = KEY.isNotEmpty()
  private const val FRESH = 6 * 3_600_000L
  private lateinit var dir: File
  fun open(c: Context) { dir = File(c.cacheDir, "tmdb").apply { mkdirs() } }

  private fun lang() = when (L.code) { "ar" -> "ar-SA"; "fr" -> "fr-FR"; else -> "en-US" }
  private fun day(back: Int) = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(System.currentTimeMillis() - back * 86_400_000L))
  fun img(path: String?, size: String) = path?.takeIf { it.isNotBlank() && it != "null" }?.let { "https://image.tmdb.org/t/p/$size$it" }
  private fun JSONArray?.all(): List<JSONObject> = this?.let { a -> List(a.length()) { a.optJSONObject(it) }.filterNotNull() } ?: emptyList()
  private fun JSONObject.s(k: String) = if (isNull(k)) "" else optString(k).trim()

  /** Answers stay on the device for six hours; an older copy is still used when there is no connection. */
  private suspend fun get(path: String, lang: String = lang()): JSONObject = Ask.safe(25_000) {
    val f = File(dir, Integer.toHexString("$path|$lang".hashCode()) + "-" + path.filter { it.isLetterOrDigit() }.takeLast(40))
    if (!ready) throw IOException("no TMDB key")
    if (f.exists() && System.currentTimeMillis() - f.lastModified() < FRESH) runCatching { JSONObject(f.readText()) }.getOrNull()?.let { return@safe it }
    try {
      val r = app.get("https://api.themoviedb.org/3/$path${if ('?' in path) '&' else '?'}api_key=$KEY&include_adult=false&language=$lang")
      if (!r.isSuccessful) throw IOException("TMDB ${r.code}")
      JSONObject(r.text).also { runCatching { val t = File(f.path + ".tmp"); t.writeText(r.text); t.renameTo(f) } }
    } catch (e: CancellationException) { throw e } catch (e: Exception) { runCatching { JSONObject(f.readText()) }.getOrNull() ?: throw e }
  }
  /** Old answers are dropped at start so the folder never grows. */
  fun tidy() { val old = System.currentTimeMillis() - 7 * 86_400_000L; dir.listFiles()?.forEach { if (it.lastModified() < old) it.delete() } }

  // ---- Lists ----------------------------------------------------------------------------------------
  private class Row(val name: String, val path: String)
  private const val NOSHOW = "without_genres=16,10763,10764,10766,10767"
  private const val ASIA = "with_origin_country=KR|JP|CN|TW|TH&without_genres=16,10763,10764,10767"
  private const val JA = "with_genres=16&with_original_language=ja"

  /** Streaming services by TMDB number and the country whose list knows them. */
  private val SERVICES = listOf(Triple("Netflix", 8, "AE"), Triple("Amazon Prime Video", 119, "AE"), Triple("Shahid", 1715, "AE"), Triple("Disney+", 337, "US"), Triple("Apple TV+", 350, "AE"), Triple("HBO Max", 1899, "US"), Triple("OSN+", 629, "AE"), Triple("Crunchyroll", 283, "US"))
  private fun service(s: Triple<String, Int, String>, movie: Boolean, extra: String = "") =
    Row(L.newOn(s.first), "discover/${if (movie) "movie" else "tv"}?sort_by=popularity.desc&with_watch_providers=${s.second}&watch_region=${s.third}&${if (movie) "primary_release_date" else "first_air_date"}.gte=${day(540)}&${if (movie) "primary_release_date" else "first_air_date"}.lte=${day(0)}$extra")

  private fun rows(cat: String): List<Row> {
    val now = day(0); val movie = "discover/movie?sort_by=popularity.desc"; val tv = "discover/tv?sort_by=popularity.desc"
    val fresh = "&primary_release_date.gte=${day(150)}&primary_release_date.lte=$now"; val airing = "&air_date.gte=${day(14)}&air_date.lte=$now"
    val animeNow = Row(L.animeHot, "$tv&$JA&vote_count.gte=20&air_date.gte=${day(120)}&air_date.lte=$now&first_air_date.gte=${day(3650)}")
    val arabTv = Row(L.arabTv, "$tv&with_original_language=ar&first_air_date.gte=${day(900)}")
    return when (cat) {
      "movie" -> listOf(Row(L.hotMovies, "trending/movie/week"), Row(L.newMovies, movie + fresh), Row(L.arabMovies, "$movie&with_original_language=ar&primary_release_date.gte=${day(1500)}&primary_release_date.lte=$now")) +
        SERVICES.filter { it.second != 283 }.map { service(it, true) } +
        listOf(L.action to 28, L.comedy to 35, L.horror to 27, L.family to 10751).map { (n, g) -> Row(n, "$movie&with_genres=$g&primary_release_date.gte=${day(1100)}&primary_release_date.lte=$now") } + Row(L.top, "discover/movie?sort_by=vote_average.desc&vote_count.gte=3000")
      "tv" -> listOf(Row(L.hotTv, "trending/tv/week"), Row(L.airing, "$tv&$NOSHOW&vote_count.gte=5$airing"), arabTv, Row(L.turkTv, "$tv&with_original_language=tr&first_air_date.gte=${day(1100)}")) +
        SERVICES.filter { it.second != 283 }.map { service(it, false, "&without_genres=16") } + Row(L.mini, "$tv&with_type=2&vote_count.gte=30&first_air_date.gte=${day(1500)}") + Row(L.top, "discover/tv?sort_by=vote_average.desc&vote_count.gte=1500")
      "anime" -> listOf(animeNow, Row(L.animeSeason, "$tv&$JA&first_air_date.gte=${day(100)}&first_air_date.lte=$now"), Row(L.animeMovies, "$movie&$JA&vote_count.gte=30&primary_release_date.gte=${day(2200)}"),
        service(SERVICES.last(), false), service(SERVICES.first(), false, "&$JA"), Row(L.top, "discover/tv?sort_by=vote_average.desc&vote_count.gte=700&$JA"))
      "asia" -> listOf(Row(L.asiaHot, "$tv&$ASIA&vote_count.gte=5$airing")) + listOf(L.korea to "KR", L.japan to "JP", L.china to "CN", L.thai to "TH").map { (n, c) -> Row(n, "$tv&with_origin_country=$c&without_genres=16,10763,10764,10767&first_air_date.gte=${day(900)}&vote_count.gte=3") }
      else -> listOf(Row(L.hotWeek, "trending/all/week"), Row(L.newMovies, movie + fresh), Row(L.airing, "$tv&$NOSHOW&vote_count.gte=5$airing"), animeNow, arabTv, Row(L.asiaTv, "$tv&$ASIA&vote_count.gte=5$airing")) +
        SERVICES.map { service(it, false) } + Row(L.top, "discover/movie?sort_by=vote_average.desc&vote_count.gte=3000")
    }
  }

  /** One work never shows twice on a page, and an empty shelf does not show at all. */
  suspend fun home(cat: String, on: (List<Shelf>) -> Unit): Throwable? {
    val rows = rows(cat); val got = arrayOfNulls<Shelf>(rows.size); var fail: Throwable? = null
    val gate = Semaphore(Device.rowsTogether)
    fun page(): List<Shelf> { val seen = HashSet<String>(); return got.filterNotNull().mapNotNull { s -> s.items.filter { it.url !in seen }.let { l -> if (l.size == s.items.size) s else s.copy(items = l.toImmutableList()) }.takeIf { it.items.size >= 4 }?.also { x -> x.items.forEach { seen += it.url } } } }
    coroutineScope {
      rows.forEachIndexed { i, r -> launch { gate.withPermit {
        try { val (l, more) = list(r.path, 1); on(synchronized(got) { got[i] = Shelf(r.name, l.toImmutableList(), false, r.path, more); page() }) } catch (e: CancellationException) { throw e } catch (e: Exception) { fail = e }
      } } }
    }
    return fail
  }

  suspend fun list(path: String, page: Int): Pair<List<Item>, Boolean> {
    val p = path + (if ('?' in path) "&" else "?") + "page=$page"
    val o = get(p); val kind = if (path.startsWith("discover/movie") || path.startsWith("trending/movie")) "movie" else "tv"
    return items(o.optJSONArray("results").all(), kind) { items(get(p, "en-US").optJSONArray("results").all(), kind, null) } to (page < minOf(o.optInt("total_pages"), 500))
  }

  /** Works without a name in a script the reader knows take their English name. */
  private suspend fun items(l: List<JSONObject>, kind: String, english: (suspend () -> List<Item>)?): List<Item> {
    val out = l.filter { it.s("media_type").let { m -> m.isEmpty() || m == "movie" || m == "tv" } && it.s("poster_path").isNotEmpty() }.map { card(it, it.s("media_type").ifEmpty { kind }) }.distinctBy { it.url }
    if (english == null || out.none { odd(it.name) }) return out
    val en = try { english().associate { it.url to it.name } } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyMap() }
    return out.map { if (odd(it.name)) it.copy(name = en[it.url]?.takeIf { n -> !odd(n) } ?: it.name) else it }
  }
  private fun odd(s: String) = s.any { it.isLetter() && Character.UnicodeScript.of(it.code) !in setOf(Character.UnicodeScript.LATIN, Character.UnicodeScript.ARABIC, Character.UnicodeScript.COMMON) }

  private fun card(o: JSONObject, media: String): Item {
    val g = o.optJSONArray("genre_ids")?.let { a -> List(a.length()) { a.optInt(it) } } ?: o.optJSONArray("genres").all().map { it.optInt("id") }
    val anime = 16 in g && o.s("original_language") == "ja"
    return Item(o.s("title").ifEmpty { o.s("name") }.replace("\u200e", "").replace("\u200f", ""), "$media/${o.getInt("id")}", API, img(o.s("poster_path"), "w342"),
      if (media == "movie") (if (anime) "AnimeMovie" else "Movie") else if (anime) "Anime" else "TvSeries", year = (o.s("release_date").ifEmpty { o.s("first_air_date") }).take(4).toIntOrNull(), wide = img(o.s("backdrop_path"), "w780"), about = o.s("overview").replace(Regex("\\s+"), " ").let { if (it.length > 180) it.take(180).substringBeforeLast(' ') + "…" else it },
      rate = o.optDouble("vote_average").takeIf { it > 0 }?.let { "%.1f".format(Locale.US, it) }.orEmpty(), tags = g.mapNotNull { L.genre(it) }.distinct().take(2).joinToString(L.comma))
  }

  private suspend fun found(q: String, lang: String) = get("search/multi?query=" + java.net.URLEncoder.encode(q, "UTF-8"), lang).optJSONArray("results").all()

  /** TMDB ranks by the names of the language it is asked in, so a work with an Arabic name falls behind when its English one is typed.
   *  Both languages are asked: the one the words are written in gives the order, the user's gives the names. */
  suspend fun search(q: String): List<Item> = coroutineScope {
    val mine = async { runCatching { found(q, lang()) } }; val other = if (lang() == "en-US") null else async { runCatching { found(q, "en-US") } }
    val m = mine.await(); val o = other?.await(); m.exceptionOrNull()?.let { if (it is CancellationException || o?.isSuccess != true) throw it }
    val en = o?.getOrNull()?.let { items(it, "tv", null) }.orEmpty(); val own = items(m.getOrNull().orEmpty(), "tv") { en }
    val named = own.associateBy { it.url }; val latin = !ARABIC.containsMatchIn(q)
    val all = (if (latin && en.isNotEmpty()) en + own else own + en).distinctBy { it.url }
    // The first works only the English answer holds are given their name in the user's language too.
    all.mapIndexed { i, x -> async { named[x.url] ?: if (i >= 8 || other == null) x else try { card(get(x.url), x.url.substringBefore('/')).takeIf { !odd(it.name) && it.poster != null } ?: x } catch (e: CancellationException) { throw e } catch (_: Exception) { x } } }.awaitAll()
  }

  /** The poster without words, for a tall picture that carries the name itself. */
  suspend fun tall(i: Item): String? = if (i.api != API) null else get("${i.url}/images?include_image_language=null").optJSONArray("posters").all().firstOrNull { it.isNull("iso_639_1") }?.let { img(it.s("file_path"), "w780") }

  private val looked = java.util.Collections.synchronizedMap(HashMap<String, Item?>())
  /** What the catalogue knows about a source's work: its wide picture and its story. Only a sure match counts. */
  suspend fun look(i: Item): Item? {
    if (looked.containsKey(i.key)) return looked[i.key]
    val q = Match.clean(i.name); val hit = items(found(q, lang()), "tv") { items(found(q, "en-US"), "tv", null) }.filter { it.wide != null }.map { it to Match.score(i.name, i.year ?: Match.year(i.name), it.name, it.year) }.filter { it.second >= 95 }.maxByOrNull { it.second }?.first
    looked[i.key] = hit; return hit
  }

  // ---- One work -------------------------------------------------------------------------------------
  private val ARABIC = Regex("[\\u0600-\\u06FF]")

  suspend fun open(i: Item): Card {
    val movie = i.url.startsWith("movie/")
    val o = get("${i.url}?append_to_response=alternative_titles,translations,recommendations")
    val tr = o.optJSONObject("translations")?.optJSONArray("translations").all().groupBy { it.s("iso_639_1") }.mapValues { (_, l) -> l.mapNotNull { it.optJSONObject("data") } }
    fun names(code: String) = tr[code].orEmpty().map { d -> d.s("title").ifEmpty { d.s("name") } }.filter { it.isNotEmpty() }
    val other = o.optJSONObject("alternative_titles")?.let { it.optJSONArray("titles") ?: it.optJSONArray("results") }.all()
    val original = o.s("original_title").ifEmpty { o.s("original_name") }; val from = o.s("original_language")
    val english = names("en").ifEmpty { if (from == "en") listOf(original) else emptyList() }
    val alt = other.map { it.s("title") }
    val arab = (names("ar") + alt).filter { ARABIC.containsMatchIn(it) } + listOf(i.name).filter { ARABIC.containsMatchIn(it) }
    val romaji = other.filter { it.s("iso_3166_1") == "JP" && !odd(it.s("title")) }.map { it.s("title") }
    // Arabic works are asked by their Arabic name only. Turkish works are listed by their Arabic name on Arabic sites.
    // Every other work is asked by its English name; its Arabic name is only the last resort.
    val ask = when (from) {
      "ar" -> listOf(original) + arab
      "tr" -> arab.take(3) + original + english
      else -> english.take(1) + listOf(original).filter { !odd(it) } + romaji.take(1) + arab.take(1)
    }.filter { it.isNotBlank() }.distinctBy { Match.clean(it) }.take(5)
    val c = card(o, i.url.substringBefore('/'))
    val name = c.name.takeIf { !odd(it) } ?: english.firstOrNull() ?: c.name
    val item = c.copy(name = name, poster = c.poster ?: i.poster)
    val seasons = o.optJSONArray("seasons").all().filter { it.optInt("season_number") > 0 && it.optInt("episode_count") > 0 }
    val related = items(o.optJSONObject("recommendations")?.optJSONArray("results").all(), i.url.substringBefore('/'), null).filter { !odd(it.name) }
    val work = Work(item, o.s("overview").ifEmpty { tr["en"].orEmpty().firstNotNullOfOrNull { d -> d.s("overview").ifEmpty { null } }.orEmpty() }, item.year, o.optDouble("vote_average").takeIf { it > 0 }?.let { "%.1f".format(Locale.US, it) },
      o.optJSONArray("genres").all().map { it.s("name") }.filter { it.isNotEmpty() }.toImmutableList(), item.wide, o.optInt("runtime").takeIf { it > 0 }, !movie, false,
      if (movie) persistentListOf(Season("", persistentListOf(Ep("m", name, null, null, "", null, null, null)))) else seasons.map { Season("|${it.optInt("season_number")}", persistentListOf(), it.optInt("season_number")) }.toImmutableList(), related.toImmutableList())
    return Card(work, (ask + english + original + arab + alt.filter { !odd(it) }).filter { it.isNotBlank() }.distinctBy { Match.clean(it) }.take(24), ask, seasons.associate { it.optInt("season_number") to it.optInt("episode_count") })
  }

  /** Episodes that have aired, exactly as TMDB numbers them. */
  suspend fun season(i: Item, n: Int): List<Ep> {
    val now = day(-1)
    var l = get("${i.url}/season/$n").optJSONArray("episodes").all()
    if (l.isNotEmpty() && l.count { odd(it.s("name")) } > l.size / 3) l = get("${i.url}/season/$n", "en-US").optJSONArray("episodes").all()
    return l.filter { it.s("air_date").let { d -> d.isNotEmpty() && d <= now } }.map { e ->
      val k = e.optInt("episode_number")
      Ep("${n}x$k", e.s("name").takeIf { t -> !t.matches(Regex("(الحلقة|Episode|Épisode)\\s*\\d+", RegexOption.IGNORE_CASE)) }.orEmpty(), k, n, "", img(e.s("still_path"), "w300"), e.s("overview").ifEmpty { null }, e.optInt("runtime").takeIf { it > 0 })
    }
  }
}
