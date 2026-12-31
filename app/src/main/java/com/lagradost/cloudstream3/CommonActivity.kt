package com.lagradost.cloudstream3

import android.app.Activity
import android.widget.Toast
import java.lang.ref.WeakReference

object CommonActivity {
  private var ref = WeakReference<Activity>(null)
  var activity: Activity?
    get() = ref.get()
    set(value) { ref = WeakReference(value) }

  fun showToast(message: String?, duration: Int? = null) = showToast(activity, message, duration)
  fun showToast(message: Int, duration: Int? = null) { activity?.let { showToast(it, it.getString(message), duration) } }
  fun showToast(act: Activity?, message: Int, duration: Int? = null) { act?.let { showToast(it, it.getString(message), duration) } }
  fun showToast(act: Activity?, message: String?, duration: Int? = null) {
    if (act == null || message == null) return
    act.runOnUiThread { runCatching { Toast.makeText(act, message, duration ?: Toast.LENGTH_SHORT).show() } }
  }
}
