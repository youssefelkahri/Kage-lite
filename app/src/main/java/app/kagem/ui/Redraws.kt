package app.kagem.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import app.kagem.BuildConfig
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** How often a piece of the screen was composed. Only a debug build counts; in the release nothing of this is left. */
object Redraws {
  private val all = ConcurrentHashMap<String, AtomicInteger>()
  fun hit(name: String) { all.getOrPut(name) { AtomicInteger() }.incrementAndGet() }
  /** What was counted since the last call. */
  fun take(): Map<String, Int> = all.mapValues { it.value.getAndSet(0) }.filterValues { it > 0 }.toSortedMap()
}
@Composable internal inline fun Count(name: String) { if (BuildConfig.DEBUG) SideEffect { Redraws.hit(name) } }
