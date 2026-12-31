package com.lagradost.cloudstream3

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import com.lagradost.cloudstream3.utils.DataStore.getKey
import com.lagradost.cloudstream3.utils.DataStore.getKeys
import com.lagradost.cloudstream3.utils.DataStore.removeKey
import com.lagradost.cloudstream3.utils.DataStore.removeKeys
import com.lagradost.cloudstream3.utils.DataStore.setKey

/** Extensions read the app context and their own saved values through this name. */
class CloudStreamApp {
  companion object {
    @android.annotation.SuppressLint("StaticFieldLeak")
    var context: Context? = null
      private set

    fun attach(app: Context) { context = app; com.lagradost.api.setContext(java.lang.ref.WeakReference<Any>(app)) }

    tailrec fun Context.getActivity(): Activity? = when (this) {
      is Activity -> this
      is ContextWrapper -> baseContext.getActivity()
      else -> null
    }

    fun <T : Any> getKeyClass(path: String, valueType: Class<T>): T? = context?.getKey(path, valueType)
    fun <T : Any> setKeyClass(path: String, value: T) { context?.setKey(path, value) }
    fun <T> setKey(path: String, value: T) { context?.setKey(path, value) }
    fun <T> setKey(folder: String, path: String, value: T) { context?.setKey(folder, path, value) }
    inline fun <reified T : Any> getKey(path: String, defVal: T?): T? = context?.getKey(path, defVal)
    inline fun <reified T : Any> getKey(path: String): T? = context?.getKey(path)
    inline fun <reified T : Any> getKey(folder: String, path: String): T? = context?.getKey(folder, path)
    inline fun <reified T : Any> getKey(folder: String, path: String, defVal: T?): T? = context?.getKey(folder, path, defVal)
    fun getKeys(folder: String): List<String>? = context?.getKeys(folder)
    fun removeKeys(folder: String): Int? = context?.removeKeys(folder)
    fun removeKey(folder: String, path: String) { context?.removeKey(folder, path) }
    fun removeKey(path: String) { context?.removeKey(path) }
  }
}
