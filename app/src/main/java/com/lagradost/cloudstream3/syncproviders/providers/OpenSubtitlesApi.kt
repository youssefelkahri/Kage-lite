package com.lagradost.cloudstream3.syncproviders.providers

/** Some extensions only borrow these request headers. */
class OpenSubtitlesApi {
  companion object {
    @JvmStatic val headers: Map<String, String> = mapOf("user-agent" to "KageM v0.1", "Accept" to "application/json")
  }
}
