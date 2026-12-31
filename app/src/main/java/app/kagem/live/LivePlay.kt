package app.kagem.live

import app.kagem.play.forVideo
import app.kagem.ui.L
import java.io.IOException
import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import app.kagem.core.Device
import app.kagem.core.Prefs
import app.kagem.engine.Ask
import app.kagem.engine.Engine
import com.lagradost.cloudstream3.LiveStreamLoadResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MovieLoadResponse
import com.lagradost.cloudstream3.TvSeriesLoadResponse
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class On { Idle, Joining, Playing, Cut, Failed }

/** Plays one channel at a time, small or full screen, and brings it back by itself when the stream is cut. */
class LivePlay(ctx: Context, private val scope: CoroutineScope) {
  private enum class Form { Hls, Ts, Dash, Any }
  private data class Way(val url: String, val form: Form, val heads: Map<String, String>)

  var ch by mutableStateOf<Channel?>(null); private set
  var state by mutableStateOf(On.Idle); private set
  var height by mutableIntStateOf(0); private set
  private var ways: List<Way> = emptyList()
  private var way = 0
  private var others: List<Channel>? = null
  private var job: Job? = null
  private var back: Job? = null
  /** When this address last began to play, and when it was cut. */
  private var since = 0L
  private val cuts = ArrayDeque<Long>()
  private var waitFrom = 0L
  private var steady = false
  private var joinAt = 0L

  /** A list address often answers with a redirect that carries a short-lived token: refreshing must ask the channel's own address again. */
  @Volatile private var own = ""
  @Volatile private var landed = ""
  private val http = Live.http.newBuilder().forVideo().readTimeout(20, java.util.concurrent.TimeUnit.SECONDS).addInterceptor { c ->
    val q = c.request(); val u = q.url.toString()
    val r = c.proceed(if (landed.isNotEmpty() && u == landed) q.newBuilder().url(own).build() else q)
    if (u == own || u == landed) landed = r.request.url.toString().takeIf { it != own && it.contains(".m3u8") } ?: ""
    r
  }.build()

  /** Before the first picture a dead address is given up at once; after it, short failures are waited out. */
  private val patience = object : DefaultLoadErrorHandlingPolicy() {
    override fun getMinimumLoadableRetryCount(type: Int) = if (!steady) 1 else if (type == C.DATA_TYPE_MANIFEST) 20 else 6
    override fun getRetryDelayMsFor(i: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
      val code = (i.exception as? HttpDataSource.InvalidResponseCodeException)?.responseCode ?: 0
      if (i.exception is androidx.media3.common.ParserException) return C.TIME_UNSET
      if (i.mediaLoadData.dataType == C.DATA_TYPE_MANIFEST) return if (steady && code !in listOf(401, 404, 410)) 3_000 else if (i.errorCount > 1) C.TIME_UNSET else 600
      return if (code in listOf(401, 403, 404, 406, 410)) C.TIME_UNSET else (500L shl (i.errorCount - 1).coerceIn(0, 3))
    }
  }

