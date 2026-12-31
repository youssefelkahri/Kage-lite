package app.kagem.engine

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import app.kagem.BuildConfig
import app.kagem.core.Device
import app.kagem.core.Errors
import app.kagem.core.Prefs
import app.kagem.ui.L
import com.lagradost.cloudstream3.CloudStreamApp
import com.lagradost.cloudstream3.CommonActivity
import com.lagradost.cloudstream3.app
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** A newer version of the app, taken from the releases of its own GitHub page and put on by Android itself. Only a file signed with this app's own key is handed over. */
object Update {
  class News(val version: String, val url: String, val size: Long, val sha: String, private val all: List<String>) {
    /** The points of the release in the user's letters: Arabic ones for Arabic, the others for the rest. */
    val notes get() = notes(L.code == "ar")
    fun notes(arabic: Boolean) = all.filter { it.any { c -> c in '\u0600'..'\u06FF' } == arabic }.take(4)
  }
  enum class Step { None, Looking, There, Loading, Ready, Installing, Failed }

  /** Where the newest release is told; empty = this build does not look for one. */
  internal var place = BuildConfig.UPDATES.ifEmpty { BuildConfig.GITHUB.substringAfter("github.com/", "").trim('/').let { if (it.isEmpty()) "" else "https://api.github.com/repos/$it/releases/latest" } }
  var step by mutableStateOf(Step.None); private set
  var news by mutableStateOf<News?>(null); private set
  var part by mutableFloatStateOf(0f); private set
  /** The notice is up: by itself over the home page, or because the user asked for it. */
  var shown by mutableStateOf(false); private set
  var asked by mutableStateOf(false); private set
  private var at = 0L; private var job: Job? = null
  private val c get() = CloudStreamApp.context!!
  private val file get() = File(File(c.cacheDir, "update").apply { mkdirs() }, "KageLite.apk")

  /** Asked at every start, and again when the app comes back after half a day: a TV keeps it alive for days. */
  fun peek() {
    val now = SystemClock.elapsedRealtime(); if (place.isEmpty() || step == Step.Looking || step == Step.Loading || step == Step.Installing || at != 0L && now - at < 12 * 3_600_000L) return
    at = now; look(false)
  }
  /** The user asks himself: whatever he put off counts again. */
  fun ask() { if (step == Step.Looking) return; if (step == Step.There || step == Step.Ready || step == Step.Failed || step == Step.Loading || step == Step.Installing) { asked = true; shown = true } else look(true) }

  private fun look(byHand: Boolean) {
    val before = step; step = Step.Looking
    Device.scope.launch(Dispatchers.Main) {
      try {
        val n = withContext(Dispatchers.IO) { runCatching { file.delete() }; read(place) }
        news = n; step = if (n == null) Step.None else Step.There
        if (n == null) { if (byHand) CommonActivity.showToast(L.newest, 0) } else if (byHand || Prefs.later != "${n.version}@${day()}") { asked = byHand; shown = true }
      } catch (e: CancellationException) { throw e } catch (e: Exception) { step = before; if (byHand) CommonActivity.showToast(L.noNet, 0) }
    }
  }
  private fun day() = System.currentTimeMillis() / 86_400_000L
  /** Put off until tomorrow. */
  fun later() { news?.let { Prefs.later = "${it.version}@${day()}" }; job?.cancel(); job = null; if (step == Step.Loading || step == Step.Failed) step = Step.There; shown = false; asked = false }

