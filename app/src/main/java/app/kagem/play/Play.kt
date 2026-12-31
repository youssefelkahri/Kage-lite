package app.kagem.play

import app.kagem.core.Errors
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.drm.DefaultDrmSessionManager
import androidx.media3.exoplayer.drm.DrmSessionManager
import androidx.media3.exoplayer.drm.FrameworkMediaDrm
import androidx.media3.exoplayer.drm.HttpMediaDrmCallback
import androidx.media3.exoplayer.drm.LocalMediaDrmCallback
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import app.kagem.core.Db
import app.kagem.core.Device
import app.kagem.core.Ep
import app.kagem.core.Item
import app.kagem.core.Prefs
import app.kagem.core.Watch
import app.kagem.ui.L
import app.kagem.engine.Ask
import com.lagradost.cloudstream3.CommonActivity
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.USER_AGENT
import com.lagradost.cloudstream3.utils.DrmExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.uuid.toJavaUuid

enum class Phase { Finding, Loading, Playing, NoLinks, Failed }
data class Track(val label: String, val lang: String?, val on: Boolean, val group: Tracks.Group, val index: Int)

/** One viewing: finds the links of an episode, plays the best one and moves on only when a server really fails. */
class Play(private val ctx: Context, private val scope: CoroutineScope, val api: MainAPI, val item: Item, private val onStuck: (slow: Boolean) -> Boolean = { false }, private val onLast: () -> Boolean = { false }, private val onNext: () -> Unit = {}, private val onEnd: () -> Unit) {
  val links = mutableStateListOf<ExtractorLink>()
  val subs = mutableStateListOf<SubtitleFile>()
  private val dead = mutableStateListOf<String>()
  var phase by mutableStateOf(Phase.Finding); private set
  var link by mutableStateOf<ExtractorLink?>(null); private set
  var sub by mutableStateOf<SubtitleFile?>(null); private set
  var ep by mutableStateOf<Ep?>(null); private set
  var label = ""; private set
  var playing by mutableStateOf(false); private set
  var wants by mutableStateOf(true); private set
  /** Where the video is, for saving and going on. The screen reads [time], which rests while no bar is shown. */
  var pos = 0L; private set
  var time by mutableLongStateOf(0); private set
  var watched = false; set(v) { field = v; if (v) show() }
  private fun show() { time = pos; buffered = exo.bufferedPosition }
  var dur by mutableLongStateOf(0); private set
  var buffered by mutableLongStateOf(0); private set
  var speed by mutableFloatStateOf(1f); private set
  var live by mutableStateOf(false); private set
  var audio by mutableStateOf<List<Track>>(emptyList()); private set
  var texts by mutableStateOf<List<Track>>(emptyList()); private set
  var height by mutableStateOf(0); private set
  private var find: Job? = null
  /** Each opening has its own number, so the timer of an earlier try never ends a later one. */
  private var turn = 0
  private var searching = false
  private var gone = false
  private var worked = false
  private var picked = false
  /** The server these episodes play from; the next one begins on it too. */
  private var server: String? = null
  /** How long the episode should be, in minutes. */
  var minutes: Int? = null
  /** Called once when the end is near, so that the next episode can be made ready. */
  var onNear: () -> Unit = {}
  private var near = false
  /** The user chose this link: it is not judged. */
  private var byHand = false
  private var guard: Job? = null
  private var renewing: Job? = null
  private val renewed = HashSet<String>()
  private var shownAt = 0L
  private var still = 0
  private var begun = 0
  private var saveAt = 0L
  private var retried: String? = null
  /** What the subtitle layer shows now. */
  var cues by mutableStateOf<List<Cue>>(emptyList()); private set
  /** Moves the text against the picture, in milliseconds. */
  var shift by mutableLongStateOf(0); private set
  /** Where a run of skips will land; the video moves once, after the last press. */
  var aim by mutableStateOf<Long?>(null); private set
  private var file by mutableStateOf<SubText?>(null)
  private var inside: List<Cue> = emptyList()
  private var reading: Job? = null
  private var skip: Job? = null
  private val subKey = "sub:" + api.name

