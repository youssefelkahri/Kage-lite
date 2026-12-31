package com.lagradost.cloudstream3.utils

import java.util.concurrent.CopyOnWriteArraySet

class Event<T> {
  private val listeners = CopyOnWriteArraySet<(T) -> Unit>()
  val size: Int get() = listeners.size
  operator fun plusAssign(observer: (T) -> Unit) { listeners += observer }
  operator fun minusAssign(observer: (T) -> Unit) { listeners -= observer }
  operator fun invoke(value: T) { listeners.forEach { runCatching { it(value) } } }
}
