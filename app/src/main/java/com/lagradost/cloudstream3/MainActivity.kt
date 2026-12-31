package com.lagradost.cloudstream3

import com.lagradost.cloudstream3.utils.Event

/** Only the events extensions listen to; the real screen is app.kagem.MainActivity. */
class MainActivity {
  companion object {
    val afterPluginsLoadedEvent = Event<Boolean>()
    val mainPluginsLoadedEvent = Event<Boolean>()
    val afterRepositoryLoadedEvent = Event<Boolean>()
    val bookmarksUpdatedEvent = Event<Boolean>()
    val reloadHomeEvent = Event<Boolean>()
    val reloadLibraryEvent = Event<Boolean>()
  }
}
