package app.kagem.engine

import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.collections.immutable.toImmutableList
import app.kagem.core.Device
import app.kagem.core.Ep
import app.kagem.core.Item
import app.kagem.core.Season
import app.kagem.core.Shelf
import app.kagem.core.Work
import com.lagradost.cloudstream3.AnimeLoadResponse
import com.lagradost.cloudstream3.AnimeSearchResponse
import com.lagradost.cloudstream3.DubStatus
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.EpisodeResponse
import com.lagradost.cloudstream3.LiveStreamLoadResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.MovieLoadResponse
import com.lagradost.cloudstream3.MovieSearchResponse
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.TvSeriesLoadResponse
import com.lagradost.cloudstream3.TvSeriesSearchResponse
import com.lagradost.cloudstream3.TvType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.IOException

/** Every question the app asks a source goes through here: background thread, time limit, and no crash. */
object Ask {
  private val SKIP = setOf(TvType.Music, TvType.AudioBook, TvType.Audio, TvType.Podcast)

  suspend fun <T> safe(ms: Long, block: suspend () -> T): T = withContext(Device.ask) {
    try { withTimeout(ms) { block() } } catch (e: TimeoutCancellationException) { throw IOException("timeout") } catch (e: CancellationException) { throw e } catch (e: Exception) { throw e } catch (e: Throwable) { throw IOException(e.toString(), e) }
  }

  fun item(r: SearchResponse, api: MainAPI) = Item(r.name.trim(), r.url, api.name, r.posterUrl, r.type?.name ?: "", r.posterHeaders?.toImmutableMap() ?: persistentMapOf(),
    (r as? MovieSearchResponse)?.year ?: (r as? TvSeriesSearchResponse)?.year ?: (r as? AnimeSearchResponse)?.year ?: Match.year(r.name))
  private fun keep(r: SearchResponse) = r.type !in SKIP

  /** Fills the home shelf by shelf, in the source's own order. */
  suspend fun home(api: MainAPI, onShelves: (List<Shelf>) -> Unit): Throwable? {
    val asks = api.mainPage
    val got = arrayOfNulls<List<Shelf>>(asks.size)
    var fail: Throwable? = null
    val gate = Semaphore(if (api.sequentialMainPage) 1 else Device.rowsTogether)
    coroutineScope {
      asks.forEachIndexed { i, a ->
        launch {
          gate.withPermit {
            if (api.sequentialMainPage && i > 0) delay(api.sequentialMainPageDelay)
            try {
              val s = shelves(api, MainPageRequest(a.name, a.data, a.horizontalImages), 1)
              synchronized(got) { got[i] = s }
              onShelves(synchronized(got) { got.filterNotNull().flatten() })
            } catch (e: CancellationException) { throw e } catch (e: Exception) { fail = e }
          }
        }
      }
    }
    return fail
  }

  private suspend fun shelves(api: MainAPI, q: MainPageRequest, page: Int): List<Shelf> = safe(api.getMainPageTimeoutMs ?: 60_000) {
    val r = api.getMainPage(page, q)
    r?.items.orEmpty().mapNotNull { l ->
      val items = l.list.filter(::keep).map { item(it, api) }.distinctBy { it.url }
      if (items.isEmpty()) null else Shelf(l.name.ifBlank { q.name }, items.toImmutableList(), l.isHorizontalImages, q.data, r?.hasNext == true)
    }
  }

  suspend fun more(api: MainAPI, s: Shelf, page: Int): Pair<List<Item>, Boolean> {
    val r = shelves(api, MainPageRequest(s.name, s.data, s.wide), page)
    val hit = r.firstOrNull { it.name == s.name } ?: r.firstOrNull()
    return (hit?.items ?: emptyList()) to (hit?.more == true)
  }

  suspend fun search(api: MainAPI, q: String): List<Item> = safe(api.searchTimeoutMs ?: 45_000) {
    api.search(q, 1)?.items.orEmpty().filter(::keep).map { item(it, api) }.distinctBy { it.url }
  }

  /** Asks the sources (two by two on TV) and reports each answer as soon as it arrives. */
  suspend fun searchAll(list: List<MainAPI>, q: String, onAnswer: (MainAPI, Result<List<Item>>) -> Unit) = coroutineScope {
    val gate = Semaphore(Device.askTogether)
    list.forEach { api -> launch { gate.withPermit { onAnswer(api, try { Result.success(search(api, q)) } catch (e: CancellationException) { throw e } catch (e: Exception) { Result.failure(e) }) } } }
  }

  suspend fun work(api: MainAPI, item: Item): Work = safe(api.loadTimeoutMs ?: 60_000) { normalize(api.load(item.url) ?: throw IOException("empty"), item, api) }

  private fun normalize(r: LoadResponse, from: Item, api: MainAPI): Work {
    val item = from.copy(name = r.name.trim().ifEmpty { from.name }, poster = r.posterUrl ?: from.poster, headers = r.posterHeaders?.toImmutableMap() ?: from.headers, kind = r.type.name, year = r.year ?: from.year)
    val seasons: List<Season> = when (r) {
      is TvSeriesLoadResponse -> seasons(r.episodes, r, "")
      is AnimeLoadResponse -> r.episodes.entries.filter { it.value.isNotEmpty() }.let { g -> g.flatMap { (d, e) -> seasons(e, r, if (g.size > 1) d.label() else "") } }
      is MovieLoadResponse -> single(r.dataUrl, r)
      is LiveStreamLoadResponse -> single(r.dataUrl, r)
      else -> emptyList()
    }
    return Work(item, r.plot?.trim().orEmpty(), r.year, r.score?.toString(10)?.takeIf { it != "0" && it != "0.0" }, r.tags.orEmpty().take(6).toImmutableList(), r.backgroundPosterUrl, r.duration,
      r is TvSeriesLoadResponse || r is AnimeLoadResponse && seasons.sumOf { it.eps.size } > 1, r is LiveStreamLoadResponse, seasons.toImmutableList(), r.recommendations.orEmpty().filter(::keep).map { item(it, api) }.toImmutableList())
  }
  private fun DubStatus.label() = if (this == DubStatus.Dubbed) "D" else "S"
  private fun single(data: String, r: LoadResponse) = if (data.isBlank()) emptyList() else listOf(Season("", persistentListOf(Ep("m", r.name, null, null, data, null, null, r.duration))))

  /** Season names: "" when there is one, else the number; a leading D/S marks dubbed or subbed. */
  private fun seasons(all: List<Episode>, r: LoadResponse, tag: String): List<Season> {
    val names = (r as? EpisodeResponse)?.seasonNames
    val groups = all.groupBy { it.season }.toSortedMap(compareBy { it ?: 1 })
    return groups.map { (n, list) ->
      val info = names?.firstOrNull { it.season == n }
      val label = info?.name ?: (info?.displaySeason ?: n)?.toString() ?: ""
      Match.listed(list.map { it.episode }, list.map { it.name })?.let { real -> list.forEachIndexed { i, e -> e.episode = real[i] } }
      val sorted = if (list.all { it.episode != null }) list.sortedBy { it.episode } else list
      Season(listOf(tag, label).joinToString("|"), sorted.mapIndexed { i, e ->
        Ep("$tag${n ?: 1}x${e.episode ?: "i$i"}" + if (e.episode != null && sorted.indexOfFirst { it.episode == e.episode } < i) "#$i" else "", e.name?.trim().orEmpty(), e.episode ?: i + 1, n, e.data, e.posterUrl, e.description?.trim(), e.runTime)
      }.toImmutableList())
    }
  }
}
