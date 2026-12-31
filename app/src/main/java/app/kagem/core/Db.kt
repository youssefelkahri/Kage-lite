package app.kagem.core

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

/** The one database. [version] changes after each write, so open pages read again. */
object Db {
  internal lateinit var db: SQLiteDatabase
  var version by mutableIntStateOf(0); private set

  fun open(c: Context) {
    db = object : SQLiteOpenHelper(c, "kagem.db", null, 5) {
      override fun onConfigure(d: SQLiteDatabase) { d.enableWriteAheadLogging() }
      override fun onCreate(d: SQLiteDatabase) {
        d.execSQL("create table repo(url text primary key, name text not null, at integer not null)")
        d.execSQL("create table plugin(id text primary key, name text not null, file text not null, url text not null, repo text not null, version integer not null, on_ integer not null default 1)")
        d.execSQL("create table progress(work text not null, ep text not null, item text not null, label text not null, pos integer not null, dur integer not null, at integer not null, primary key(work, ep))")
        d.execSQL("create index progress_at on progress(at desc)")
        d.execSQL("create table fav(work text primary key, item text not null, at integer not null)")
        d.execSQL("create table page(key text primary key, body text not null, at integer not null)")
        links(d); third(d); fourth(d); fifth(d)
      }
      override fun onUpgrade(d: SQLiteDatabase, a: Int, b: Int) { if (a < 2) links(d); if (a < 3) third(d); if (a < 4) fourth(d); if (a < 5) fifth(d) }
      /** Extensions keep a place of their own; those from before stay together, by name. */
      private fun fifth(d: SQLiteDatabase) { d.execSQL("alter table plugin add column ord integer not null default $LATER"); d.execSQL("alter table plugin add column icon text not null default ''") }
      private fun fourth(d: SQLiteDatabase) = d.execSQL("create table hide(work text primary key, at integer not null)")
      private fun third(d: SQLiteDatabase) {
        d.execSQL("create table done(work text primary key, item text not null, at integer not null)")
        app.kagem.live.Live.tables(d)
      }
      private fun links(d: SQLiteDatabase) = d.execSQL("create table link(work text not null, api text not null, items text not null, picked integer not null, at integer not null, primary key(work, api))")
    }.writableDatabase
  }

  internal fun put(t: String, vararg v: Pair<String, Any?>) {
    db.insertWithOnConflict(t, null, ContentValues().apply { v.forEach { (k, x) -> when (x) { is Int -> put(k, x); is Long -> put(k, x); else -> put(k, x?.toString()) } } }, SQLiteDatabase.CONFLICT_REPLACE)
  }
  internal fun <T> list(sql: String, vararg a: String, f: (Cursor) -> T): List<T> = db.rawQuery(sql, a).use { c -> buildList { while (c.moveToNext()) add(f(c)) } }
  internal fun changed() { version++ }

  data class Repo(val url: String, val name: String)
  data class Ext(val id: String, val name: String, val file: String, val url: String, val repo: String, val version: Int, val on: Boolean, val ord: Int = LATER, val icon: String = "")
  const val LATER = 100_000

  fun repos() = list("select url,name from repo order by at") { Repo(it.getString(0), it.getString(1)) }
  fun addRepo(r: Repo) { put("repo", "url" to r.url, "name" to r.name, "at" to System.currentTimeMillis()); changed() }
  fun dropRepo(url: String) { db.delete("repo", "url=?", arrayOf(url)); changed() }

  fun exts() = list("select id,name,file,url,repo,version,on_,ord,icon from plugin order by ord, name collate nocase") { Ext(it.getString(0), it.getString(1), it.getString(2), it.getString(3), it.getString(4), it.getInt(5), it.getInt(6) == 1, it.getInt(7), it.getString(8)) }
  fun putExt(e: Ext) { put("plugin", "id" to e.id, "name" to e.name, "file" to e.file, "url" to e.url, "repo" to e.repo, "version" to e.version, "on_" to if (e.on) 1 else 0, "ord" to e.ord, "icon" to e.icon); changed() }
  fun lastPlace() = list("select max(ord) from plugin") { it.getInt(0) }.firstOrNull() ?: 0
  /** The extensions stand in the order of [ids]. */
  fun order(ids: List<String>) { db.beginTransactionNonExclusive(); try { ids.forEachIndexed { i, id -> db.execSQL("update plugin set ord=? where id=?", arrayOf<Any>(i, id)) }; db.setTransactionSuccessful() } finally { db.endTransaction() }; changed() }
  fun place(id: String, ord: Int) { db.execSQL("update plugin set ord=? where id=?", arrayOf<Any>(ord, id)); changed() }
  fun dropExt(id: String) { db.delete("plugin", "id=?", arrayOf(id)); changed() }

