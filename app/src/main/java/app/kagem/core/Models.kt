package app.kagem.core

import kotlinx.collections.immutable.toImmutableMap
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.ImmutableList
import org.json.JSONArray
import org.json.JSONObject

/** One work as a card. */
data class Item(val name: String, val url: String, val api: String, val poster: String?, val kind: String = "", val headers: ImmutableMap<String, String> = persistentMapOf(), val year: Int? = null, val wide: String? = null, val about: String = "", val rate: String = "", val tags: String = "") {
  val key get() = "$api|$url"
  /** The name without the words sites put around it; [name] stays as it came, for searching and matching. */
  val title: String = if (api == "TMDB") name else app.kagem.engine.Match.title(name)
  fun json(): JSONObject = JSONObject().put("n", name).put("u", url).put("a", api).put("p", poster).put("k", kind).put("y", year).put("b", wide).put("o", about).put("r", rate).put("g", tags).put("h", JSONObject(headers))
  companion object {
    fun of(o: JSONObject) = Item(o.getString("n"), o.getString("u"), o.getString("a"), o.optString("p").ifEmpty { null }, o.optString("k"),
      o.optJSONObject("h")?.let { h -> h.keys().asSequence().associateWith { h.getString(it) }.toImmutableMap() } ?: persistentMapOf(), o.optInt("y").takeIf { it > 0 }, o.optString("b").ifEmpty { null }, o.optString("o"), o.optString("r"), o.optString("g"))
  }
}

data class Shelf(val name: String, val items: ImmutableList<Item>, val wide: Boolean = false, val data: String = "", val more: Boolean = false) {
  fun json(): JSONObject = JSONObject().put("n", name).put("w", wide).put("d", data).put("m", more).put("i", JSONArray(items.map { it.json() }))
  companion object {
    fun of(o: JSONObject) = o.getJSONArray("i").let { a -> Shelf(o.getString("n"), List(a.length()) { Item.of(a.getJSONObject(it)) }.toImmutableList(), o.optBoolean("w"), o.optString("d"), o.optBoolean("m")) }
  }
}

data class Ep(val key: String, val title: String, val number: Int?, val season: Int?, val data: String, val image: String?, val plot: String?, val minutes: Int?)
/** [num] is set when the episodes are fetched only once the season is opened. */
data class Season(val name: String, val eps: ImmutableList<Ep>, val num: Int? = null)
data class Work(val item: Item, val plot: String, val year: Int?, val rating: String?, val tags: ImmutableList<String>, val backdrop: String?, val minutes: Int?, val series: Boolean, val live: Boolean, val seasons: ImmutableList<Season>, val related: ImmutableList<Item>) {
  val eps: ImmutableList<Ep> = seasons.flatMap { it.eps }.toImmutableList()
}

data class Watch(val item: Item, val epKey: String, val label: String, val pos: Long, val dur: Long, val at: Long) {
  val part get() = if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f
}
