package app.kagem.engine

import app.kagem.BuildConfig
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.kagem.core.Db
import app.kagem.core.Device
import app.kagem.core.Errors
import app.kagem.core.Prefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.IOException

/** The extensions a new user begins with (a list and its order). They come from the net at the first start, go on in the background, and what is left is fetched at the next start. */
object Starter {
  // Both come from private.properties at build time; without it nothing is suggested and the user picks from the store.
  internal var repos = BuildConfig.STARTER_REPOS.split('|').map { it.trim() }.filter { it.startsWith("http") }.map { Db.Repo(it.substringBefore(' '), it.substringAfter(' ').trim()) }
  /** Which repository (0, 1…), then the extension's own name. */
  private val all = BuildConfig.STARTER_LIST.split('|').filter { ':' in it }.map { it.substringBefore(':').toInt() to it.substringAfter(':') }
  val total get() = all.size

  var running by mutableStateOf(false); private set
  /** The net cannot be reached; it goes on by itself when it is back. */
  var offline by mutableStateOf(false); private set
  /** Dealt with so far, and how many of them could not be installed. */
  var done by mutableStateOf(0); private set
  var missed by mutableStateOf(0); private set
  /** The newest first, for the first steps' page. */
  var recent by mutableStateOf<List<Listed>>(emptyList()); private set
  var now by mutableStateOf<Listed?>(null); private set
  private var job: Job? = null

  fun resume() { if (Prefs.str("starter") == "run") begin(false) }
  /** [anew] = asked for again: everything on the list is looked at once more. */
  @Synchronized fun begin(anew: Boolean = false) {
    if (all.isEmpty()) return
    if (job?.isActive == true) { if (!offline) return; job?.cancel() }
    if (anew) Prefs.put("starterGot", null)
    Prefs.put("starter", "run"); running = true
    job = Device.scope.launch(Device.ask) { work() }
  }

  private fun lost(e: Throwable) = generateSequence(e) { it.cause }.take(6).any { it is java.net.UnknownHostException || it is java.net.SocketException || it is java.net.SocketTimeoutException || it is javax.net.ssl.SSLException || it is java.io.InterruptedIOException }

  private suspend fun work() {
    val got = LinkedHashSet(Prefs.str("starterGot").orEmpty().split('|').filter { it.isNotEmpty() })
    done = got.size; missed = 0; offline = false; recent = emptyList()
    val tries = HashMap<String, Int>(); var pause = 5_000L
    while (!Engine.ready) delay(50)
    Db.repos().map { it.url }.let { have -> repos.forEach { if (it.url !in have) Db.addRepo(it) } }
    fun mark(id: String, ok: Boolean) { got += id; done = got.size; if (!ok) missed++; Prefs.put("starterGot", got.joinToString("|")) }
    /** False when it should be tried again later. */
    fun failed(id: String, e: Throwable): Boolean { if (lost(e)) return false; val n = (tries[id] ?: 0) + 1; tries[id] = n; if (n < 3) return false; Errors.note(id, e); return true }
    while (true) {
      var net = true
      val lists = coroutineScope { repos.map { r -> async { try { Engine.list(r).associateBy { it.id } } catch (e: CancellationException) { throw e } catch (e: Exception) { if (lost(e)) net = false; if (failed(r.url, e)) emptyMap<String, Listed>() else null } } }.awaitAll() }
      offline = lists.all { it == null } && !net
      var fresh = 0
      for ((i, x) in all.withIndex()) {
        val (r, id) = x; if (id in got) continue
        val l = (lists[r] ?: continue)[id]
        if (Db.exts().any { it.id == id }) { Db.place(id, i); mark(id, true); continue }
        if (l == null) { mark(id, false); continue }
        now = l
        try {
          if (app.kagem.core.Prefs.setup) Engine.quiet()
          Engine.install(l, i, true); mark(id, true); recent = (listOf(l) + recent).take(4); offline = false
          if (++fresh % 6 == 0) Engine.publish()
        } catch (e: CancellationException) { throw e } catch (e: Exception) { if (failed(id, e)) mark(id, false) else if (lost(e)) { offline = true; break } }
      }
      now = null; Engine.publish()
      if (got.size >= all.size) break
      delay(pause); pause = (pause * 2).coerceAtMost(300_000L)
    }
    Prefs.put("starter", "done"); Prefs.put("extAt", System.currentTimeMillis().toString()); offline = false; running = false
  }
}

/** CloudStream's public list of repositories, for other languages. */
object World {
  internal var index = "https://raw.githubusercontent.com/recloudstream/cs-repos/master/repos-db.json"
  data class Head(val repo: Db.Repo, val icon: String)
  private var kept: List<Head> = emptyList()

  /** Every repository that answers, in the list's own order. */
  suspend fun repos(): List<Head> {
    if (kept.isNotEmpty()) return kept
    val a = org.json.JSONArray(Engine.text(index)); val gate = kotlinx.coroutines.sync.Semaphore(6); val own = Starter.repos.map { it.url }
    val urls = List(a.length()) { a.optJSONObject(it)?.optString("url") ?: a.optString(it) }.filter { it.startsWith("https://") && it !in own }.distinct()
    val r = coroutineScope { urls.map { u -> async { gate.acquire(); try { val o = org.json.JSONObject(kotlinx.coroutines.withTimeout(20_000) { Engine.text(u) }); Head(Db.Repo(u, o.optString("name").ifBlank { u }), if (o.isNull("iconUrl")) "" else o.optString("iconUrl")) } catch (e: Exception) { kotlinx.coroutines.currentCoroutineContext().let { c -> c[Job]?.let { if (it.isCancelled) throw e } }; null } finally { gate.release() } } }.awaitAll().filterNotNull() }
    if (r.isEmpty() && urls.isNotEmpty()) throw IOException("0/${urls.size}")
    kept = r; return r
  }
}
