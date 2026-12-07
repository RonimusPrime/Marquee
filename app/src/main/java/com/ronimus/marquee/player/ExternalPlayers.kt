package com.ronimus.marquee.player

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Parcelable

/** Which player opens a video. [ASK] shows a picker of the installed ones each time. */
enum class PlayerChoice(val label: String) {
    BUILT_IN("Built-in"),
    VLC("VLC"),
    MX("MX Player"),
    JUST("Just Player"),
    /** A specific installed app chosen by package (Nova, Kodi, mpv, …). */
    APP("App"),
    OTHER("Ask Android each time"),
    ASK("Ask every time"),
}

/** One entry in a player picker: [pkg] is set only for [PlayerChoice.APP]. */
data class PlayerOption(val choice: PlayerChoice, val pkg: String = "", val label: String = choice.label)

data class VideoApp(val pkg: String, val label: String)

data class ExternalLaunch(val intent: Intent, val player: PlayerChoice)

/** What an external player reported back. Null fields mean the player didn't say. */
data class ExternalResult(val positionMs: Long?, val durationMs: Long?, val completed: Boolean)

/**
 * Intent contracts for external players. Both conventions are documented by the players:
 * VLC — https://wiki.videolan.org/Android_Player_Intents/ ;
 * MX Player — https://mx.j2inter.com/api (Just Player implements the MX extras).
 */
object ExternalPlayers {
    const val VLC_PACKAGE = "org.videolan.vlc"
    private const val VLC_ACTIVITY = "org.videolan.vlc.gui.video.VideoPlayerActivity"
    private val MX_PACKAGES = listOf("com.mxtech.videoplayer.pro", "com.mxtech.videoplayer.ad")
    const val JUST_PACKAGE = "com.brouken.player"

    fun installed(context: Context): List<PlayerChoice> = buildList {
        if (isInstalled(context, VLC_PACKAGE)) add(PlayerChoice.VLC)
        if (MX_PACKAGES.any { isInstalled(context, it) }) add(PlayerChoice.MX)
        if (isInstalled(context, JUST_PACKAGE)) add(PlayerChoice.JUST)
    }

