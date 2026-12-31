package app.kagem.core

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The error log: what broke and when, on this device only. Addresses are cut to their host, so no account or token is written. */
object Errors {
  private const val MAX = 48_000
  private var file: File? = null
  private val LINK = Regex("(https?://)(?:[^\\s/@]*@)?([^\\s/:?#\"]+)[^\\s\"]*")
  fun open(c: Context) { file = File(c.filesDir, "errors.txt"); File(c.filesDir, "last_error.txt").delete() }

  fun clean(s: String) = s.replace(LINK, "$1$2")
  fun note(where: String, e: Throwable) { val c = generateSequence(e) { it.cause }.take(4).last(); add("$where\n${e.message ?: e.javaClass.simpleName}" + if (c !== e) "\n${c.javaClass.simpleName}: ${c.message.orEmpty()}" else "") }
  fun crash(e: Throwable) = add("CRASH ${app.kagem.BuildConfig.VERSION_NAME}\n" + e.stackTraceToString().lines().take(40).joinToString("\n"))
  @Synchronized private fun add(s: String) { val f = file ?: return; runCatching { val old = read(); if (old.substringAfter("  ").startsWith(clean(s) + "\n\n")) return; f.writeText((SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date()) + "  " + clean(s) + "\n\n" + old).take(MAX)) } }
  /** Newest first. */
  @Synchronized fun read(): String = file?.takeIf { it.exists() }?.let { runCatching { it.readText() }.getOrNull() }.orEmpty()
  @Synchronized fun clear() { file?.delete() }
}
