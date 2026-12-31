package app.kagem.play

import android.text.SpannableStringBuilder
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.text.Cue
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.Subtitle
import app.kagem.core.Device
import com.lagradost.cloudstream3.USER_AGENT
import com.lagradost.cloudstream3.app
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

/** A subtitle file read into memory: it is drawn by the app, so changing it never touches the video. */
class SubText(private val s: Subtitle) {
  /** Changes only when the text on screen changes. */
  fun step(us: Long) = s.getNextEventTimeIndex(us)
  fun at(us: Long): List<Cue> = s.getCues(us)
  /** The next texts after [us], for translating them before they are needed. */
  fun ahead(us: Long, n: Int): List<String> {
    val i = s.getNextEventTimeIndex(us); if (i < 0) return emptyList()
    return (i until minOf(i + n, s.eventTimeCount)).flatMap { s.getCues(s.getEventTime(it)) }.mapNotNull { it.text?.toString() }.distinct()
  }
}

object Subs {
  private const val MAX = 8 * 1024 * 1024
  private val good = Regex("\\.(srt|ass|ssa|vtt|ttml|xml)$", RegexOption.IGNORE_CASE)

  suspend fun load(url: String, headers: Map<String, String>, arabic: Boolean): SubText = withContext(Device.work) {
    val raw = if (url.startsWith("http")) {
      val q = Request.Builder().url(url).header("User-Agent", USER_AGENT).apply { headers.forEach { (k, v) -> header(k, v) } }.build()
      app.baseClient.newCall(q).execute().use { r -> if (!r.isSuccessful) throw IOException("${r.code}"); r.body.source().let { it.request(MAX.toLong()); it.buffer.readByteArray(minOf(it.buffer.size, MAX.toLong())) } }
    } else java.io.File(url.removePrefix("file://")).readBytes()
    read(raw, arabic)
  }

  fun read(raw: ByteArray, arabic: Boolean): SubText {
    val text = decode(unpack(raw), arabic).trimStart('\uFEFF', ' ', '\n', '\r')
    val mime = when {
      text.startsWith("WEBVTT") -> MimeTypes.TEXT_VTT
      text.contains("[Script Info]", true) || text.contains("\nDialogue:") -> MimeTypes.TEXT_SSA
      text.startsWith("<") -> MimeTypes.APPLICATION_TTML
      text.contains("-->") -> MimeTypes.APPLICATION_SUBRIP
      else -> throw IOException("not a subtitle")
    }
    val b = text.toByteArray()
    return SubText(DefaultSubtitleParserFactory().create(Format.Builder().setSampleMimeType(mime).build()).parseToLegacySubtitle(b, 0, b.size)).also { if (it.ahead(-1, 1).isEmpty() && it.step(-1) < 0) throw IOException("empty") }
  }

  private fun unpack(b: ByteArray): ByteArray = when {
    b.size > 2 && b[0] == 0x1f.toByte() && b[1] == 0x8b.toByte() -> GZIPInputStream(b.inputStream()).use { it.readBytes() }
    b.size > 4 && b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte() -> ZipInputStream(b.inputStream()).use { z -> generateSequence { z.nextEntry }.firstOrNull { good.containsMatchIn(it.name) }?.let { z.readBytes() } } ?: b
    else -> b
  }

  /** Old Arabic files are often not UTF-8. */
  private fun decode(b: ByteArray, arabic: Boolean): String {
    if (b.size > 1 && (b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte() || b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte())) return String(b, Charsets.UTF_16)
    return try { Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b)).toString() }
    catch (_: java.nio.charset.CharacterCodingException) {
      val a = String(b, Charset.forName("windows-1256"))
      if (arabic || a.count { it in 'ء'..'ي' } * 10 > a.count { it.code > 127 } * 6) a else String(b, Charset.forName("windows-1252"))
    }
  }

  /** Ordinary lines all sit on one floor, which rises when the controls or a sheet open; signs placed elsewhere stay put. */
  private fun low(c: Cue): Cue = if (c.text == null || c.verticalType != Cue.TYPE_UNSET || c.line == Cue.DIMEN_UNSET || !(if (c.lineType == Cue.LINE_TYPE_NUMBER) c.line < 0 else c.line >= 0.7f)) c
    else c.buildUpon().setLine(Cue.DIMEN_UNSET, Cue.TYPE_UNSET).setLineAnchor(Cue.TYPE_UNSET).build()

  private val ltr = Regex("[ء-ي]")
  /** Keeps a full stop or a dash on the right side of an Arabic line, even when the line opens with a Latin word. */
  fun tidy(l: List<Cue>): List<Cue> = l.map(::low).map { c ->
    val t = c.text ?: return@map c
    if (!ltr.containsMatchIn(t)) return@map c
    val s = SpannableStringBuilder(t); var i = s.length
    while (i > 0) { i = s.lastIndexOf('\n', i - 1); s.insert(i + 1, "\u200F"); if (i < 0) break }
    c.buildUpon().setText(s).build()
  }
}
