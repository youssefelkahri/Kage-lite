package app.kagem.core

import android.database.Cursor
import app.kagem.engine.Engine
import app.kagem.engine.Listed
import app.kagem.live.Live
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/** Settings, repositories, extensions, lists and history in one file the user keeps. */
object Backup {
  const val NAME = "Kage-Lite-backup.json"
  private val TABLES = listOf("repo", "progress", "fav", "done", "hide", "tvlist", "tvmark")

  private fun rows(sql: String): JSONArray = JSONArray(Db.list(sql) { c -> JSONObject().also { o -> for (i in 0 until c.columnCount) if (!c.isNull(i)) o.put(c.getColumnName(i), if (c.getType(i) == Cursor.FIELD_TYPE_INTEGER) c.getLong(i) else c.getString(i)) } })

  fun write(): String = JSONObject().put("kagem", 1).put("prefs", JSONObject(Prefs.dump())).put("exts", rows("select id,name,url,repo,version,on_,ord,icon from plugin"))
    .also { o -> TABLES.forEach { o.put(it, rows("select * from $it")) } }.toString()

  /** Puts everything back, then installs the extensions again; answers with how many could not be installed. */
  suspend fun read(text: String): Int {
    val o = try { JSONObject(text) } catch (_: Exception) { throw IOException("format") }
    if (o.optInt("kagem") != 1) throw IOException("format")
    val d = Db.db; d.beginTransactionNonExclusive()
    try {
      TABLES.forEach { t ->
        val cols = Db.list("pragma table_info($t)") { it.getString(1) }.toSet()
        o.optJSONArray(t)?.each { r ->
          val v = r.keys().asSequence().filter { it in cols }.map { k -> k to if (t == "tvlist" && k == "at") 0L else r.get(k).let { x -> if (x is Number) x.toLong() else x } }.toList()
          if (v.isNotEmpty()) Db.put(t, *v.toTypedArray())
        }
      }
      d.setTransactionSuccessful()
    } finally { d.endTransaction() }
    o.optJSONObject("prefs")?.let { p -> Prefs.restore(p.keys().asSequence().associateWith { p.get(it) }) }
    Db.changed(); Live.start(); Live.refresh()
    val have = Db.exts().map { it.id }.toSet(); val now = HashMap<String, Listed>()
    Db.repos().forEach { r -> try { Engine.list(r).forEach { now[it.repo + it.id] = it } } catch (e: CancellationException) { throw e } catch (e: Exception) { Errors.note(r.name, e) } }
    var bad = 0
    o.optJSONArray("exts")?.each { e ->
      val id = e.optString("id"); if (id.isEmpty() || id in have) return@each
      val l = now[e.optString("repo") + id] ?: Listed(id, e.optString("name", id), e.optString("url"), e.optInt("version"), 1, "", "", emptyList(), null, e.optString("repo"), e.optString("icon"))
      try { Engine.install(l, e.optInt("ord", Db.LATER)); if (e.optInt("on_", 1) == 0) Engine.enable(id, false) } catch (x: CancellationException) { throw x } catch (x: Exception) { bad++; Errors.note(l.name, x) }
    }
    return bad
  }
  private inline fun JSONArray.each(f: (JSONObject) -> Unit) { for (i in 0 until length()) optJSONObject(i)?.let(f) }
}
