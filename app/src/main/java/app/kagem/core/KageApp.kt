package app.kagem.core

import app.kagem.live.Live
import android.os.Bundle
import android.content.Intent
import android.app.ActivityManager
import android.app.Application
import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.kagem.engine.Engine
import app.kagem.engine.Tmdb
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.lagradost.cloudstream3.CloudStreamApp
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.insecureApp
import com.lagradost.nicehttp.ignoreAllSSLErrors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import okhttp3.Cache
import okhttp3.OkHttpClient
import org.conscrypt.Conscrypt
import java.io.File
import java.io.IOException
import java.security.Security
import java.util.concurrent.Executors

class KageApp : Application(), ImageLoaderFactory {
  override fun attachBaseContext(base: Context) { super.attachBaseContext(base); CloudStreamApp.attach(this) }

  /** Hidden pages that sources open must never throw the user into a browser. */
  override fun startActivity(i: Intent, o: Bundle?) { if (!Popups.stops(i)) super.startActivity(i, o) }
  override fun startActivity(i: Intent) { if (!Popups.stops(i)) super.startActivity(i) }
  override fun onCreate() {
    super.onCreate()
    Guard.start()
    runCatching { Security.insertProviderAt(Conscrypt.newProvider(), 1) }
    Errors.open(this); Prefs.open(this); Device.open(this); Db.open(this); Tmdb.open(this)
    app.baseClient = client(this)
    insecureApp.baseClient = app.baseClient.newBuilder().ignoreAllSSLErrors().build()
    // Whoever already uses the app is not asked to begin again.
    if (!Prefs.setup && (Db.exts().isNotEmpty() || Db.repos().isNotEmpty() || Db.recent(1).isNotEmpty() || Db.favs().isNotEmpty() || Live.lists().isNotEmpty())) Prefs.setup = true
    Device.scope.launch(Device.work) { Tmdb.tidy() }
    Engine.start(this)
  }

  /** The device runs short of memory: unseen pages and pictures go first. */
  override fun onTrimMemory(level: Int) { super.onTrimMemory(level); if (level == TRIM_MEMORY_RUNNING_CRITICAL || level >= TRIM_MEMORY_BACKGROUND) Strays.drop() }

  /** Images take a share of this device's memory, never a fixed size. */
  override fun newImageLoader() = ImageLoader.Builder(this)
    .okHttpClient { app.baseClient.newBuilder().cache(null).build() }
    .memoryCache { MemoryCache.Builder(this).maxSizePercent(if (Device.tv) 0.12 else 0.18).build() }
    .diskCache { DiskCache.Builder().directory(File(cacheDir, "img")).maxSizePercent(0.02).build() }
    .allowRgb565(Device.tv).crossfade(!Device.tv).build()

  private fun client(ctx: Context) = OkHttpClient.Builder()
    .addInterceptor { c -> try { c.proceed(c.request()) } catch (e: IOException) { throw e } catch (e: Throwable) { throw IOException(e) } }
    .dns(Names).cache(Cache(File(ctx.cacheDir, "http"), 40L shl 20)).build()
}

/** IPv4 first: many home networks announce an IPv6 that does not work, and every request would wait for it. */
private object Names : okhttp3.Dns { override fun lookup(hostname: String) = okhttp3.Dns.SYSTEM.lookup(hostname).sortedBy { if (it is java.net.Inet4Address) 0 else 1 } }

/** What this device is and how much of it the app may use. */
object Device {
  private var detected = false
  private var heapMb = 128
  var tv by mutableStateOf(false); private set
  /** Only the video is shown now, in Android's small window. */
  var small by mutableStateOf(false)
  private val cores = Runtime.getRuntime().availableProcessors()
  /** Background work gets at most half of the processor, so the screen and the remote always have room. */
  val ask = pool((cores / 2).coerceAtLeast(2), "kage-ask", android.os.Process.THREAD_PRIORITY_BACKGROUND)
  /** The app's own short work (database, files) never waits behind a slow source. */
  val work = pool(2, "kage-work", android.os.Process.THREAD_PRIORITY_DEFAULT + 2)
  private fun pool(n: Int, name: String, level: Int) = Executors.newFixedThreadPool(n) { r -> Thread({ android.os.Process.setThreadPriority(level); r.run() }, name) }.asCoroutineDispatcher()
  val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
  /** Sources asked together: two by two on TV, all of them on phones and tablets. */
  val askTogether get() = if (tv) 2 else 64
  val rowsTogether get() = if (tv) 2 else 4
  val videoBuffer get() = heapMb * 1024 * 1024 / 100 * 30

  fun open(c: Context) {
    val pm = c.packageManager
    detected = (c.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
      pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK) || !pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)
    heapMb = (c.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).largeMemoryClass
    refresh()
  }
  fun refresh() { tv = when (Prefs.device) { "tv" -> true; "phone" -> false; else -> detected } }
}

/** Pictures, saved pages and web answers; lists, history and extensions are not touched. */
@OptIn(coil.annotation.ExperimentalCoilApi::class) fun clearCache() {
  val c = CloudStreamApp.context ?: return
  coil.Coil.imageLoader(c).let { it.memoryCache?.clear(); it.diskCache?.clear() }
  runCatching { app.baseClient.cache?.evictAll() }
  File(c.cacheDir, "tmdb").listFiles()?.forEach { it.delete() }
  Db.clearPages()
}
