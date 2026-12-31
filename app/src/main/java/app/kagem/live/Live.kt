package app.kagem.live

import app.kagem.core.Errors
import android.database.sqlite.SQLiteDatabase
import android.util.Base64
import android.util.JsonReader
import android.util.JsonToken
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import app.kagem.core.Db
import app.kagem.core.Device
import app.kagem.engine.Ask
import app.kagem.engine.Engine
import app.kagem.engine.Match
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.app
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

/** Where channels come from. [kind]: "m3u", "xtream" or "ext" (an installed live extension, [url] = its name). */
data class TvList(val id: String, val kind: String, val name: String, val url: String, val user: String = "", val pass: String = "", val at: Long = 0, val guide: String = "", val count: Int = 0)
data class Group(val list: String, val kind: String, val name: String, val count: Int)
/** A channel, or a film or series of an account ([kind] = "live", "movie", "series"). */
data class Channel(val list: String, val kind: String, val id: String, val name: String, val group: String, val pic: String?, val url: String, val ref: String = "", val ua: String = "", val epg: String = "") { val key get() = "$list|$id" }
data class Program(val start: Long, val end: Long, val title: String)

/** Lists of channels, kept in the database and refreshed in the background, so the page opens at once. */
object Live {
  const val UA = "VLC/3.0.20 LibVLC/3.0.20"
  private const val STALE = 12 * 3_600_000L
  private const val TAG = "KageLive"
  var version by mutableIntStateOf(0); private set
  /** Lists being fetched now, and what went wrong with the others. */
  val busy = mutableStateListOf<String>()
  val errors = mutableStateMapOf<String, String>()
  val http: OkHttpClient by lazy { app.baseClient.newBuilder().cache(null).connectTimeout(8, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build() }

  fun tables(d: SQLiteDatabase) {
    d.execSQL("create table tvlist(id text primary key, kind text not null, name text not null, url text not null, user text not null, pass text not null, at integer not null, guide text not null, made integer not null)")
    d.execSQL("create table tv(list text not null, kind text not null, id text not null, name text not null, norm text not null, grp text not null, pic text, url text not null, ref text not null, ua text not null, epg text not null, ord integer not null, gen integer not null, primary key(list, kind, id))")
    d.execSQL("create index tv_group on tv(kind, list, grp, ord)")
    d.execSQL("create table tvmark(key text not null, what text not null, at integer not null, primary key(key, what))")
    d.execSQL("create table program(list text not null, ch text not null, start integer not null, stop integer not null, title text not null, primary key(list, ch, start))")
  }

  // ---- Reading ---------------------------------------------------------------------------------------
  fun lists() = Db.list("select l.id,l.kind,l.name,l.url,l.user,l.pass,l.at,l.guide,(select count(*) from tv where tv.list=l.id and tv.kind='live') from tvlist l order by l.made") { TvList(it.getString(0), it.getString(1), it.getString(2), it.getString(3), it.getString(4), it.getString(5), it.getLong(6), it.getString(7), it.getInt(8)) }
  private const val COLS = "tv.list,tv.kind,tv.id,tv.name,tv.grp,tv.pic,tv.url,tv.ref,tv.ua,tv.epg"
  private fun channel(c: android.database.Cursor) = Channel(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getString(5), c.getString(6), c.getString(7), c.getString(8), c.getString(9))

  /** In the lists' own order. */
  fun groups(kind: String, list: String? = null) = Db.list("select tv.list,tv.grp,count(*),min(tv.ord) o,l.made from tv join tvlist l on l.id=tv.list where tv.kind=?" + (if (list != null) " and tv.list='${list.replace("'", "''")}'" else "") + " group by tv.list,tv.grp order by l.made,o", kind) { Group(it.getString(0), kind, it.getString(1), it.getInt(2)) }
  fun of(g: Group, from: Int = 0, count: Int = -1) = Db.list("select $COLS from tv where kind=? and list=? and grp=? order by ord limit $count offset $from", g.kind, g.list, g.name, f = ::channel)
  fun all() = Db.list("select $COLS from tv join tvlist l on l.id=tv.list where tv.kind='live' order by l.made,tv.ord", f = ::channel)
  fun marked(what: String) = Db.list("select $COLS from tvmark m join tv on m.key=tv.list||'|'||tv.id where m.what=? and tv.kind='live' order by m.at desc limit 200", what, f = ::channel)
  fun find(q: String, kinds: List<String>, list: String? = null, limit: Int = 200): List<Channel> {
    val n = Match.flat(q); if (n.isEmpty()) return emptyList()
    return Db.list("select $COLS from tv where kind in (${kinds.joinToString(",") { "'$it'" }}) and norm like ?" + (if (list != null) " and list='${list.replace("'", "''")}'" else "") + " order by length(norm),ord limit $limit", "%${n.replace(" ", "%")}%", f = ::channel)
  }
  fun isFav(c: Channel) = Db.list("select 1 from tvmark where key=? and what='fav'", c.key) { 1 }.isNotEmpty()
  fun mark(c: Channel, what: String, on: Boolean) {
    if (on) Db.put("tvmark", "key" to c.key, "what" to what, "at" to System.currentTimeMillis()) else Db.db.delete("tvmark", "key=? and what=?", arrayOf(c.key, what))
    if (what == "fav") changed()
  }
  /** The same channel under another address: other quality, other group or other list. */
  fun copies(c: Channel): List<Channel> { val n = bare(c.name); return if (n.length < 3) emptyList() else find(n, listOf("live"), limit = 60).filter { it.key != c.key && it.url != c.url && bare(it.name) == n }.sortedBy { it.list != c.list }.take(6) }
  private val EXTRA = Regex("(?i)\\[[^]]*]|\\([^)]*\\)|\\b(4k|uhd|fhd|hd|sd|hevc|h265|h264|x265|raw|vip|backup|low|1080p?|720p?|480p?|50fps|60fps)\\b")
  fun bare(s: String) = Match.flat(s.replace(Regex("^\\s*\\W?[A-Za-z]{2,3}\\s*[|:\\-┃]\\s*"), "").replace(EXTRA, " "))

  private fun changed() { Device.scope.launch(Dispatchers.Main) { version++ } }

  // ---- Changing --------------------------------------------------------------------------------------
  /** A provider's "get.php" link is an account in disguise; read as one, it brings films, series and the guide too. */
  fun fromLink(link: String, name: String): TvList {
    val u = (if (link.contains("://")) link else "http://$link").toHttpUrlOrNull()
    val user = u?.queryParameter("username"); val pass = u?.queryParameter("password")
    if (u != null && u.encodedPath.endsWith("/get.php") && !user.isNullOrEmpty() && !pass.isNullOrEmpty()) return account("${u.scheme}://${u.host}:${u.port}", user, pass, name)
    val url = if (link.contains("://")) link else "http://$link"
    return TvList("m3u:" + url.hashCode().toUInt().toString(36), "m3u", name.ifEmpty { u?.host ?: url }, url)
  }
  fun account(host: String, user: String, pass: String, name: String): TvList {
    val h = host.trim().trimEnd('/').let { if (it.contains("://")) it else "http://$it" }.substringBefore("/player_api.php").substringBefore("/get.php").trimEnd('/')
    return TvList("xt:" + "$h|${user.trim()}".hashCode().toUInt().toString(36), "xtream", name.ifEmpty { h.toHttpUrlOrNull()?.host ?: h }, h, user.trim(), pass.trim())
  }

  /** Reads the list once; it is only kept when it really holds something. */
  suspend fun add(l: TvList) = withContext(Dispatchers.IO) {
    val name = lists().filter { it.id != l.id }.map { it.name }.let { used -> var n = l.name; var i = 2; while (n in used || Engine.sources.any { s -> s.name == n && s !is Account }) n = "${l.name} ${i++}"; n }
    val x = l.copy(name = name)
    save(x)
    try { fetch(x) } catch (e: Throwable) { if (count(x.id) == 0) dropNow(x.id); throw e }
    renamed(); changed()
  }
  private fun count(id: String) = Db.list("select count(*) from tv where list=?", id) { it.getInt(0) }.first()
  private fun save(l: TvList) = Db.db.execSQL("insert or replace into tvlist(id,kind,name,url,user,pass,at,guide,made) values(?,?,?,?,?,?,?,?,coalesce((select made from tvlist where id=?),?))", arrayOf<Any>(l.id, l.kind, l.name, l.url, l.user, l.pass, l.at, l.guide, l.id, System.currentTimeMillis()))
  private fun dropNow(id: String) { for (t in listOf("tv" to "list", "program" to "list", "tvlist" to "id")) Db.db.delete(t.first, "${t.second}=?", arrayOf(id)) }
  fun drop(id: String) { Device.scope.launch(Device.work) { dropNow(id); renamed(); changed() } }
  fun renew(id: String) { Device.scope.launch(Device.work) { lists().firstOrNull { it.id == id }?.let { quiet(it) } } }
  fun turnOn(a: MainAPI) { Device.scope.launch(Device.work) { val l = TvList("ext:" + a.name, "ext", a.name, a.name); save(l); changed(); quiet(l) } }
  fun isLive(a: MainAPI) = a.hasMainPage && a !is Account && TvType.Live in a.supportedTypes

  /** Old lists are fetched again behind the page; what is on the device stays in use meanwhile. */
  fun refresh() { Device.scope.launch(Device.work) { lists().filter { System.currentTimeMillis() - it.at > STALE }.forEach { quiet(it) } } }
  private suspend fun quiet(l: TvList) {
    if (l.id in busy) return
    withContext(Dispatchers.Main) { busy += l.id; errors -= l.id }
    val err = try { fetch(l); null } catch (e: CancellationException) { throw e } catch (e: Throwable) { Log.w(TAG, l.name, e); Errors.note(l.name, e); e.message ?: e.javaClass.simpleName }
    withContext(Dispatchers.Main) { busy -= l.id; if (err != null) errors[l.id] = err }
    changed()
  }

  // ---- Accounts are sources too ----------------------------------------------------------------------
  private var accounts: List<Account> = emptyList()
  fun accounts(): List<MainAPI> = accounts
  private fun read() { val old = accounts.associateBy { it.list.id }; accounts = lists().filter { it.kind == "xtream" }.map { l -> old[l.id]?.takeIf { it.list.copy(at = 0, count = 0) == l.copy(at = 0, count = 0) } ?: Account(l) } }
  private fun renamed() { read(); Engine.publish() }
  fun start() { read(); if (accounts.isNotEmpty()) Engine.publish() }

  // ---- Fetching --------------------------------------------------------------------------------------
  /** Rows go in by small portions, so a list of a hundred thousand lines never fills the memory or locks the database. */
  private class Sink(val list: String, val gen: Long) {
    private val rows = ArrayList<Array<Any?>>(400); var total = 0
    /** Kinds that did not arrive this time; what the device has of them stays. */
    val lost = HashSet<String>()
    fun add(kind: String, id: String, name: String, group: String, pic: String?, url: String, ref: String, ua: String, epg: String, ord: Long) {
      rows += arrayOf(list, kind, id, name, Match.flat(name), group, pic?.ifBlank { null }, url, ref, ua, epg, ord, gen); total++
      if (rows.size >= 400) flush()
    }
    fun flush() {
      if (rows.isEmpty()) return
      val d = Db.db; d.beginTransactionNonExclusive()
      try {
        d.compileStatement("insert or replace into tv(list,kind,id,name,norm,grp,pic,url,ref,ua,epg,ord,gen) values(?,?,?,?,?,?,?,?,?,?,?,?,?)").use { s ->
          rows.forEach { r -> s.clearBindings(); r.forEachIndexed { i, v -> when (v) { null -> s.bindNull(i + 1); is Long -> s.bindLong(i + 1, v); else -> s.bindString(i + 1, v.toString()) } }; s.executeInsert() }
        }
        d.setTransactionSuccessful()
      } finally { d.endTransaction() }
      rows.clear()
    }
  }

  private suspend fun fetch(l: TvList) {
    val now = System.currentTimeMillis(); val s = Sink(l.id, now); var guide = l.guide
    when (l.kind) {
      "m3u" -> runInterruptible(Dispatchers.IO) { open(l.url).use { r -> guide = m3u(plain(r.body.byteStream()), l.name, s) } }
      "xtream" -> runInterruptible(Dispatchers.IO) { xtream(l, s) }
      else -> extension(l, s)
    }
    s.flush()
    if (s.total == 0) throw IOException("0")
    Db.db.delete("tv", "list=? and gen<>?" + s.lost.joinToString("") { " and kind<>'$it'" }, arrayOf(l.id, now.toString()))
    Db.db.execSQL("update tvlist set at=?, guide=? where id=?", arrayOf<Any>(if (s.lost.isEmpty()) now else now - STALE + 3_600_000L, guide, l.id))
    if (guide.isNotEmpty()) Device.scope.launch(Dispatchers.IO) { try { guide(l.id, guide); changed() } catch (e: Throwable) { Log.w(TAG, "guide", e) } }
  }

  private fun open(url: String): Response {
    val r = http.newCall(Request.Builder().url(url).header("User-Agent", UA).build()).execute()
    if (!r.isSuccessful) { r.close(); throw IOException("HTTP ${r.code}") }
    return r
  }
  private fun plain(i: InputStream): InputStream { val b = BufferedInputStream(i, 65536); b.mark(4); val gz = b.read() == 0x1f && b.read() == 0x8b; b.reset(); return if (gz) GZIPInputStream(b, 65536) else b }

  private val VOD = Regex("/(movie|series)/.+\\.(mkv|mp4|avi|ts)$", RegexOption.IGNORE_CASE)
  private fun attr(line: String, k: String): String { val i = line.indexOf("$k=\"", ignoreCase = true); if (i < 0) return ""; val a = i + k.length + 2; val b = line.indexOf('"', a); return if (b < 0) "" else line.substring(a, b).trim() }

  /** Reads an M3U line by line; answers with the address of its guide, when it names one. */
  internal fun m3u(input: InputStream, own: String, add: (id: String, name: String, group: String, pic: String, url: String, ref: String, ua: String, epg: String, ord: Long) -> Unit): String {
    var guide = ""; var name = ""; var group = ""; var pic = ""; var epg = ""; var ref = ""; var ua = ""; var ord = 0L
    input.bufferedReader().useLines { lines ->
      lines.forEach { raw ->
        val x = raw.trim().removePrefix("\uFEFF")
        when {
          x.isEmpty() -> {}
          x.startsWith("#EXTM3U", true) -> guide = attr(x, "url-tvg").ifEmpty { attr(x, "x-tvg-url") }.substringBefore(',').trim()
          x.startsWith("#EXTINF", true) -> { name = (if (x.contains('"')) x.substringAfterLast('"').substringAfter(',', "") else x.substringAfter(',', "")).trim().ifEmpty { attr(x, "tvg-name") }; pic = attr(x, "tvg-logo"); epg = attr(x, "tvg-id"); attr(x, "group-title").let { if (it.isNotEmpty()) group = it } }
          x.startsWith("#EXTGRP:", true) -> group = x.substring(8).trim()
          x.startsWith("#EXTVLCOPT:", true) -> { val v = x.substringAfter('=', "").trim(); if (x.contains("http-refer", true)) ref = v else if (x.contains("http-user-agent", true)) ua = v }
          x.startsWith("#") -> {}
          else -> {
            // Kodi writes request headers after a bar: address|User-Agent=…&Referer=…
            val url = x.substringBefore('|')
            x.substringAfter('|', "").split('&').forEach { h -> val v = h.substringAfter('=', "").let { t -> runCatching { java.net.URLDecoder.decode(t, "UTF-8") }.getOrDefault(t) }; if (h.startsWith("user-agent", true)) ua = v else if (h.startsWith("refer", true)) ref = v }
            if (url.startsWith("http", true) && !VOD.containsMatchIn(url)) add(url, name.ifEmpty { url.substringAfterLast('/') }, group.ifEmpty { own }, pic, url, ref, ua, epg, ord++)
            name = ""; group = ""; pic = ""; epg = ""; ref = ""; ua = ""
          }
        }
      }
    }
    return guide
  }
  private fun m3u(i: InputStream, own: String, s: Sink) = m3u(i, own) { id, n, g, p, u, r, a, e, o -> s.add("live", id, n, g, p, u, r, a, e, o) }

  fun api(l: TvList, action: String) = "${l.url}/player_api.php?username=${enc(l.user)}&password=${enc(l.pass)}" + if (action.isEmpty()) "" else "&action=$action"
  private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
  /** The answer of an account to one question, for the pages that need a whole object. */
  suspend fun askAccount(l: TvList, action: String): JSONObject = runInterruptible(Dispatchers.IO) { open(api(l, action)).use { JSONObject(it.body.string()) } }

  /** Streams a long JSON list, one flat object at a time. */
  private fun rows(url: String, each: (Map<String, String>) -> Unit) = open(url).use { r ->
    JsonReader(plain(r.body.byteStream()).bufferedReader()).use { j ->
      @Suppress("DEPRECATION") j.isLenient = true
      if (j.peek() != JsonToken.BEGIN_ARRAY) throw IOException("not a list")
      j.beginArray()
      while (j.hasNext()) {
        if (j.peek() != JsonToken.BEGIN_OBJECT) { j.skipValue(); continue }
        val m = HashMap<String, String>(); j.beginObject()
        while (j.hasNext()) { val k = j.nextName(); if (j.peek() == JsonToken.STRING || j.peek() == JsonToken.NUMBER) m[k] = j.nextString() else j.skipValue() }
        j.endObject(); each(m)
      }
    }
  }

  private fun xtream(l: TvList, s: Sink) {
    val hello = open(api(l, "")).use { it.body.string() }
    val user = runCatching { JSONObject(hello).optJSONObject("user_info") }.getOrNull() ?: throw IOException("Xtream")
    if (user.optInt("auth", 1) == 0) throw IOException("auth")
    val more = ArrayList<Throwable>()
    fun have(kind: String) = Db.list("select 1 from tv where list=? and kind=? limit 1", l.id, kind) { 1 }.isNotEmpty()
    fun part(kind: String, cats: String, list: String) {
      val names = LinkedHashMap<String, String>(); val place = HashMap<String, Int>()
      try { rows(api(l, cats)) { m -> m["category_id"]?.let { names[it] = m["category_name"].orEmpty().trim(); place[it] = place.size } } } catch (e: InterruptedException) { throw e } catch (e: Exception) { if (have(kind)) throw e }
      var n = 0
      rows(api(l, list)) { m ->
        val id = m["stream_id"] ?: m["series_id"] ?: return@rows; val c = m["category_id"].orEmpty()
        val name = m["name"].orEmpty().trim().ifEmpty { m["title"].orEmpty() }
        val url = when (kind) { "live" -> "${l.url}/live/${l.user}/${l.pass}/$id"; "movie" -> m["container_extension"].orEmpty().ifEmpty { "mp4" }; else -> "" }
        val ord = (place[c] ?: 99_999) * 10_000_000L + (m["num"]?.toLongOrNull()?.takeIf { it in 0..9_999_999 } ?: n.toLong()); n++
        s.add(kind, id, name, names[c].orEmpty().ifEmpty { l.name }, m["stream_icon"] ?: m["cover"], url, "", "", if (kind == "live") id else m["year"] ?: m["releaseDate"]?.take(4).orEmpty(), ord)
      }
    }
    // An account may hold only some of the three.
    for ((a, b, c) in listOf(Triple("live", "get_live_categories", "get_live_streams"), Triple("movie", "get_vod_categories", "get_vod_streams"), Triple("series", "get_series_categories", "get_series"))) try { part(a, b, c) } catch (e: Exception) { if (e is InterruptedException || Thread.interrupted()) throw e; more += e; if (have(a)) s.lost += a }
    if (s.total == 0) more.firstOrNull()?.let { throw it }
  }

  /** The channels a live extension shows on its home page, every row and every page of it. */
  private suspend fun extension(l: TvList, s: Sink) {
    val a = Engine.source(l.url) ?: throw IOException(l.url)
    val only = a.supportedTypes.all { it == TvType.Live }; val seen = HashSet<String>(); var ord = 0L; var fail: Exception? = null
    for (p in a.mainPage) {
      for (page in 1..60) {
        val r = try { Ask.safe(30_000) { a.getMainPage(page, MainPageRequest(p.name, p.data, p.horizontalImages)) } } catch (e: CancellationException) { throw e } catch (e: Exception) { fail = e; null } ?: break
        var fresh = 0
        r.items.forEach { row ->
          val live = only || row.list.any { it.type == TvType.Live }
          row.list.filter { live || it.type == TvType.Live }.forEach { x -> if (seen.add(x.url)) { fresh++; s.add("live", x.url, x.name.trim(), row.name.ifBlank { p.name }.ifBlank { a.name }, x.posterUrl, x.url, "", "", "", ord++) } }
        }
        if (fresh == 0 || !r.hasNext) break
      }
    }
    if (s.total == 0) fail?.let { throw it }
  }

  // ---- Guide -----------------------------------------------------------------------------------------
  /** Reads an XMLTV file once a day and keeps the coming day of the list's own channels. */
  private suspend fun guide(list: String, url: String) = runInterruptible(Dispatchers.IO) {
    val until = Db.list("select max(start) from program where list=?", list) { it.getLong(0) }.firstOrNull() ?: 0
    if (until > System.currentTimeMillis() + 6 * 3_600_000L) return@runInterruptible
    val mine = Db.list("select distinct epg from tv where list=? and kind='live' and epg<>''", list) { it.getString(0) }.toHashSet()
    if (mine.isEmpty()) return@runInterruptible
    val rows = ArrayList<Pair<String, Program>>(400)
    fun flush() { val d = Db.db; d.beginTransactionNonExclusive(); try { rows.forEach { (c, p) -> Db.put("program", "list" to list, "ch" to c, "start" to p.start, "stop" to p.end, "title" to p.title) }; d.setTransactionSuccessful() } finally { d.endTransaction() }; rows.clear() }
    Db.db.delete("program", "list=?", arrayOf(list))
    open(url).use { r -> xmltv(plain(r.body.byteStream()), mine, System.currentTimeMillis()) { c, p -> rows += c to p; if (rows.size >= 400) flush() } }
    flush()
  }
  internal fun xmltv(input: InputStream, mine: Set<String>, now: Long, each: (String, Program) -> Unit) {
    val fmt = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US)
    fun time(s: String?) = s?.trim()?.let { t -> runCatching { fmt.parse(if (t.length > 15) t else t.take(14).padEnd(14, '0') + " +0000")!!.time }.getOrNull() } ?: 0L
    val x = org.xmlpull.v1.XmlPullParserFactory.newInstance().newPullParser().apply { setInput(input, null) }
    var ch: String? = null; var a = 0L; var b = 0L; var title = ""
    while (x.next() != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) when (x.eventType) {
      org.xmlpull.v1.XmlPullParser.START_TAG -> if (x.name == "programme") {
        ch = x.getAttributeValue(null, "channel")?.takeIf { it in mine }; title = ""
        if (ch != null) { a = time(x.getAttributeValue(null, "start")); b = time(x.getAttributeValue(null, "stop")); if (b <= now || a > now + 24 * 3_600_000L) ch = null }
      } else if (x.name == "title" && ch != null && title.isEmpty()) title = x.nextText().trim()
      org.xmlpull.v1.XmlPullParser.END_TAG -> if (x.name == "programme") { val c = ch; if (c != null && title.isNotEmpty()) each(c, Program(a, b, title)); ch = null }
    }
  }

  private val asked = object : LinkedHashMap<String, Pair<Long, List<Program>>>(64, 0.75f, true) { override fun removeEldestEntry(e: Map.Entry<String, Pair<Long, List<Program>>>) = size > 200 }
  /** What is on now and next: from the list's own guide, or by asking the account. */
  suspend fun guide(c: Channel): List<Program> = withContext(Dispatchers.IO) {
    val now = System.currentTimeMillis()
    if (c.epg.isEmpty()) return@withContext emptyList()
    Db.list("select start,stop,title from program where list=? and ch=? and stop>? order by start limit 3", c.list, c.epg, now.toString()) { Program(it.getLong(0), it.getLong(1), it.getString(2)) }.let { if (it.isNotEmpty()) return@withContext it }
    synchronized(asked) { asked[c.key] }?.let { (at, l) -> l.filter { it.end > now }.let { if (it.isNotEmpty() || now - at < 900_000) return@withContext it } }
    val l = lists().firstOrNull { it.id == c.list && it.kind == "xtream" } ?: return@withContext emptyList()
    val got = try {
      askAccount(l, "get_short_epg&stream_id=${c.epg}&limit=4").optJSONArray("epg_listings")?.let { a -> List(a.length()) { a.optJSONObject(it) } }.orEmpty().filterNotNull().map { o ->
        Program(o.optLong("start_timestamp") * 1000, o.optLong("stop_timestamp") * 1000, o.optString("title").let { t -> runCatching { String(Base64.decode(t, 0)) }.getOrDefault(t) }.trim())
      }.filter { it.title.isNotEmpty() && it.end > now }
    } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
    synchronized(asked) { asked[c.key] = now to got }
    got
  }
  /** What is on now for many channels at once, only from the guide on the device. */
  fun nowOn(list: List<Channel>): Map<String, String> {
    val ids = list.filter { it.epg.isNotEmpty() }.map { it.list }.distinct(); if (ids.isEmpty()) return emptyMap()
    val now = System.currentTimeMillis().toString()
    val on = HashMap<String, String>(); ids.forEach { id -> Db.list("select ch,title from program where list=? and start<=? and stop>?", id, now, now) { on[id + "|" + it.getString(0)] = it.getString(1) } }
    return if (on.isEmpty()) emptyMap() else list.mapNotNull { c -> on[c.list + "|" + c.epg]?.let { c.key to it } }.toMap()
  }
}
