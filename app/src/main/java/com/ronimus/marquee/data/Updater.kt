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
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException

data class UpdateInfo(val versionName: String, val versionCode: Int, val assetUrl: String, val sizeBytes: Long, val sha256: String? = null)

/**
 * Self-update from the GitHub repo's "latest" release. CI names that release
 * "Marquee <version>-build.<run>" and sets versionCode = 100 + run, so the run number tells us
 * whether it's newer. A read-only token is optional for private repositories.
 */
class Updater(private val context: Context, private val http: OkHttpClient) {
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable private data class Asset(val url: String, val name: String, val size: Long = 0, @SerialName("browser_download_url") val browserUrl: String = "", val digest: String? = null)
    @Serializable private data class Release(val name: String = "", @SerialName("tag_name") val tag: String = "", val assets: List<Asset> = emptyList())

    suspend fun check(token: String): UpdateInfo? = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("https://api.github.com/repos/$REPO/releases/tags/latest")
            .apply { if (token.isNotBlank()) header("Authorization", "Bearer $token") }
            .header("Accept", "application/vnd.github+json")
            .build()
        val release = http.newCall(req).execute().use { resp ->
            when (resp.code) {
                401, 403 -> throw IOException("GitHub denied access or rate limited the request")
                404 -> throw IOException("No release found (or the token can't see the repo)")
            }
            if (!resp.isSuccessful) throw IOException("GitHub ${resp.code}")
            json.decodeFromString(Release.serializer(), resp.body!!.string())
        }
        val run = Regex("""build\.(\d+)""").find(release.name)?.groupValues?.get(1)?.toIntOrNull() ?: return@withContext null
        if (run !in 1..(Int.MAX_VALUE - 100)) throw IOException("Invalid release build number")
        val code = 100 + run
        val asset = release.assets.firstOrNull { it.name == "marquee.apk" } ?: return@withContext null
        if (code <= BuildConfig.VERSION_CODE) return@withContext null
        val url = if (token.isBlank()) asset.browserUrl else asset.url
        if (url.isBlank()) throw IOException("Release APK download URL missing")
        val digest = asset.digest?.let { UpdateIntegrity.parseDigest(it) }
        UpdateInfo(release.name.removePrefix("Marquee "), code, url, asset.size, digest)
    }

    /** Downloads the APK and hands it to Android's installer; the user confirms on screen. */
    suspend fun downloadAndInstall(token: String, info: UpdateInfo, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val url = info.assetUrl.toHttpUrlOrNull() ?: throw IOException("Invalid update URL")
        check(url.isHttps && ((url.host == "api.github.com" && url.encodedPath.startsWith("/repos/$REPO/releases/assets/")) ||
            (url.host == "github.com" && url.encodedPath.startsWith("/$REPO/releases/download/")))) { "Unexpected update source" }
        val file = File.createTempFile("marquee-update-", ".apk", context.cacheDir)
        try {
        val req = Request.Builder()
            .url(info.assetUrl)
            .apply { if (token.isNotBlank()) header("Authorization", "Bearer $token") }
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
                        coroutineContext.ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        done += n
                        if (info.sizeBytes > 0 && done > info.sizeBytes) throw IOException("APK exceeds expected size")
                        out.write(buf, 0, n)
                        if (total > 0) onProgress(done.toFloat() / total)
                    }
                }
            }
        }

        if (info.sizeBytes > 0 && file.length() != info.sizeBytes) throw IOException("Incomplete APK download")
        if (info.sha256 != null && !UpdateIntegrity.matches(file, info.sha256)) throw IOException("APK SHA-256 verification failed")
        val signingFlag = if (Build.VERSION.SDK_INT >= 28) android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES else android.content.pm.PackageManager.GET_SIGNATURES
        @Suppress("DEPRECATION")
        val archive = context.packageManager.getPackageArchiveInfo(file.absolutePath, signingFlag)
            ?: throw IOException("Downloaded file is not a valid APK")
        @Suppress("DEPRECATION")
        val version = if (Build.VERSION.SDK_INT >= 28) archive.longVersionCode else archive.versionCode.toLong()
        if (archive.packageName != context.packageName || version != info.versionCode.toLong() || version <= BuildConfig.VERSION_CODE.toLong()) {
            throw IOException("Downloaded APK package or version does not match the update")
        }
        @Suppress("DEPRECATION")
        val installed = context.packageManager.getPackageInfo(context.packageName, signingFlag)
        @Suppress("DEPRECATION")
        fun signerSet(p: android.content.pm.PackageInfo): Set<String> {
            val signatures = if (Build.VERSION.SDK_INT >= 28) p.signingInfo?.apkContentsSigners else p.signatures
            return signatures.orEmpty().map { UpdateIntegrity.hex(java.security.MessageDigest.getInstance("SHA-256").digest(it.toByteArray())) }.toSet()
        }
        val currentSigners = signerSet(installed)
        if (currentSigners.isEmpty() || currentSigners != signerSet(archive)) throw IOException("Update signing certificate differs from the installed app")
        // Android PackageInstaller independently verifies APK signatures and update compatibility.
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val sessionId = installer.createSession(params)
        try {
        installer.openSession(sessionId).use { session ->
            session.openWrite("marquee.apk", 0, file.length()).use { out ->
                file.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val pi = PendingIntent.getBroadcast(context, sessionId, Intent(context, InstallResultReceiver::class.java), flags)
            session.commit(pi.intentSender)
        }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(sessionId) }
            throw e
        }
        } finally { file.delete() }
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