  private val keys = Keys(ctx, { exo.play() }, { pause() }, { seekTo(it) }, { onNext() })

  val exo: ExoPlayer = ExoPlayer.Builder(ctx, DefaultRenderersFactory(ctx).setEnableDecoderFallback(true))
    .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(25_000, 90_000, 1_200, 2_500).setTargetBufferBytes(Device.videoBuffer).setPrioritizeTimeOverSizeThresholds(false).build())
    .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
    .setHandleAudioBecomingNoisy(true).build()

  init {
    exo.addListener(object : Player.Listener {
      override fun onIsPlayingChanged(v: Boolean) { playing = v; tell() }
      override fun onPlayWhenReadyChanged(v: Boolean, r: Int) { wants = v; tell() }
      override fun onPlaybackStateChanged(s: Int) {
        if (s == Player.STATE_READY) { if (decoy()) return; if (shownAt == 0L) shownAt = System.currentTimeMillis(); guard?.cancel(); link?.let { server = it.server }; if (!worked) { worked = true; used(1) }; phase = Phase.Playing; live = exo.isCurrentMediaItemLive; tell() }
        if (s == Player.STATE_BUFFERING && phase != Phase.Failed) phase = Phase.Loading
        if (s == Player.STATE_ENDED) { save(); onEnd() }
      }
      override fun onVideoSizeChanged(v: androidx.media3.common.VideoSize) { height = v.height }
      override fun onTracksChanged(t: Tracks) { audio = tracks(t, C.TRACK_TYPE_AUDIO); texts = tracks(t, C.TRACK_TYPE_TEXT) }
      override fun onCues(g: CueGroup) { inside = g.cues; if (file == null) draw(true) }
      override fun onPlayerError(e: PlaybackException) {
        if (e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) { exo.seekToDefaultPosition(); exo.prepare(); return }
        Errors.note("${api.name} · ${link?.url?.let { android.net.Uri.parse(it).host }.orEmpty()}", e)
        if (e.errorCode in 4000..4999 && link?.url != retried) { // The device's decoder tripped, not the server: same link once more.
          retried = link?.url; val l = link!!; val at = pos
          scope.launch { delay(900); if (link === l) start(l, at) }
        } else if (shownAt > 0) renew() else next()
      }
    })
    scope.launch {
      while (isActive) {
        if (link != null) {
          pos = exo.currentPosition; dur = exo.duration.coerceAtLeast(0); if (watched) show()
          if (playing && System.currentTimeMillis() - saveAt > 10_000) save()
          alive()
        }
        delay(500)
      }
    }
    scope.launch { while (isActive) { if (file != null) draw(false); delay(if (file != null && playing) 80 else 250) } }
  }

  // ---- Watching over the server ----
  private var stoodAt = -1L; private var filled = -1L
  /** Twice a second: a video that says it plays and stands, or waits long for data that does not come, is begun again from the same place. */
  private fun alive() {
    if (!near && playing && dur > 0 && !live && dur - pos < maxOf(150_000L, dur / 12)) { near = true; onNear() }
    if (phase == Phase.Failed || link == null || shownAt == 0L || !exo.playWhenReady || live) { still = 0; return }
    val b = exo.bufferedPosition
    still = if (pos == stoodAt && b == filled && (playing || exo.playbackState == Player.STATE_BUFFERING)) still + 1 else 0
    stoodAt = pos; filled = b
    if (still < (if (playing) 16 else 40)) return
    still = 0
    if (playing && begun++ < 3) start(link!!, pos) else renew()
  }
  private val silent get() = exo.totalBufferedDuration == 0L && exo.currentTracks.isEmpty
  /** A server that neither plays nor says why gives its place to the next one; the only one is asked for a new link once. */
  private fun watch(l: ExtractorLink) {
    guard?.cancel()
    guard = scope.launch {
      delay(9_000L * patience)
      if (link === l && silent && !byHand) { if (links.any { it.url != l.url && it.url !in dead }) next() else renew(); return@launch }
      delay((if (byHand) 36_000L else 16_000L) * patience)
      if (link === l && phase != Phase.Playing) next()
    }
  }
  /** Links live for minutes only: the same server is asked for a new one, and the video goes on where it was. */
  private fun renew() {
    val l = link ?: return next(); val e = ep ?: return next(); val k = "${l.server} ${l.quality}"
    if (renewing?.isActive == true) return
    if (!renewed.add(k)) { next(); return }
    guard?.cancel(); phase = Phase.Loading; val at = pos; exo.stop()
    renewing = scope.launch {
      val got = kotlinx.coroutines.CompletableDeferred<ExtractorLink?>(); val same = ArrayList<ExtractorLink>()
      val ask = launch {
        try { ask(e, {}, { x -> if (x.server == l.server) { same += x; if (x.quality == l.quality) got.complete(x) } }) } catch (x: CancellationException) { throw x } catch (_: Exception) {}
        delay(100); got.complete(same.maxByOrNull { it.quality })
      }
      val n = kotlinx.coroutines.withTimeoutOrNull(25_000) { got.await() }; ask.cancel()
      if (link !== l) return@launch
      if (n == null) next() else { val i = links.indexOfFirst { it.url == l.url }; if (i >= 0) links[i] = n else links += n; start(n, at) }
      // Half an hour later the link may have grown old again.
      delay(30 * 60_000L); renewed -= k
    }
  }
  /** An advert or a clip where the episode should be is left before it shows. */
  private fun decoy(): Boolean {
    val l = link ?: return false; val e = ep ?: return false
    if (byHand || shownAt > 0 && worked || exo.isCurrentMediaItemLive || !Decoys.short(exo.duration.coerceAtLeast(0), e.minutes ?: minutes, e.season == 0)) return false
    Errors.note("${api.name} · ${l.name}", java.io.IOException("${exo.duration / 1000} s")); exo.stop(); pos = first; next(); return true
  }
  private var first = 0L

  /** The links of an episode, asked for while the one before it ends. */
  private class Ahead(val data: String, val links: List<ExtractorLink>, val subs: List<SubtitleFile>, val at: Long)
  private var ahead: Ahead? = null
  private var readying: Job? = null
  fun prepare(e: Ep) {
    if (ahead?.data == e.data || readying?.isActive == true) return
    readying = scope.launch {
      val l = ArrayList<ExtractorLink>(); val s = ArrayList<SubtitleFile>()
      try { ask(e, { s += it }, { l += it }) } catch (x: CancellationException) { throw x } catch (_: Exception) {}
      delay(100); if (l.isNotEmpty()) ahead = Ahead(e.data, l, s, System.currentTimeMillis())
    }
  }
  /** Asks the source for an episode's links; every answer arrives on the main thread. */
  private suspend fun ask(e: Ep, onSub: (SubtitleFile) -> Unit, onLink: (ExtractorLink) -> Unit) = Ask.safe(api.loadLinksTimeoutMs ?: 120_000) {
    api.loadLinks(e.data, false, { s -> scope.launch(Dispatchers.Main) { onSub(s) } },
      { l -> scope.launch(Dispatchers.Main) { if (l.type != ExtractorLinkType.TORRENT && l.type != ExtractorLinkType.MAGNET && l.url.isNotBlank() && !Decoys.link(l.url, l.name)) onLink(l) } })
  }

  // ---- Subtitle layer: files are read by the app and drawn over the video, so choosing one never stops it. ----
  private var step = Int.MIN_VALUE
  private fun draw(force: Boolean) {
    val f = file
    val now = if (f != null) {
      val us = (exo.currentPosition - shift).coerceAtLeast(0) * 1000; val i = f.step(us)
      if (i == step && !force) return
      step = i
      f.at(us)
    } else inside
    cues = Subs.tidy(now)
  }
  private fun read(s: SubtitleFile?) {
    reading?.cancel(); file = null; step = Int.MIN_VALUE; cues = emptyList()
    if (s == null) { draw(true); return }
    reading = scope.launch {
      try { val f = Subs.load(s.url, s.headers.orEmpty(), isArabic(s)); if (sub === s) { file = f; draw(true) } }
      catch (e: CancellationException) { throw e }
      catch (_: Exception) { if (sub === s) { lost += s.url; sub = null; if (picked) CommonActivity.showToast(L.badSub) else autoSub() } }
    }
  }
  private val lost = HashSet<String>()
  fun shiftBy(ms: Long) { shift = if (ms == 0L) 0 else (shift + ms).coerceIn(-60_000, 60_000); draw(true) }


  private fun tracks(t: Tracks, type: Int) = t.groups.filter { it.type == type }.flatMap { g ->
    (0 until g.length).filter { g.isTrackSupported(it) }.map { i -> g.getTrackFormat(i).let { f -> Track(f.label ?: f.language ?: "${i + 1}", f.language, g.isTrackSelected(i), g, i) } }
  }

  fun open(e: Ep, label: String, from: Long) {
    save(); find?.cancel()
    exo.stop(); exo.clearMediaItems()
    links.clear(); subs.clear(); dead.clear(); link = null; sub = null; read(null); lost.clear(); skip?.cancel(); aim = null; shift = 0; picked = false; retried = null; gone = false; worked = false
    guard?.cancel(); renewing?.cancel(); renewed.clear(); near = false; byHand = false; shownAt = 0; still = 0; begun = 0; first = from
    ep = e; this.label = label; pos = from; time = from; dur = 0; phase = Phase.Finding; ++turn
    readying?.cancel()
    val had = ahead?.takeIf { it.data == e.data && System.currentTimeMillis() - it.at < 8 * 60_000 }; ahead = null
    if (had != null) { links += had.links.distinctBy { it.url }; subs += had.subs.distinctBy { it.url }; hurried = true; best()?.let { start(it, from) }; autoSub() } else { hurried = false; seek(e) }
  }
  /** The links came from [Ahead]; if none of them plays the source is asked again. */
  private var hurried = false
  private fun seek(e: Ep) {
    searching = true; val mine = ++turn
    // A source that stays silent gives its place to another one known to have the work.
    scope.launch { delay(25_000); if (mine == turn && searching && links.isEmpty() && !gone && onStuck(true)) { gone = true; find?.cancel(); used(-1) } }
    find = scope.launch {
      val got = launch { // The first link starts almost at once; the short wait only lets a better one arrive with it.
        while (links.isEmpty()) delay(50)
        delay(600)
        // The server of the episode before is waited for a little longer.
        var n = 0; while (searching && server != null && links.none { it.server == server } && n++ < 30) delay(100)
        if (link == null) best()?.let { start(it, pos) }
      }
      try { ask(e, { s -> if (isCurrent(e) && subs.none { it.url == s.url }) { subs += s; autoSub() } }, { l -> if (isCurrent(e) && links.none { it.url == l.url }) links += l }) }
      catch (x: CancellationException) { throw x } catch (_: Exception) {}
      delay(100)
      searching = false
      if (links.isEmpty()) { got.cancel(); stuck(Phase.NoLinks) } else if (link == null || phase == Phase.Failed) best()?.let { start(it, pos) }
    }
  }
  /** Headphones, watches and the small window learn what plays and may stop it. */
  private fun tell() = keys.tell(item.title, label, exo.playWhenReady && exo.playbackState != Player.STATE_IDLE, if (live) -1 else exo.currentPosition, exo.duration.coerceAtLeast(0), speed)
  private fun isCurrent(e: Ep) = ep === e

  private fun best() = links.filter { it.url !in dead }.let { l -> l.filter { it.server == server }.ifEmpty { l } }.let { l -> val top = Prefs.quality; (if (top > 0) l.filter { it.quality in 1..top } else l).maxByOrNull { it.quality } ?: l.minByOrNull { it.quality } }
  fun isDead(l: ExtractorLink) = l.url in dead
  /** For the list on screen: best first, the ones that failed last. */
  val ordered get() = links.sortedWith(compareBy<ExtractorLink> { it.url in dead }.thenByDescending { it.quality })

  fun pick(l: ExtractorLink) { dead -= l.url; renewing?.cancel(); server = l.server; byHand = true; start(l, pos) }

  private fun next() {
    guard?.cancel(); byHand = false
    link?.let { if (it.url !in dead) dead += it.url }
    val n = best()
    if (n != null) start(n, pos) else if (searching) { phase = Phase.Finding; link = null; waitMore() } else if (hurried) { hurried = false; link = null; links.clear(); dead.clear(); phase = Phase.Finding; ep?.let { seek(it) } } else stuck(Phase.Failed)
  }
  private fun waitMore() { scope.launch { while (searching && best() == null) delay(200); if (link == null) best()?.let { start(it, pos) } ?: stuck(Phase.Failed) } }
  /** Nothing plays here: the page may take the episode to another source; otherwise say so. */
  private fun stuck(p: Phase) { if (!gone) { gone = true; if (!worked) used(-1); if (onStuck(false)) return }; phase = p }
  /** Sources that play come first next time. */
  private fun used(d: Int) { val k = "use:" + api.name; Prefs.put(k, ((Prefs.str(k)?.toIntOrNull() ?: 0) + d).coerceIn(-5, 500).toString()) }

  private fun start(l: ExtractorLink, at: Long) {
    link = l; phase = Phase.Loading; shownAt = 0; still = 0; watch(l)
    try {
      val src = source(l)
      if (at > 0) exo.setMediaSource(src, at) else exo.setMediaSource(src)
      exo.prepare(); exo.playWhenReady = true
    } catch (_: Exception) { next() }
  }

  private fun source(l: ExtractorLink): MediaSource {
    val heads = l.getAllHeaders()
    val agent = heads.entries.firstOrNull { it.key.equals("user-agent", true) }?.value ?: USER_AGENT
    val client = videoClient.newBuilder().apply { api.getVideoInterceptor(l)?.let { addInterceptor(it) } }.build()
    val net = OkHttpDataSource.Factory(client).setUserAgent(agent).setDefaultRequestProperties(heads.filterKeys { !it.equals("user-agent", true) })
    val data = DefaultDataSource.Factory(ctx, net)
    val factory = DefaultMediaSourceFactory(data)
    (l as? DrmExtractorLink)?.let { d -> drm(d, net)?.let { m -> factory.setDrmSessionManagerProvider { m } } }
    val media = MediaItem.Builder().setUri(l.url).setMimeType(when (l.type) { ExtractorLinkType.M3U8 -> MimeTypes.APPLICATION_M3U8; ExtractorLinkType.DASH -> MimeTypes.APPLICATION_MPD; else -> null })
    val main = factory.createMediaSource(media.build())
    val extra = l.audioTracks.map { a -> DefaultMediaSourceFactory(OkHttpDataSource.Factory(client).setUserAgent(agent).setDefaultRequestProperties(a.headers ?: heads)).createMediaSource(MediaItem.fromUri(a.url)) }
    exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, sub != null || (if (picked) !textOn else !wantsSubs())).setPreferredTextLanguage(Prefs.subLang.takeIf { it != "off" } ?: "ar").build()
    return if (extra.isEmpty()) main else MergingMediaSource(true, main, *extra.toTypedArray())
  }

  private fun drm(d: DrmExtractorLink, net: OkHttpDataSource.Factory): DrmSessionManager? {
    val id: UUID = d.uuid.toJavaUuid()
    val kid = d.kid; val key = d.key
    val call = when {
      kid != null && key != null -> LocalMediaDrmCallback("""{"keys":[{"kty":"${d.kty ?: "oct"}","k":"$key","kid":"$kid"}],"type":"temporary"}""".toByteArray())
      d.licenseUrl != null -> HttpMediaDrmCallback(d.licenseUrl, net).apply { d.keyRequestParameters.forEach { (k, v) -> setKeyRequestProperty(k, v) } }
      else -> return null
    }
    return DefaultDrmSessionManager.Builder().setUuidAndExoMediaDrmProvider(if (kid != null && key != null) C.CLEARKEY_UUID else id, FrameworkMediaDrm.DEFAULT_PROVIDER).setMultiSession(true).build(call)
  }

  // ---- Subtitles: Arabic first; an Arabic source starts without them unless turned on there before. ----
  private fun wantsSubs() = if (Prefs.subLang == "off") Prefs.str(subKey) == "on" else when (Prefs.str(subKey)) { "on" -> true; "off" -> false; else -> !api.lang.startsWith(Prefs.subLang) }
  fun isArabic(s: SubtitleFile) = s.langTag?.startsWith("ar") == true || s.lang.trim().lowercase().let { it.startsWith("ar") && !it.startsWith("arm") || it.contains("arabic") || it.contains("عرب") }
  /** In the language chosen in the settings. */
  fun wanted(s: SubtitleFile) = when (val l = Prefs.subLang) { "ar", "off" -> isArabic(s); else -> s.langTag?.startsWith(l) == true || s.lang.trim().lowercase().let { n -> n.startsWith(l) || (if (l == "fr") listOf("fran", "fren", "فرنس") else listOf("engl", "angl", "إنج", "انج")).any { it in n } } }
  private fun autoSub() {
    if (picked || sub != null || !wantsSubs()) return
    val s = subs.firstOrNull { wanted(it) && it.url !in lost } ?: return
    sub = s; read(s)
    exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
  }
  fun pickSub(s: SubtitleFile?) {
    picked = true; Prefs.put(subKey, if (s == null) "off" else "on")
    exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
    if (sub !== s) { sub = s; shift = 0; read(s) }
  }
  fun pickText(t: Track) {
    picked = true; sub = null; read(null); Prefs.put(subKey, "on")
    exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).setOverrideForType(TrackSelectionOverride(t.group.mediaTrackGroup, t.index)).build()
  }
  val textOn get() = sub != null || !exo.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
  fun pickAudio(t: Track) { exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon().setOverrideForType(TrackSelectionOverride(t.group.mediaTrackGroup, t.index)).build() }

  fun toggle() { if (exo.playbackState == Player.STATE_ENDED) { exo.seekTo(0); exo.play() } else if (exo.playWhenReady) exo.pause() else exo.play() }
  fun pause() { exo.pause(); save() }
  /** One step of a skip. Holding the key only moves the mark; the video follows when it is let go. */
  fun nudge(s: Int) {
    val end = exo.duration.takeIf { it > 0 } ?: return
    val to = ((aim ?: exo.currentPosition) + s * 1000L).coerceIn(0, end); aim = to
    skip?.cancel(); skip = scope.launch { delay(350); seekTo(to); aim = null }
  }
  fun seekTo(ms: Long) { val end = exo.duration.takeIf { it > 0 } ?: Long.MAX_VALUE; val p = ms.coerceIn(0, end); exo.seekTo(p); pos = p; time = p; tell() }
  fun rate(v: Float) { speed = v; exo.playbackParameters = PlaybackParameters(v) }

  fun save() {
    val e = ep ?: return
    if (live || dur <= 0 || pos < 5_000) return
    saveAt = System.currentTimeMillis()
    val w = Watch(item, e.key, label, pos, dur, saveAt)
    val done = w.part > 0.93f && onLast()
    Device.scope.launch(Device.work) { Db.saveWatch(w); if (done) Db.setDone(item) }
  }
  internal companion object { /** The tests' clock runs ahead of the network. */ var patience = 1 }
  fun close() { gone = true; guard?.cancel(); renewing?.cancel(); readying?.cancel(); save(); find?.cancel(); reading?.cancel(); keys.close(); exo.release() }

}
