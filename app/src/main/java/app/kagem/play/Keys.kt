package app.kagem.play

import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState

/** Android's own media session: headphone buttons, a watch and the small window control the video through it. */
class Keys(ctx: Context, onPlay: () -> Unit, onPause: () -> Unit, onSeek: (Long) -> Unit, onNext: () -> Unit) {
  private val s = runCatching {
    MediaSession(ctx, "Kage Lite").apply {
      setCallback(object : MediaSession.Callback() {
        override fun onPlay() = onPlay()
        override fun onPause() = onPause()
        override fun onStop() = onPause()
        override fun onSeekTo(p: Long) = onSeek(p)
        override fun onSkipToNext() = onNext()
      })
    }
  }.getOrNull()
  private var said = ""

  /** [pos] below zero is a live stream, which cannot be moved. */
  fun tell(title: String, note: String, on: Boolean, pos: Long, dur: Long, speed: Float) {
    val s = s ?: return
    val what = "$title|$note|$dur"
    if (what != said) { said = what; s.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, title).putString(MediaMetadata.METADATA_KEY_ARTIST, note).putLong(MediaMetadata.METADATA_KEY_DURATION, if (pos < 0) -1 else dur).build()) }
    s.setPlaybackState(PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or if (pos < 0) 0L else PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_SKIP_TO_NEXT)
      .setState(if (on) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, if (pos < 0) PlaybackState.PLAYBACK_POSITION_UNKNOWN else pos, if (on) speed else 0f).build())
    if (on) s.isActive = true
  }
  fun close() { s?.isActive = false; s?.release() }
}
