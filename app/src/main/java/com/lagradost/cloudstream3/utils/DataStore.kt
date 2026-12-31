package com.lagradost.cloudstream3.utils

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import com.lagradost.cloudstream3.utils.AppUtils.parseJson
import com.lagradost.cloudstream3.utils.AppUtils.toJson

const val PREFERENCES_NAME = "rebuild_preference"

/** Small JSON key/value store that extensions use for their settings. */
object DataStore {
  val mapper = com.lagradost.cloudstream3.mapper

  fun Context.getSharedPrefs(): SharedPreferences = getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
  fun Context.getDefaultSharedPrefs(): SharedPreferences = PreferenceManager.getDefaultSharedPreferences(this)
  fun getFolderName(folder: String, path: String): String = "$folder/$path"

  fun Context.getKeys(folder: String): List<String> = (folder.trimEnd('/') + "/").let { f -> getSharedPrefs().all.keys.filter { it.startsWith(f) } }
  fun Context.containsKey(path: String): Boolean = getSharedPrefs().contains(path)
  fun Context.containsKey(folder: String, path: String): Boolean = containsKey(getFolderName(folder, path))
  fun Context.removeKey(path: String) { getSharedPrefs().edit().remove(path).apply() }
  fun Context.removeKey(folder: String, path: String) = removeKey(getFolderName(folder, path))
  fun Context.removeKeys(folder: String): Int {
    val keys = getKeys(folder)
    getSharedPrefs().edit().apply { keys.forEach { remove(it) } }.apply()
    return keys.size
  }

  fun <T> Context.setKey(path: String, value: T) {
    runCatching { getSharedPrefs().edit().putString(path, (value as Any?)?.toJson()).apply() }
  }
  fun <T> Context.setKey(folder: String, path: String, value: T) = setKey(getFolderName(folder, path), value)

  fun <T : Any> Context.getKey(path: String, valueType: Class<T>): T? =
    getSharedPrefs().getString(path, null)?.let { runCatching { parseJson(it, valueType.kotlin) }.getOrNull() }

  inline fun <reified T : Any> Context.getKey(path: String, defVal: T?): T? {
    val saved = getSharedPrefs().getString(path, null) ?: return defVal
    return runCatching { parseJson<T>(saved) }.getOrNull()
  }
  inline fun <reified T : Any> Context.getKey(path: String): T? = getKey(path, null as T?)
  inline fun <reified T : Any> Context.getKey(folder: String, path: String): T? = getKey(getFolderName(folder, path), null as T?)
  inline fun <reified T : Any> Context.getKey(folder: String, path: String, defVal: T?): T? = getKey(getFolderName(folder, path), defVal) ?: defVal
}