  val exo: ExoPlayer = ExoPlayer.Builder(ctx, DefaultRenderersFactory(ctx).setEnableDecoderFallback(true))
    .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(20_000, 60_000, 1_000, 2_500).setTargetBufferBytes(Device.videoBuffer).setPrioritizeTimeOverSizeThresholds(false).build())
    .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
    .setHandleAudioBecomingNoisy(true).build().apply { trackSelectionParameters = trackSelectionParameters.buildUpon().setPreferredAudioLanguage("ar").setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build() }

  private val keys = app.kagem.play.Keys(ctx, { if (state == On.Playing) exo.play() else retry() }, { exo.pause() }, {}, {})
  private fun tell() = keys.tell(ch?.name.orEmpty(), "", state == On.Playing && exo.playWhenReady, -1, 0, 1f)

  init {
    exo.addListener(object : Player.Listener {
      override fun onIsPlayingChanged(v: Boolean) { tell() }
      override fun onVideoSizeChanged(v: VideoSize) { height = v.height }
      override fun onPlaybackStateChanged(s: Int) {
        when (s) {
          Player.STATE_READY -> { waitFrom = 0; if (state != On.Playing) since = now(); steady = true; state = On.Playing }
          Player.STATE_BUFFERING -> waitFrom = now()
          Player.STATE_ENDED -> cut("end")
          else -> {}
        }
      }
      override fun onPlayerError(e: PlaybackException) {
        Log.w("KageLive", "${ch?.name}: ${e.errorCodeName} ${e.cause}")
        if (e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) { exo.seekToDefaultPosition(); exo.prepare() } else cut(e.errorCodeName)
      }
    })
    // A stream may also stop without an error: waiting too long counts as a cut.
    scope.launch {
      while (isActive) {
        delay(1000)
        if (state == On.Playing && exo.playWhenReady && waitFrom > 0 && now() - waitFrom > 14_000) { more(); cut("stall") }
        else if (state == On.Joining && joinAt > 0 && now() - joinAt > 18_000) cut("slow")
        if (state == On.Playing && cuts.isNotEmpty() && now() - cuts.last() > 60_000) cuts.clear()
      }
    }
  }
  private fun now() = android.os.SystemClock.elapsedRealtime()

  /** The seconds kept behind the live edge: the setting, plus what this channel turned out to need. */
  private fun behind(c: Channel) = Prefs.liveBuffer + (Prefs.str("wait:" + c.key)?.toIntOrNull() ?: 0)
  private fun more() { ch?.let { c -> Prefs.put("wait:" + c.key, ((Prefs.str("wait:" + c.key)?.toIntOrNull() ?: 0) + 5).coerceAtMost(30).toString()) } }

  fun play(c: Channel) { others = null; start(c) }
  /** [from] is another copy of the same channel when its own address is dead; the user keeps seeing the one chosen. */
  private fun start(c: Channel, from: Channel = c) {
    // Accounts often allow one connection: the old channel is let go before the new one is asked for.
    job?.cancel(); back?.cancel(); exo.stop(); exo.clearMediaItems()
    ch = c; state = On.Joining; ways = emptyList(); way = 0; cuts.clear(); steady = false; height = 0; joinAt = 0
    job = scope.launch {
      ways = try { withContext(Dispatchers.IO) { find(from) } } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.w("KageLive", c.name, e); emptyList() }
      if (ways.isEmpty()) other() else open()
    }
    if (from === c) Device.scope.launch(Device.work) { Live.mark(c, "seen", true) }
  }

  private val XT = Regex("^(https?://[^/]+(?:/live)?/[^/]+/[^/]+/\\d+)(?:\\.(ts|m3u8))?$")
  private suspend fun find(c: Channel): List<Way> {
    if (c.list.startsWith("ext:")) return fromExtension(c)
    val heads = buildMap { put("User-Agent", c.ua.ifEmpty { Live.UA }); if (c.ref.isNotEmpty()) put("Referer", c.ref) }
    XT.find(c.url)?.let { m ->
      val hls = Way(m.groupValues[1] + ".m3u8", Form.Hls, heads); val ts = Way(m.groupValues[1] + ".ts", Form.Ts, heads)
      return when (Prefs.liveFormat) { "hls" -> listOf(hls); "ts" -> listOf(ts); else -> if (m.groupValues[2] == "ts") listOf(ts, hls) else listOf(hls, ts) }
    }
    val path = c.url.substringBefore('?').lowercase()
    return when { path.endsWith(".m3u8") || c.url.contains(".m3u8") -> listOf(Way(c.url, Form.Hls, heads)); path.endsWith(".mpd") -> listOf(Way(c.url, Form.Dash, heads)); else -> listOf(Way(c.url, Form.Any, heads), Way(c.url, Form.Hls, heads)) }
  }
  private suspend fun fromExtension(c: Channel): List<Way> {
    val a = Engine.source(c.list.removePrefix("ext:")) ?: return emptyList()
    val r: LoadResponse = Ask.safe(40_000) { a.load(c.url) } ?: return emptyList()
    val data = when (r) { is LiveStreamLoadResponse -> r.dataUrl; is MovieLoadResponse -> r.dataUrl; is TvSeriesLoadResponse -> r.episodes.firstOrNull()?.data; else -> null } ?: return emptyList()
    val got = java.util.Collections.synchronizedList(ArrayList<ExtractorLink>())
    try { Ask.safe(40_000) { a.loadLinks(data, false, {}, { got += it }) } } catch (e: CancellationException) { throw e } catch (e: Exception) { if (got.isEmpty()) throw e }
    return got.toList().sortedByDescending { it.quality }.distinctBy { it.url }.map { l ->
      Way(l.url, when (l.type) { ExtractorLinkType.M3U8 -> Form.Hls; ExtractorLinkType.DASH -> Form.Dash; else -> Form.Any }, l.getAllHeaders())
    }
  }

  private fun open() {
    val w = ways.getOrNull(way) ?: return other(); val c = ch ?: return
    own = w.url; landed = ""; waitFrom = 0; joinAt = now()
    val ua = w.heads.entries.firstOrNull { it.key.equals("user-agent", true) }?.value
    val data = OkHttpDataSource.Factory(http).setUserAgent(ua ?: Live.UA).setDefaultRequestProperties(w.heads.filterKeys { !it.equals("user-agent", true) })
    val secs = behind(c)
    val item = MediaItem.Builder().setUri(w.url).apply { if (secs > 0) setLiveConfiguration(MediaItem.LiveConfiguration.Builder().setTargetOffsetMs(secs * 1000L + 6_000).setMinPlaybackSpeed(1f).setMaxPlaybackSpeed(1f).build()) }.build()
    val flags = DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS or DefaultTsPayloadReaderFactory.FLAG_IGNORE_SPLICE_INFO_STREAM
    val src: MediaSource = when (w.form) {
      Form.Hls -> HlsMediaSource.Factory(data).setExtractorFactory(DefaultHlsExtractorFactory(flags, true)).setAllowChunklessPreparation(true).setLoadErrorHandlingPolicy(patience).createMediaSource(item)
      Form.Dash -> DashMediaSource.Factory(data).setLoadErrorHandlingPolicy(patience).createMediaSource(item)
      else -> ProgressiveMediaSource.Factory(data, DefaultExtractorsFactory().setTsExtractorFlags(flags)).setLoadErrorHandlingPolicy(patience).createMediaSource(item)
    }
    exo.setMediaSource(src); exo.prepare(); exo.playWhenReady = true
  }

  private fun cut(why: String) {
    if (ch == null || state == On.Idle || state == On.Failed) return
    Log.i("KageLive", "cut: $why, way ${way + 1}/${ways.size}, steady=$steady")
    exo.stop()
    if (!steady) { way++; state = On.Joining; if (way < ways.size) open() else other(); return }
    cuts.addLast(now()); while (cuts.isNotEmpty() && now() - cuts.first() > 60_000) cuts.removeFirst()
    if (cuts.size > 6) { state = On.Failed; return }
    // A raw stream that keeps breaking may hold better as a playlist, and the other way round.
    if (cuts.size == 3 && ways.size > 1) { way = (way + 1) % ways.size }
    state = On.Cut
    back?.cancel(); back = scope.launch { delay((500L shl (cuts.size - 1).coerceIn(0, 3))); open() }
  }

  /** Nothing of this channel answers: the same channel elsewhere, then say so. */
  private fun other() {
    val c = ch ?: return
    job = scope.launch {
      val l = others ?: withContext(Device.work) { Live.copies(c) }.filter { !it.list.startsWith("ext:") || !c.list.startsWith("ext:") }.take(3)
      val next = l.firstOrNull(); others = l.drop(1)
      if (next == null) { state = On.Failed; joinAt = 0; app.kagem.core.Errors.note(c.name, IOException(L.chFailed)) } else { val rest = others; start(c, next); others = rest }
    }
  }

  fun retry() { ch?.let { play(it) } }
  fun stop() { job?.cancel(); back?.cancel(); exo.stop(); exo.clearMediaItems(); state = On.Idle; tell() }
  fun close() { stop(); keys.close(); exo.release() }
}
