package com.ronimus.marquee.data

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import com.ronimus.marquee.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException

data class UpdateInfo(val versionName: String, val versionCode: Int, val assetUrl: String, val sizeBytes: Long)

/**
 * Self-update from the private GitHub repo's "latest" release. CI names that release
 * "Marquee <version>-build.<run>" and sets versionCode = 100 + run, so the run number tells us
 * whether it's newer. Needs a read-only token because the repo is private.
 */
class Updater(private val context: Context, private val http: OkHttpClient) {
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable private data class Asset(val url: String, val name: String, val size: Long = 0)
    @Serializable private data class Release(val name: String = "", @SerialName("tag_name") val tag: String = "", val assets: List<Asset> = emptyList())

    suspend fun check(token: String): UpdateInfo? = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("https://api.github.com/repos/$REPO/releases/tags/latest")
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .build()
        val release = http.newCall(req).execute().use { resp ->
            when (resp.code) {
                401, 403 -> throw IOException("GitHub rejected the token")
                404 -> throw IOException("No release found (or the token can't see the repo)")
            }
            if (!resp.isSuccessful) throw IOException("GitHub ${resp.code}")
            json.decodeFromString(Release.serializer(), resp.body!!.string())
        }
        val run = Regex("""build\.(\d+)""").find(release.name)?.groupValues?.get(1)?.toIntOrNull() ?: return@withContext null
        val code = 100 + run
        val asset = release.assets.firstOrNull { it.name.endsWith(".apk") } ?: return@withContext null
        if (code <= BuildConfig.VERSION_CODE) return@withContext null
        UpdateInfo(release.name.removePrefix("Marquee "), code, asset.url, asset.size)
    }

    /** Downloads the APK and hands it to Android's installer; the user confirms on screen. */
    suspend fun downloadAndInstall(token: String, info: UpdateInfo, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val file = File(context.cacheDir, "update.apk")
        val req = Request.Builder()
            .url(info.assetUrl)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/octet-stream")
            .build()
        // GitHub redirects to a signed storage URL; OkHttp follows it and drops the token for the new host.
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("Download failed (${resp.code})")
            val body = resp.body!!
            val total = body.contentLength().takeIf { it > 0 } ?: info.sizeBytes
            body.byteStream().use { input ->
                file.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0) onProgress(done.toFloat() / total)
                    }
                }
            }
        }

        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val sessionId = installer.createSession(params)
        installer.openSession(sessionId).use { session ->
            session.openWrite("marquee.apk", 0, file.length()).use { out ->
                file.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val pi = PendingIntent.getBroadcast(context, sessionId, Intent(context, InstallResultReceiver::class.java), flags)
            session.commit(pi.intentSender)
        }
    }

    companion object {
        const val REPO = "RonimusPrime/Marquee"
    }
}

/** Receives the installer's status; shows Android's confirmation screen when it asks for one. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else intent.getParcelableExtra(Intent.EXTRA_INTENT)
                confirm?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            PackageInstaller.STATUS_SUCCESS -> Log.i("Updater", "update installed")
            else -> Log.w("Updater", "install failed: $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
        }
    }
}
