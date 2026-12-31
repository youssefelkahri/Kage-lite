package app.kagem.live

import app.kagem.engine.Match
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.LoadResponse.Companion.addActors
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageData
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.Score
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.newEpisode
import com.lagradost.cloudstream3.newHomePageResponse
import com.lagradost.cloudstream3.newMovieLoadResponse
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.lagradost.cloudstream3.newTvSeriesLoadResponse
import com.lagradost.cloudstream3.newTvSeriesSearchResponse
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.newExtractorLink
import org.json.JSONArray
import org.json.JSONObject

val ANIME = Regex("anime|انمي|أنمي|انيمي", RegexOption.IGNORE_CASE)

/** The films and series of an Xtream account, as a source like any other. Lists and search come from the device. */
class Account(val list: TvList) : MainAPI() {
  override var name = list.name
  override var mainUrl = list.url
  override var lang = "un"
  override val hasMainPage = true
  override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries, TvType.Anime)
  override val mainPage: List<MainPageData> get() = listOf("movie", "series").flatMap { k -> Live.groups(k, list.id).map { MainPageData(it.name, "$k|${it.name}", false) } }

  override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
    val (k, g) = request.data.split("|", limit = 2)
    val l = Live.of(Group(list.id, k, g, 0), (page - 1) * 40, 40)
    return newHomePageResponse(request, l.map { card(it) }, l.size == 40)
  }
  override suspend fun search(query: String): List<SearchResponse> = Live.find(query, listOf("movie", "series"), list.id, 80).map { card(it) }

  private fun card(c: Channel): SearchResponse {
    val y = c.epg.toIntOrNull() ?: Match.year(c.name)
    return if (c.kind == "movie") newMovieSearchResponse(c.name, "movie/${c.id}.${c.url}", TvType.Movie, false) { posterUrl = c.pic; year = y }
    else newTvSeriesSearchResponse(c.name, "series/${c.id}", if (ANIME.containsMatchIn(c.group)) TvType.Anime else TvType.TvSeries, false) { posterUrl = c.pic; year = y }
  }

  private fun JSONObject.s(k: String) = if (isNull(k)) "" else optString(k).trim()
  private fun picture(o: JSONObject) = when (val b = o.opt("backdrop_path")) { is JSONArray -> b.optString(0); is String -> b; else -> "" }.ifEmpty { null }
  private suspend fun LoadResponse.fill(o: JSONObject, pic: String?) {
    plot = o.s("plot").ifEmpty { o.s("description") }; posterUrl = pic ?: o.s("cover").ifEmpty { o.s("movie_image") }.ifEmpty { null }; backgroundPosterUrl = picture(o)
    tags = o.s("genre").split(',', '/').map { it.trim() }.filter { it.isNotEmpty() }
    year = Regex("(19|20)\\d\\d").find(o.s("releasedate").ifEmpty { o.s("releaseDate") })?.value?.toInt()
    score = Score.from10(o.s("rating")); addActors(o.s("cast").split(',').map { it.trim() }.filter { it.isNotEmpty() }.take(8))
  }

  override suspend fun load(url: String): LoadResponse? {
    val id = url.substringAfterLast("/")
    if (url.contains("movie/")) {
      val num = id.substringBefore('.')
      val o = runCatching { Live.askAccount(list, "get_vod_info&vod_id=$num") }.getOrNull()
      val m = o?.optJSONObject("movie_data"); val i = o?.optJSONObject("info") ?: JSONObject()
      val ext = m?.s("container_extension")?.ifEmpty { null } ?: id.substringAfter('.', "mp4")
      return newMovieLoadResponse(m?.s("name")?.ifEmpty { null } ?: i.s("name"), url, TvType.Movie, "${list.url}/movie/${list.user}/${list.pass}/$num.$ext") { fill(i, i.s("movie_image").ifEmpty { null }); duration = i.optInt("duration_secs").takeIf { it > 0 }?.div(60) }
    }
    val o = Live.askAccount(list, "get_series_info&series_id=$id"); val i = o.optJSONObject("info") ?: JSONObject()
    val all = ArrayList<Episode>()
    // Seasons come as an object keyed by number, or as a plain list of lists.
    val by = o.opt("episodes"); val sets = when (by) { is JSONObject -> by.keys().asSequence().map { it to by.optJSONArray(it) }.toList(); is JSONArray -> List(by.length()) { "${it + 1}" to by.optJSONArray(it) }; else -> emptyList() }
    sets.forEach { (k, l) -> for (n in 0 until (l?.length() ?: 0)) {
      val e = l!!.optJSONObject(n) ?: continue; val x = e.optJSONObject("info")
      all += newEpisode("${list.url}/series/${list.user}/${list.pass}/${e.s("id")}.${e.s("container_extension").ifEmpty { "mp4" }}", {
        season = e.optInt("season").takeIf { it > 0 } ?: k.toIntOrNull(); episode = e.optInt("episode_num").takeIf { it > 0 } ?: (n + 1)
        val num = episode; name = e.s("title").let { t -> t.substringAfterLast(" - ", t).takeIf { it.isNotBlank() && !it.matches(Regex("(?i)(s\\d+)?\\s*e?0*$num")) && !it.matches(Regex("(?i).*s\\d+\\s*e\\d+")) } }
        posterUrl = x?.s("movie_image")?.ifEmpty { null }; description = x?.s("plot")?.ifEmpty { null }; runTime = x?.optInt("duration_secs")?.takeIf { it > 0 }?.div(60)
      }, false)
    } }
    return newTvSeriesLoadResponse(i.s("name"), url, TvType.TvSeries, all) { fill(i, null) }
  }

  override suspend fun loadLinks(data: String, isCasting: Boolean, subtitleCallback: (SubtitleFile) -> Unit, callback: (ExtractorLink) -> Unit): Boolean {
    callback(newExtractorLink(name, name, data, if (data.endsWith(".m3u8")) ExtractorLinkType.M3U8 else ExtractorLinkType.VIDEO) { headers = mapOf("User-Agent" to Live.UA) })
    return true
  }
}