    /** Every installed app that opens video, minus Marquee itself and the players handled above. */
    fun otherVideoApps(context: Context): List<VideoApp> {
        val probe = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("http://127.0.0.1/probe.mkv"), "video/*")
        val pm = context.packageManager
        @Suppress("DEPRECATION")
        val list = if (Build.VERSION.SDK_INT >= 33) pm.queryIntentActivities(probe, PackageManager.ResolveInfoFlags.of(0))
        else pm.queryIntentActivities(probe, 0)
        val known = setOf(context.packageName, VLC_PACKAGE, JUST_PACKAGE) + MX_PACKAGES
        return list.map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
            .filter { it.first !in known }
            .distinctBy { it.first }
            .map { VideoApp(it.first, it.second) }
            .sortedBy { it.label.lowercase() }
    }

    /** Built-in (optional), the known players that are installed, then every other video app. */
    fun options(context: Context, includeBuiltIn: Boolean, includeAsk: Boolean): List<PlayerOption> = buildList {
        if (includeBuiltIn) add(PlayerOption(PlayerChoice.BUILT_IN))
        installed(context).forEach { add(PlayerOption(it)) }
        otherVideoApps(context).forEach { add(PlayerOption(PlayerChoice.APP, it.pkg, it.label)) }
        add(PlayerOption(PlayerChoice.OTHER))
        if (includeAsk) add(PlayerOption(PlayerChoice.ASK))
    }

    fun isAvailable(context: Context, choice: PlayerChoice): Boolean = when (choice) {
        PlayerChoice.VLC -> isInstalled(context, VLC_PACKAGE)
        PlayerChoice.MX -> MX_PACKAGES.any { isInstalled(context, it) }
        PlayerChoice.JUST -> isInstalled(context, JUST_PACKAGE)
        else -> true
    }

    private fun isInstalled(context: Context, pkg: String): Boolean = try {
        if (Build.VERSION.SDK_INT >= 33) context.packageManager.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
        else @Suppress("DEPRECATION") context.packageManager.getPackageInfo(pkg, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    /**
     * @param video loopback http:// URL from LocalStreamServer.
     * @param subtitles loopback URLs for sidecar subtitle files.
     */
    fun intent(
        context: Context,
        choice: PlayerChoice,
        video: Uri,
        title: String,
        startMs: Long,
        mime: String,
        subtitles: List<Uri>,
        appPackage: String = "",
    ): ExternalLaunch? {
        val base = Intent(Intent.ACTION_VIEW).setDataAndType(video, mime)
        return when (choice) {
            PlayerChoice.VLC -> {
                base.component = ComponentName(VLC_PACKAGE, VLC_ACTIVITY)
                base.putExtra("title", title)
                base.putExtra("from_start", startMs == 0L)
                if (startMs > 0) base.putExtra("position", startMs)
                subtitles.firstOrNull()?.let { base.putExtra("subtitles_location", it.toString()) }
                ExternalLaunch(base, choice)
            }
            PlayerChoice.MX, PlayerChoice.JUST, PlayerChoice.APP -> {
                // Unknown apps get the MX-style extras too: most players either honour or ignore them.
                val pkg = when (choice) {
                    PlayerChoice.JUST -> JUST_PACKAGE
                    PlayerChoice.APP -> appPackage.ifEmpty { return null }
                    else -> MX_PACKAGES.firstOrNull { isInstalled(context, it) } ?: return null
                }
                base.setPackage(pkg)
                base.putExtra("title", title)
                base.putExtra("return_result", true)
                if (startMs > 0) base.putExtra("position", startMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                if (subtitles.isNotEmpty()) {
                    base.putExtra("subs", subtitles.toTypedArray<Parcelable>())
                    base.putExtra("subs.enable", arrayOf<Parcelable>(subtitles.first()))
                }
                ExternalLaunch(base, choice)
            }
            PlayerChoice.OTHER -> ExternalLaunch(Intent.createChooser(base, "Play with"), choice)
            PlayerChoice.BUILT_IN, PlayerChoice.ASK -> null
        }
    }

    fun parseResult(choice: PlayerChoice, data: Intent?): ExternalResult {
        if (data == null) return ExternalResult(null, null, false)
        return when (choice) {
            PlayerChoice.VLC -> {
                val pos = data.getLongExtra("extra_position", -1L).takeIf { it >= 0 }
                val dur = data.getLongExtra("extra_duration", -1L).takeIf { it > 0 }
                ExternalResult(pos, dur, completed = false)
            }
            PlayerChoice.MX, PlayerChoice.JUST, PlayerChoice.APP -> {
                val pos = data.getIntExtra("position", -1).takeIf { it >= 0 }?.toLong()
                    ?: data.getLongExtra("extra_position", -1L).takeIf { it >= 0 }
                val dur = data.getIntExtra("duration", -1).takeIf { it > 0 }?.toLong()
                    ?: data.getLongExtra("extra_duration", -1L).takeIf { it > 0 }
                ExternalResult(pos, dur, completed = data.getStringExtra("end_by") == "playback_completion")
            }
            else -> ExternalResult(null, null, false)
        }
    }

    fun launch(context: Context, launch: ExternalLaunch, starter: (Intent) -> Unit): Boolean = try {
        starter(launch.intent)
        true
    } catch (_: ActivityNotFoundException) {
        if (launch.player == PlayerChoice.VLC) {
            // Older VLC builds moved the activity; the package alone still opens it (without a result).
            runCatching { starter(Intent(launch.intent).setComponent(null).setPackage(VLC_PACKAGE)) }.isSuccess
        } else false
    } catch (_: SecurityException) {
        false
    }
}