  fun saveWatch(w: Watch) { put("progress", "work" to w.item.key, "ep" to w.epKey, "item" to w.item.json(), "label" to w.label, "pos" to w.pos, "dur" to w.dur, "at" to w.at); changed() }
  private fun watch(c: Cursor) = Watch(Item.of(JSONObject(c.getString(0))), c.getString(1), c.getString(2), c.getLong(3), c.getLong(4), c.getLong(5))
  /** The last episode of each work, newest first. */
  fun recent(limit: Int = 30) = list("select item,ep,label,pos,dur,max(at) from progress group by work order by max(at) desc limit $limit") { watch(it) }
  /** What is worth going on with: finished works and the ones the user took off the shelf come back only when they are watched again. */
  fun resume(limit: Int = 30) = list("select item,ep,label,pos,dur,max(at) from progress p group by work having max(at) > max(coalesce((select h.at from hide h where h.work=p.work),0), coalesce((select f.at from done f where f.work=p.work),0)) order by max(at) desc limit $limit") { watch(it) }
  fun hide(work: String) { put("hide", "work" to work, "at" to System.currentTimeMillis()); changed() }
  fun watched(work: String) = list("select item,ep,label,pos,dur,at from progress where work=? order by at desc", work) { watch(it) }
  fun clearWatch() { db.delete("progress", null, null); db.delete("done", null, null); db.delete("hide", null, null); changed() }

  /** Works watched to their end. */
  fun done() = list("select item from done order by at desc") { Item.of(JSONObject(it.getString(0))) }
  fun setDone(i: Item) { put("done", "work" to i.key, "item" to i.json(), "at" to System.currentTimeMillis()); changed() }

  fun favs() = list("select item from fav order by at desc") { Item.of(JSONObject(it.getString(0))) }
  fun isFav(work: String) = list("select 1 from fav where work=?", work) { 1 }.isNotEmpty()
  fun setFav(i: Item, on: Boolean) { if (on) put("fav", "work" to i.key, "item" to i.json(), "at" to System.currentTimeMillis()) else db.delete("fav", "work=?", arrayOf(i.key)); changed() }

  /** Where a catalogue work was found on a source. */
  data class Linked(val work: String, val api: String, val items: List<Item>, val picked: Boolean)
  fun saveLink(l: Linked) {
    if (l.picked) db.execSQL("update link set picked=0 where work=?", arrayOf(l.work))
    put("link", "work" to l.work, "api" to l.api, "items" to JSONArray(l.items.map { it.json() }), "picked" to if (l.picked) 1 else 0, "at" to System.currentTimeMillis())
  }
  /** Links found by themselves are looked up again after three days, so new episodes' pages show; the user's choice stays. */
  fun links(work: String) = list("select api,items,picked from link where work=? and (picked=1 or at>?) order by picked desc, at desc", work, (System.currentTimeMillis() - 3 * 86_400_000L).toString()) { c -> Linked(work, c.getString(0), JSONArray(c.getString(1)).let { a -> List(a.length()) { Item.of(a.getJSONObject(it)) } }, c.getInt(2) == 1) }

  fun savePage(key: String, shelves: List<Shelf>) = put("page", "key" to key, "body" to JSONArray(shelves.map { it.json() }), "at" to System.currentTimeMillis())
  fun page(key: String): List<Shelf>? = runCatching { list("select body from page where key=?", key) { JSONArray(it.getString(0)) }.firstOrNull()?.let { a -> List(a.length()) { Shelf.of(a.getJSONObject(it)) } } }.getOrNull()
  fun clearPages() { db.delete("page", null, null) }
}
