package app.kagem.core

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateOf
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** Settings; every value is observable, so changing one never throws the user out of a page. */
object Prefs {
  private lateinit var sp: SharedPreferences
  private val all = ArrayList<Pref<*>>()
  fun open(c: Context) { sp = c.getSharedPreferences("kagem", Context.MODE_PRIVATE); all.forEach { it.read() } }

  var lang by Pref("lang", "")
  var device by Pref("device", "auto")
  var homeSource by Pref("home", "")
  var cat by Pref("cat", "all")
  var adult by Pref("adult", false)
  var seek by Pref("seek", 10)
  var subSize by Pref("subSize", 100)
  var autoNext by Pref("autoNext", true)
  /** 0 = the highest a server gives, else the tallest picture wanted. */
  var quality by Pref("quality", 0)
  var subLang by Pref("subLang", "ar")
  var subBack by Pref("subBack", false)
  var asked by Pref("asked", "")
  /** Live TV: "auto", "hls" or "ts"; and the seconds kept behind the live edge. */
  var liveFormat by Pref("liveFormat", "auto")
  var liveBuffer by Pref("liveBuffer", 0)
  /** New versions of the extensions are installed by themselves. */
  var autoExt by Pref("autoExt", true)
  /** The first steps are behind the user. */
  var setup by Pref("setup", false)
  /** The opening film, and its sound. */
  var intro by Pref("intro", true)
  var introSound by Pref("introSound", true)
  /** The channel is still to be told of: only after the first steps of a new install, and once. */
  var tell by Pref("tell", false)
  /** The new version the user put off, and the day he did. */
  var later by Pref("later", "")
  var lastHero by Pref("hero", "")

  /** Everything but what belongs to one device. */
  fun dump() = sp.all.filterKeys { it !in OWN }
  private val OWN = setOf("device", "extAt", "setup", "tell", "later", "starter", "starterGot")
  fun restore(m: Map<String, Any>) {
    sp.edit().apply { m.forEach { (k, v) -> if (k !in OWN) when (v) { is Boolean -> putBoolean(k, v); is Int -> putInt(k, v); is String -> putString(k, v) } } }.commit()
    all.forEach { it.read() }
  }
  fun str(k: String): String? = sp.getString(k, null)
  fun put(k: String, v: String?) = sp.edit().putString(k, v).apply()

  class Pref<T : Any>(private val key: String, private val def: T) : ReadWriteProperty<Any?, T> {
    private val s = mutableStateOf(def)
    init { all += this }
    @Suppress("UNCHECKED_CAST") fun read() { (sp.all[key] as? T)?.let { s.value = it } }
    override fun getValue(thisRef: Any?, property: KProperty<*>) = s.value
    override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
      s.value = value
      sp.edit().apply { when (value) { is Boolean -> putBoolean(key, value); is Int -> putInt(key, value); else -> putString(key, value.toString()) } }.apply()
    }
  }
}
