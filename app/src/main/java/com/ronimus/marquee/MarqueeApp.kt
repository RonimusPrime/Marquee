package com.ronimus.marquee

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.ronimus.marquee.smb.SmbImageFetcher
import com.ronimus.marquee.data.LibraryRepository
import com.ronimus.marquee.data.SettingsStore
import com.ronimus.marquee.data.UserStateStore
import com.ronimus.marquee.smb.SmbPool
import com.ronimus.marquee.stream.LocalStreamServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Process-wide singletons. Small enough that a DI framework would be overhead. */
class AppContainer(app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = SettingsStore(app)
    val smb = SmbPool { host -> settings.credentialsFor(host) }
    val local = com.ronimus.marquee.smb.LocalFs(app) { id ->
        settings.current.sources.firstOrNull { it.id == id }?.treeUri?.takeIf { it.isNotBlank() }?.let(android.net.Uri::parse)
    }
    val fs = com.ronimus.marquee.smb.MediaFs(smb, local)
    val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
    val library = LibraryRepository(app.filesDir, smb, settings, http, fs)
    val userState = UserStateStore(app.filesDir, smb, settings, scope)
    val streamServer = LocalStreamServer(fs)
    val updater = com.ronimus.marquee.data.Updater(app, http)
    val trakt = com.ronimus.marquee.data.TraktSync(http, settings, library, userState, scope)
    val backup = com.ronimus.marquee.data.BackupManager(smb, settings, library, scope).also { it.startAutoBackup() }
}

class MarqueeApp : Application(), ImageLoaderFactory {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        installCrashRecorder()
        container = AppContainer(this)
        ArtworkWarmer(this, container).start()
        com.ronimus.marquee.data.WatchNext(this, container.library, container.userState).start(container.scope)
    }

    /**
     * Saves the stack trace of a crash so the next launch can show it. Sideloaded builds have no
     * Play Console, and adb logcat isn't practical on a TV.
     */
    private fun installCrashRecorder() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val trace = java.io.StringWriter().also { error.printStackTrace(java.io.PrintWriter(it)) }.toString()
                java.io.File(filesDir, CRASH_FILE).writeText(
                    "Marquee ${BuildConfig.VERSION_NAME} · Android ${android.os.Build.VERSION.RELEASE} · ${android.os.Build.MODEL}\n" +
                        "Thread: ${thread.name}\n\n$trace",
                )
            }
            previous?.uncaughtException(thread, error)
        }
    }

    companion object {
        const val CRASH_FILE = "last_crash.txt"
    }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .components { add(SmbImageFetcher.Factory(container.fs)) }
        .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.25).build() }
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve("artwork")).maxSizeBytes(512L * 1024 * 1024).build() }
        // TMDB serves short cache headers; posters never change, so keep them regardless.
        .respectCacheHeaders(false)
        // OkHttp allows 5 parallel requests per host by default; every poster comes from one TMDB host.
        .okHttpClient {
            OkHttpClient.Builder()
                .dispatcher(okhttp3.Dispatcher().apply { maxRequests = 48; maxRequestsPerHost = 24 })
                .build()
        }
        .crossfade(150)
        .build()
}
