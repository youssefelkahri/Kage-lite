package app.kagem.engine

import app.kagem.ui.Nav
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import app.kagem.core.Errors
import android.content.Context
import android.content.res.AssetManager
import android.content.res.Resources
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.kagem.core.Db
import app.kagem.core.Device
import app.kagem.core.Prefs
import app.kagem.live.Live
import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainActivity
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.plugins.BasePlugin
import com.lagradost.cloudstream3.plugins.Plugin
import com.lagradost.cloudstream3.utils.extractorApis
import dalvik.system.PathClassLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** One extension as its repository lists it. */
data class Listed(val id: String, val name: String, val url: String, val version: Int, val status: Int, val about: String, val lang: String, val types: List<String>, val hash: String?, val repo: String, val icon: String = "") {
  /** Music, books and comics have no place in this app. */
  val fits get() = types.isEmpty() || types.any { t -> UNWANTED.none { it.equals(t, true) } }
  /** What it is for: "films", "anime", "asian", "live". */
  val kinds: Set<String> get() = types.mapNotNullTo(HashSet()) { when (it.lowercase()) { "movie", "tvseries", "cartoon", "documentary" -> "films"; "anime", "animemovie", "ova" -> "anime"; "asiandrama" -> "asian"; "live" -> "live"; else -> null } }
  val adult get() = types.any { it.equals("NSFW", true) }
  private companion object { val UNWANTED = listOf("Music", "AudioBook", "Audio", "Podcast", "CustomMedia", "Manga", "Novel", "Book") }
}

/** Installs, loads and lists CloudStream extensions. */
object Engine {
  private const val TAG = "KageEngine"
  private lateinit var ctx: Context
  private val live = HashMap<String, BasePlugin>()
  var ready by mutableStateOf(false); private set
  /** Sources ready to be asked, by name. */
  var sources by mutableStateOf<List<MainAPI>>(emptyList()); private set
  /** Extensions that did not load, with the reason. */
  val broken = mutableStateMapOf<String, String>()

  fun start(c: Context) {
    ctx = c.applicationContext
    Device.scope.launch(Device.ask) {
      // The first ones serve at once; the rest join them.
      Db.exts().filter { it.on }.forEachIndexed { i, e -> quiet(); load(e); if (i % 10 == 5) publish() }
      publish(); ready = true
      Live.start()
      MainActivity.afterPluginsLoadedEvent(true)
      Starter.resume()
      freshen()
    }
  }

  /** When the user last pressed a key or touched the screen. */
  @Volatile var touched = 0L
  /** Something on screen cannot go on without the extensions. */
  @Volatile private var needed = false
  /** Loading steps aside while the user moves around, unless somebody waits for it; it is never held for long. */
  suspend fun quiet() { var n = 0; while (!needed && android.os.SystemClock.uptimeMillis() - touched < 500 && n++ < 20) delay(100) }
  /** Until all are loaded, or [enough]; from now on nothing holds the loading. */
  suspend fun await(enough: () -> Boolean = { false }) { if (ready) return; needed = true; while (!ready && !enough()) delay(50) }

  /** Twice a day, away from any video, the installed extensions take their new versions. */
  private suspend fun freshen() {
    delay(20_000)
    while (Starter.running) delay(10_000)
    if (!Prefs.autoExt || System.currentTimeMillis() - (Prefs.str("extAt")?.toLongOrNull() ?: 0) < 12 * 3_600_000L) return
    val have = Db.exts(); if (have.isEmpty()) return
    var reached = false
    Db.repos().filter { r -> have.any { it.repo == r.url } }.forEach { r ->
      try {
        val all = list(r); reached = true
        all.forEach { l -> if (have.any { it.id == l.id && it.repo == l.repo && it.version < l.version }) { while (Nav.playing) delay(30_000); try { install(l) } catch (e: CancellationException) { throw e } catch (e: Exception) { Errors.note(l.name, e) } } }
      } catch (e: CancellationException) { throw e } catch (e: Exception) { Errors.note(r.name, e) }
    }
    if (reached) Prefs.put("extAt", System.currentTimeMillis().toString())
  }

  fun source(name: String): MainAPI? = sources.firstOrNull { it.name == name }

