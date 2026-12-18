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
import kotlinx.coroutines.launch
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
    val remote = com.ronimus.marquee.data.RemoteLink(app, settings, scope)

    /** Rescans about a minute and a half after the NAS last reported a change (copies report many). */
    val playbackActive = kotlinx.coroutines.flow.MutableStateFlow(false)
    private val changeLock = Any()
    private val dirtySources = mutableSetOf<String>()
    private var fullScanRequested = false
    private var lastChange = 0L
    private var pendingRescan: kotlinx.coroutines.Job? = null
    val watcher = com.ronimus.marquee.smb.FolderWatcher(scope, settings::credentialsFor) { rescanSoon(it.id) }
    fun rescanSoon(sourceId: String? = null) {
        synchronized(changeLock) {
            if (sourceId == null) fullScanRequested = true else dirtySources += sourceId
            lastChange = android.os.SystemClock.elapsedRealtime()
            if (pendingRescan?.isActive == true) return
            pendingRescan = scope.launch(Dispatchers.IO) {
                while (true) {
                    val wait = synchronized(changeLock) {
                        (90_000L - (android.os.SystemClock.elapsedRealtime() - lastChange)).coerceAtLeast(0L)
                    }
                    if (wait > 0) { kotlinx.coroutines.delay(wait); continue }
                    if (playbackActive.value || library.isScanning) { kotlinx.coroutines.delay(5_000); continue }
                    val batch = synchronized(changeLock) {
                        if (android.os.SystemClock.elapsedRealtime() - lastChange < 90_000L) null
                        else {
                            val ids = if (fullScanRequested) emptySet() else dirtySources.toSet()
                            dirtySources.clear()
                            fullScanRequested = false
                            ids
                        }
                    } ?: continue
                    try {
                        library.scan(batch.takeIf { it.isNotEmpty() }, waitForCurrent = true)
                        userState.syncNow()
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        android.util.Log.w("Marquee", "rescan after NAS change failed", e)
                    }
                    synchronized(changeLock) {
                        if (dirtySources.isEmpty() && !fullScanRequested) {
                            pendingRescan = null
                            return@launch
                        }
                    }
                }
            }
        }
    }
    val offline = com.ronimus.marquee.data.OfflineStore(app, fs, scope, playbackActive = { playbackActive.value }) { settings.current.downloadFolder.ifEmpty { null } }
    val updater = com.ronimus.marquee.data.Updater(app, http)
    val trakt = com.ronimus.marquee.data.TraktSync(http, settings, library, userState, scope)
    val backup = com.ronimus.marquee.data.BackupManager(smb, settings, library, scope, playbackActive).also { it.startAutoBackup() }
}

class MarqueeApp : Application(), ImageLoaderFactory {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        installCrashRecorder()
        recordPreviousExit()
        container = AppContainer(this)
        ArtworkWarmer(this, container).start()
        com.ronimus.marquee.data.WatchNext(this, container.library, container.userState).start(container.scope)
        com.ronimus.marquee.data.HomeChannel(this, container.library, container.userState, container.settings).start(container.scope)
    }

    /**
     * Saves the stack trace of a crash so the next launch can show it. Sideloaded builds have no
     * Play Console, and adb logcat isn't practical on a TV.
     */
    /**
     * A freeze (ANR), an out-of-memory kill or a native crash never reaches the handler below. Android 11+
     * keeps the reason the process last ended, with the stuck threads' stacks for an ANR: copy the
     * newest such record we haven't reported yet into the crash file, so the next launch shows it.
     */
    private fun recordPreviousExit() {
        if (android.os.Build.VERSION.SDK_INT < 30) return
        runCatching {
            val am = getSystemService(android.app.ActivityManager::class.java) ?: return
            val prefs = getSharedPreferences("exit_reasons", MODE_PRIVATE)
            val seen = prefs.getLong("reported_ts", 0L)
            val interesting = setOf(
                android.app.ApplicationExitInfo.REASON_ANR, android.app.ApplicationExitInfo.REASON_LOW_MEMORY,
                android.app.ApplicationExitInfo.REASON_CRASH_NATIVE, android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE,
                android.app.ApplicationExitInfo.REASON_INITIALIZATION_FAILURE,
            )
            val dayAgo = System.currentTimeMillis() - 2 * 24 * 3600_000L
            val info = am.getHistoricalProcessExitReasons(packageName, 0, 10)
                .filter { it.reason in interesting && it.timestamp > seen && it.timestamp > dayAgo }
                .maxByOrNull { it.timestamp } ?: return
            prefs.edit().putLong("reported_ts", info.timestamp).apply()
            if (java.io.File(filesDir, CRASH_FILE).exists()) return // a Java crash is already waiting to be shown
            val reason = when (info.reason) {
                android.app.ApplicationExitInfo.REASON_ANR -> "Froze (not responding)"
                android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> "Stopped: out of memory"
                android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> "Native crash"
                android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "Stopped: too much CPU/memory"
                else -> "Failed to start"
            }
            val trace = if (info.reason == android.app.ApplicationExitInfo.REASON_ANR)
                info.traceInputStream?.bufferedReader()?.use { it.readText() }?.let(::mainThreadOf) else null
            val whenText = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date(info.timestamp))
            java.io.File(filesDir, CRASH_FILE).writeText(
                "$reason at $whenText\nMarquee ${BuildConfig.VERSION_NAME} · Android ${android.os.Build.VERSION.RELEASE} · ${android.os.Build.MODEL}\n" +
                    com.ronimus.marquee.data.ReportNames.captureLine(java.time.Instant.ofEpochMilli(info.timestamp)) + "\n" +
                    "Memory at exit: ${info.pss / 1024} MB · ${info.description ?: ""}\n\n" + (trace ?: "(no thread dump)"),
            )
        }
    }

    /** From an ANR dump, the main thread's stack (what it was stuck on), then the other Marquee frames. */
    private fun mainThreadOf(dump: String): String {
        val lines = dump.lines()
        val start = lines.indexOfFirst { it.startsWith("\"main\"") }
        val main = if (start < 0) emptyList() else lines.drop(start).takeWhile { it.isNotBlank() }.take(60)
        val ours = lines.filter { "com.ronimus.marquee" in it }.distinct().take(40)
        return (main + listOf("", "-- Marquee frames on other threads --") + ours).joinToString("\n")
    }

    private fun installCrashRecorder() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val trace = java.io.StringWriter().also { error.printStackTrace(java.io.PrintWriter(it)) }.toString()
                java.io.File(filesDir, CRASH_FILE).writeText(
                    "Marquee ${BuildConfig.VERSION_NAME} · Android ${android.os.Build.VERSION.RELEASE} · ${android.os.Build.MODEL}\n" +
                        com.ronimus.marquee.data.ReportNames.captureLine() + "\n" +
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
        .memoryCache {
            val lowRam = getSystemService(android.app.ActivityManager::class.java)?.isLowRamDevice == true
            MemoryCache.Builder(this).maxSizePercent(if (lowRam) 0.15 else 0.25).build()
        }
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve("artwork")).maxSizeBytes(512L * 1024 * 1024).build() }
        // TMDB serves short cache headers; posters never change, so keep them regardless.
        .respectCacheHeaders(false)
        // OkHttp allows 5 parallel requests per host by default; every poster comes from one TMDB host.
        .okHttpClient {
            OkHttpClient.Builder()
                .dispatcher(okhttp3.Dispatcher().apply { maxRequests = 16; maxRequestsPerHost = 8 })
                .build()
        }
        .crossfade(150)
        .build()
}