  private fun read(u: String): News? {
    app.baseClient.newBuilder().cache(null).build().newCall(okhttp3.Request.Builder().url(u).header("Accept", "application/vnd.github+json").header("User-Agent", "Kage-Lite").build()).execute().use { r ->
      if (r.code == 404) return null // Nothing was released yet.
      if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
      return parse(r.body.string())
    }
  }
  /** Null when the release is not newer than this version, or brings no app file. */
  internal fun parse(s: String, mine: String = BuildConfig.VERSION_NAME): News? {
    val j = JSONObject(s); val v = j.optString("tag_name").trim().removePrefix("v"); if (j.optBoolean("draft") || j.optBoolean("prerelease") || !newer(v, mine)) return null
    val all = j.optJSONArray("assets") ?: return null
    val f = List(all.length()) { all.getJSONObject(it) }.firstOrNull { it.optString("name").endsWith(".apk", true) && it.optString("state", "uploaded") == "uploaded" } ?: return null
    val notes = j.optString("body").lines().map { it.trim() }.filter { it.startsWith("- ") || it.startsWith("* ") }.map { it.drop(2).replace(Regex("""\[([^]]*)]\([^)]*\)"""), "$1").replace(Regex("[*`_]{1,2}|<[^>]+>"), "").trim() }
      .filter { it.isNotEmpty() }
    return News(v, f.getString("browser_download_url"), f.optLong("size"), f.optString("digest").substringAfter("sha256:", ""), notes)
  }
  internal fun newer(a: String, b: String): Boolean {
    fun p(s: String) = s.split('.', '-').map { it.toIntOrNull() ?: 0 }
    val x = p(a); val y = p(b); if (a.firstOrNull()?.isDigit() != true) return false
    for (i in 0 until maxOf(x.size, y.size)) { val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }; if (d != 0) return d > 0 }
    return false
  }

  fun get() {
    val n = news ?: return; if (step == Step.Loading || step == Step.Installing) return; if (step == Step.Ready) { install(); return }
    step = Step.Loading; part = 0f
    job = Device.scope.launch(Dispatchers.Main) {
      try {
        withContext(Dispatchers.IO) {
          val sum = MessageDigest.getInstance("SHA-256")
          app.baseClient.newBuilder().cache(null).build().newCall(okhttp3.Request.Builder().url(n.url).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            val all = r.body.contentLength().takeIf { it > 0 } ?: n.size; var got = 0L; val b = ByteArray(1 shl 16)
            r.body.byteStream().use { i -> file.outputStream().use { o ->
              while (true) { ensureActive(); val k = i.read(b); if (k < 0) break; o.write(b, 0, k); sum.update(b, 0, k); got += k; if (all > 0) { val p = (got * 100 / all).toInt() / 100f; if (p != part) part = p } }
            } }
          }
          if (n.sha.isNotEmpty() && !hex(sum.digest()).equals(n.sha, true)) throw IOException("the file is not whole")
          wrong(file)?.let { throw IOException(it) }
        }
        install()
      } catch (e: CancellationException) { throw e } catch (e: Exception) { Errors.note("update", e); step = Step.Failed }
    }
  }

  private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
  @Suppress("DEPRECATION") private val flags get() = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
  @Suppress("DEPRECATION") private fun keys(p: PackageInfo) = (if (Build.VERSION.SDK_INT >= 28) p.signingInfo?.apkContentsSigners else p.signatures).orEmpty().map { hex(MessageDigest.getInstance("SHA-256").digest(it.toByteArray())) }.toSet()
  /** What is wrong with [f], or null: it must be this very app, newer, and signed with the same key. */
  internal fun wrong(f: File): String? {
    val pm = c.packageManager; val x = pm.getPackageArchiveInfo(f.path, flags) ?: return "not an app"
    if (x.packageName != c.packageName) return "another app: ${x.packageName}"
    @Suppress("DEPRECATION") val code = if (Build.VERSION.SDK_INT >= 28) x.longVersionCode else x.versionCode.toLong()
    if (code <= BuildConfig.VERSION_CODE) return "not newer: $code"
    val mine = keys(pm.getPackageInfo(c.packageName, flags)); return if (mine.isEmpty() || keys(x) != mine) "signed with another key" else null
  }

  private var ear: BroadcastReceiver? = null; @Volatile private var session = -1
  /** Android asks the user itself, and the first time also whether this app may install. */
  private fun install() {
    val say = "${c.packageName}.INSTALL"; step = Step.Installing
    Device.scope.launch(Dispatchers.Main) {
      try {
        ear?.let { runCatching { c.unregisterReceiver(it) } }
        ear = object : BroadcastReceiver() { override fun onReceive(x: Context, i: Intent) = heard(i) }.also { ContextCompat.registerReceiver(c, it, IntentFilter(say), ContextCompat.RECEIVER_NOT_EXPORTED) }
        withContext(Dispatchers.IO) {
          val box = c.packageManager.packageInstaller; box.mySessions.forEach { runCatching { box.abandonSession(it.sessionId) } }
          val id = box.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setAppPackageName(c.packageName) }); session = id
          box.openSession(id).use { s ->
            s.openWrite("app", 0, file.length()).use { o -> file.inputStream().use { it.copyTo(o) }; s.fsync(o) }
            s.commit(PendingIntent.getBroadcast(c, id, Intent(say).setPackage(c.packageName), if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0).intentSender)
          }
        }
        // Android says nothing when its question is left unanswered: after a while it can be asked again.
        val mine = ear; kotlinx.coroutines.delay(120_000); if (ear === mine && step == Step.Installing) step = Step.Ready
      } catch (e: CancellationException) { throw e } catch (e: Exception) { Errors.note("update", e); step = Step.Failed }
    }
  }
  private fun heard(i: Intent) {
    if (i.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1) != session) return // The last word of one that was withdrawn.
    when (val s = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -99)) {
      PackageInstaller.STATUS_PENDING_USER_ACTION -> { @Suppress("DEPRECATION") val ask = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        // On the app's own pile: in a pile of its own Android would bring back an older question, already withdrawn.
        runCatching { val a = CommonActivity.activity; if (a != null) a.startActivity(ask!!) else c.startActivity(ask!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)) }.onFailure { Errors.note("update", it); step = Step.Failed } }
      PackageInstaller.STATUS_SUCCESS -> {}
      PackageInstaller.STATUS_FAILURE_ABORTED -> step = Step.Ready // The user said no, or went to allow it: the file waits.
      else -> { Errors.note("update", IOException("$s ${i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")); step = Step.Failed }
    }
  }
}