  @Synchronized private fun load(e: Db.Ext) {
    if (live.containsKey(e.id)) return
    val file = File(e.file)
    try {
      file.setReadOnly() // Android 14 refuses writable code files.
      val loader = PathClassLoader(file.path, ctx.classLoader)
      val info = JSONObject(loader.getResourceAsStream("manifest.json")?.bufferedReader()?.use { it.readText() } ?: throw IOException("manifest.json"))
      val p = loader.loadClass(info.getString("pluginClassName")).getDeclaredConstructor().newInstance() as BasePlugin
      p.filename = file.path
      if (info.optBoolean("requiresResources") && p is Plugin) p.resources = resources(file)
      live[e.id] = p
      if (p is Plugin) p.load(ctx) else p.load()
      broken.remove(e.id)
    } catch (t: Throwable) {
      Log.e(TAG, "load ${e.id}", t); Errors.note(e.name, t)
      live.remove(e.id); forget(file.path)
      broken[e.id] = t.message ?: t.javaClass.simpleName
    }
  }

  @Suppress("DEPRECATION")
  private fun resources(f: File): Resources {
    val a = AssetManager::class.java.getDeclaredConstructor().newInstance()
    AssetManager::class.java.getMethod("addAssetPath", String::class.java).invoke(a, f.path)
    return Resources(a, ctx.resources.displayMetrics, ctx.resources.configuration)
  }

  private fun forget(path: String) {
    val mine = APIHolder.allProviders.filter { it.sourcePlugin == path }
    mine.forEach { APIHolder.allProviders.remove(it); runCatching { APIHolder.removePluginMapping(it) } }
    extractorApis.filter { it.sourcePlugin == path }.forEach { extractorApis.remove(it) }
  }

  @Synchronized private fun unload(e: Db.Ext) {
    live.remove(e.id)?.let { runCatching { it.beforeUnload() } }
    forget(e.file); broken.remove(e.id)
  }

  /** Sources stand in the order of their extensions; accounts come after them. */
  fun publish() {
    val place = Db.exts().withIndex().associate { (i, e) -> e.file to i }
    sources = (APIHolder.allProviders.toList() + Live.accounts()).sortedWith(compareBy<MainAPI> { place[it.sourcePlugin] ?: Int.MAX_VALUE }.thenBy { it.name.lowercase() }).distinctBy { it.name }
      .filter { Prefs.adult || it.supportedTypes.any { t -> t != TvType.NSFW } || it.supportedTypes.isEmpty() }
  }

  fun settingsOf(id: String): ((Context) -> Unit)? = (live[id] as? Plugin)?.openSettings

  /** [ord] is its place among the others, after them when not given. [quiet] = many come one after another: gently, and the caller publishes. */
  suspend fun install(l: Listed, ord: Int? = null, quiet: Boolean = false) = withContext(if (quiet) Device.ask else Dispatchers.IO) {
    val dir = File(ctx.filesDir, "ext").apply { mkdirs() }
    val tmp = File.createTempFile("ext", ".tmp", ctx.cacheDir)
    try {
      val r = app.get(l.url).okhttpResponse
      if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
      r.body.byteStream().use { i -> tmp.outputStream().use { i.copyTo(it) } }
      if (tmp.length() < 100) throw IOException("empty file")
      l.hash?.removePrefix("sha256-")?.takeIf { it.length == 64 }?.let { want -> if (!want.equals(sha(tmp), true)) throw IOException("hash") }
      // A new file name per version: a loaded code file must never change under the running app.
      val out = File(dir, "${l.id.filter { it.isLetterOrDigit() || it in "-_" }}-${l.version}-${System.currentTimeMillis().toString(36)}.cs3")
      tmp.copyTo(out, true)
      val old = Db.exts().firstOrNull { it.id == l.id }
      val e = Db.Ext(l.id, l.name, out.path, l.url, l.repo, l.version, old?.on ?: true, ord ?: old?.ord ?: (Db.lastPlace() + 1), l.icon.ifEmpty { old?.icon.orEmpty() })
      if (e.on) {
        old?.let { unload(it) }
        load(e)
        // A new version that does not load gives its place back to the one that worked.
        val why = broken[e.id]
        if (why != null && old != null) { load(old); if (broken[old.id] == null) { out.delete(); publish(); throw IOException(why) } }
      }
      Db.putExt(e); old?.let { File(it.file).delete() }; if (!quiet) publish()
    } finally { tmp.delete() }
  }

  /** Moves an extension by [step] places; [Int.MIN_VALUE] = to the very top. */
  suspend fun move(id: String, step: Int) = withContext(Dispatchers.IO) {
    val l = Db.exts().map { it.id }.toMutableList(); val i = l.indexOf(id); if (i < 0) return@withContext
    l.removeAt(i); l.add(if (step == Int.MIN_VALUE) 0 else (i + step).coerceIn(0, l.size), id); Db.order(l); publish()
  }
  suspend fun remove(id: String) = withContext(Dispatchers.IO) { Db.exts().firstOrNull { it.id == id }?.let { unload(it); File(it.file).delete(); Db.dropExt(id); publish() } }
  suspend fun enable(id: String, on: Boolean) = withContext(Dispatchers.IO) {
    Db.exts().firstOrNull { it.id == id }?.let { if (on) load(it) else unload(it); Db.putExt(it.copy(on = on)); publish() }
  }

  private fun sha(f: File) = MessageDigest.getInstance("SHA-256").also { d -> f.inputStream().use { i -> val b = ByteArray(16384); while (true) { val n = i.read(b); if (n < 0) break; d.update(b, 0, n) } } }.digest().joinToString("") { "%02x".format(it) }

  // ---- Repositories -------------------------------------------------------------------------------

  /** Accepts a link, a cloudstreamrepo:// link, or a short code (`name`, `!name`). */
  suspend fun resolve(input: String): String? {
    val s = input.trim()
    val rest = s.removePrefix("cloudstreamrepo://").removePrefix("https://cs.repo/?").removePrefix("https://cs.repo/")
    return when {
      rest != s -> if (rest.startsWith("http")) rest else "https://$rest"
      s.startsWith("http://") || s.startsWith("https://") -> s
      s.matches(Regex("![A-Za-z0-9_-]+")) -> follow("https://py.md/${s.drop(1)}", "https://py.md")
      s.matches(Regex("[A-Za-z0-9_-]+")) -> follow("https://cutt.ly/$s", "https://cutt.ly")
      s.contains('.') && s.contains('/') -> "https://$s"
      else -> null
    }
  }
  private suspend fun follow(u: String, home: String): String? = app.get(u, allowRedirects = false).headers["Location"]?.takeIf { !it.startsWith("$home/404") && it.trimEnd('/') != home }

  suspend fun addRepo(input: String): Db.Repo = withContext(Dispatchers.IO) {
    val url = resolve(input) ?: throw IOException("code")
    val o = JSONObject(text(url))
    if (!o.has("pluginLists")) throw IOException("format")
    Db.Repo(url, o.optString("name").ifBlank { url }).also { Db.addRepo(it) }
  }

  suspend fun list(repo: Db.Repo): List<Listed> = withContext(Dispatchers.IO) {
    val lists = JSONObject(text(repo.url)).getJSONArray("pluginLists")
    coroutineScope { List(lists.length()) { i -> async { runCatching { parse(text(lists.getString(i)), repo.url) } } }.awaitAll() }
      .let { r -> if (r.isNotEmpty() && r.all { it.isFailure }) throw r.first().exceptionOrNull()!! else r.flatMap { it.getOrDefault(emptyList()) } }
      .distinctBy { it.id }.filter { it.fits && (Prefs.adult || !it.adult) }.sortedBy { it.name.lowercase() }
  }

  private fun picture(o: JSONObject) = if (o.isNull("iconUrl")) "" else o.optString("iconUrl").replace("%size%", "128").replace("%exact_size%", "128").takeIf { it.startsWith("http") }.orEmpty()

  internal suspend fun text(url: String): String = app.get(url).let { if (it.isSuccessful) it.text else throw IOException("HTTP ${it.code}") }

  fun parse(body: String, repo: String): List<Listed> {
    val a = JSONArray(body)
    return List(a.length()) { a.getJSONObject(it) }.mapNotNull { o ->
      val url = o.optString("url"); val id = o.optString("internalName").ifBlank { o.optString("name") }
      if (url.isBlank() || id.isBlank()) null
      else Listed(id, o.optString("name", id), url, o.optInt("version"), o.optInt("status", 1), if (o.isNull("description")) "" else o.optString("description"), if (o.isNull("language")) "" else o.optString("language"),
        o.optJSONArray("tvTypes")?.let { t -> List(t.length()) { t.getString(it) } } ?: emptyList(), if (o.isNull("fileHash")) null else o.optString("fileHash").ifBlank { null }, repo, picture(o))
    }
  }
}
