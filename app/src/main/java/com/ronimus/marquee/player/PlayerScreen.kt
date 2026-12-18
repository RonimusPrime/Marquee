@file:OptIn(UnstableApi::class)

package com.ronimus.marquee.player

import androidx.compose.runtime.collectAsState
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.graphics.asImageBitmap
import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.KeyEvent
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.toMutableStateList
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.effect.Brightness
import androidx.media3.effect.Contrast
import androidx.media3.effect.HslAdjustment
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import com.ronimus.marquee.MainActivity
import com.ronimus.marquee.MarqueeApp
import com.ronimus.marquee.data.FilenameParser
import com.ronimus.marquee.data.Rows
import com.ronimus.marquee.data.SubtitleIdentity
import com.ronimus.marquee.data.SubtitleDiscovery
import com.ronimus.marquee.model.Movie
import com.ronimus.marquee.model.Show
import com.ronimus.marquee.model.Title
import com.ronimus.marquee.model.VideoFile
import com.ronimus.marquee.smb.MediaReadException
import com.ronimus.marquee.smb.SmbDataSource
import com.ronimus.marquee.smb.SmbUri
import com.ronimus.marquee.ui.AppViewModel
import com.ronimus.marquee.ui.Focusable
import com.ronimus.marquee.ui.LocalIsTv
import com.ronimus.marquee.ui.PlayRequest
import com.ronimus.marquee.ui.SurfaceRaised
import com.ronimus.marquee.ui.TextDim
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
private val SUB_SIZES = listOf("Small" to 0.75f, "Normal" to 1f, "Large" to 1.3f, "Huge" to 1.7f)
private val ASPECTS = listOf(
    "Fit" to AspectRatioFrameLayout.RESIZE_MODE_FIT,
    "Zoom (crop)" to AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
    "Stretch" to AspectRatioFrameLayout.RESIZE_MODE_FILL,
    "Fill width" to AspectRatioFrameLayout.RESIZE_MODE_FIXED_WIDTH,
)
private val BOOSTS = listOf("Off" to 0, "+3 dB" to 300, "+6 dB" to 600, "+9 dB" to 900, "+12 dB" to 1200)
private val PICTURE_STEPS = listOf(0f, 0.1f, 0.2f, 0.3f, -0.3f, -0.2f, -0.1f)
private val SLEEP = listOf("Off" to 0, "15 min" to 15, "30 min" to 30, "45 min" to 45, "60 min" to 60, "90 min" to 90, "End of this video" to -1)

private enum class Panel { MAIN, SPEED, AUDIO, SUBS, SUB_SIZE, SUB_DELAY, ASPECT, EQ, BOOST, SLEEP, SUB_SEARCH, CHAPTERS, SUB_STYLE }

private val SUB_COLORS = listOf("white" to ("White" to 0xFFFFFFFF.toInt()), "yellow" to ("Yellow" to 0xFFFFE14D.toInt()), "gray" to ("Light grey" to 0xFFD8D8D8.toInt()))
private val SUB_EDGES = listOf("outline" to "Outline", "shadow" to "Shadow", "box" to "Dark box", "none" to "None")
/** Distance from the bottom of the picture, as a fraction of its height. */
private val SUB_POSITIONS = listOf("Bottom" to 0.08f, "Raised" to 0.15f, "Higher" to 0.25f)

/** Media3's caption style for the chosen colour and edge. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private fun captionStyle(color: String, edge: String): androidx.media3.ui.CaptionStyleCompat {
    val fg = SUB_COLORS.firstOrNull { it.first == color }?.second?.second ?: 0xFFFFFFFF.toInt()
    val black = 0xFF000000.toInt()
    return when (edge) {
        "shadow" -> androidx.media3.ui.CaptionStyleCompat(fg, 0, 0, androidx.media3.ui.CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW, black, null)
        "box" -> androidx.media3.ui.CaptionStyleCompat(fg, 0xB3000000.toInt(), 0, androidx.media3.ui.CaptionStyleCompat.EDGE_TYPE_NONE, black, null)
        "none" -> androidx.media3.ui.CaptionStyleCompat(fg, 0, 0, androidx.media3.ui.CaptionStyleCompat.EDGE_TYPE_NONE, black, null)
        else -> androidx.media3.ui.CaptionStyleCompat(fg, 0, 0, androidx.media3.ui.CaptionStyleCompat.EDGE_TYPE_OUTLINE, black, null)
    }
}

/** The subtitle look as the Options panel shows and changes it. */
private data class SubStyle(val color: String, val edge: String, val position: Int, val fileStyles: Boolean, val onChange: (SubStyle) -> Unit) {
    val summary: String get() = listOf(
        SUB_COLORS.firstOrNull { it.first == color }?.second?.first ?: "White",
        SUB_EDGES.firstOrNull { it.first == edge }?.second ?: "Outline",
        SUB_POSITIONS.getOrNull(position)?.first ?: "Bottom",
    ).joinToString(" · ")
}

/** State of the picture/audio adjustments, kept across items in the queue. */
private class Tweaks {
    var speed by mutableFloatStateOf(1f)
    var subSize by mutableIntStateOf(1)
    var aspect by mutableIntStateOf(0)
    var eqPreset by mutableIntStateOf(-1)
    var boost by mutableIntStateOf(0)
    var brightness by mutableFloatStateOf(0f)
    var contrast by mutableFloatStateOf(0f)
    var saturation by mutableFloatStateOf(0f)
    var sleepMinutes by mutableIntStateOf(0)
    var sleepStartedMs by mutableLongStateOf(0L)
    var night by mutableStateOf(false)
}

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(vm: AppViewModel, request: PlayRequest) {
    val context = LocalContext.current
    val activity = context.findActivity() as MainActivity
    val container = (context.applicationContext as MarqueeApp).container
    val isTv = LocalIsTv.current
    val settings = vm.settings.value
    val liveSettings by vm.settings.collectAsState()
    val title = remember(request.titleId) { vm.library.value.find(request.titleId) }
    if (title == null) {
        LaunchedEffect(Unit) { vm.back() }
        return
    }

    // Queue: a film is one item; a show plays from the chosen episode to the end, auto-advancing.
    val extraPath = request.extraPath
    val queue: List<VideoFile> = remember(request) {
        if (extraPath != null) {
            // Same NAS and share as the title's own files; only the path differs.
            val base = when (title) { is Movie -> title.file; is Show -> title.episodes.first().file }
            return@remember listOf(
                base.copy(key = "extra:${base.share}/$extraPath".lowercase(), path = extraPath, subtitles = emptyList(), nfo = null, extras = emptyList()),
            )
        }
        when (title) {
            is Movie -> listOf(title.fileFor(request.episodeKey))
            is Show -> if (request.shuffleSeed != null) Rows.shuffled(title, request.shuffleSeed).map { it.file } else {
                val start = title.episodes.firstOrNull { it.file.key == request.episodeKey } ?: title.episodes.first()
                Rows.queueFrom(title, start).map { it.file }
            }
        }
    }
    val labels: List<String> = remember(queue) {
        if (extraPath != null) return@remember listOf(title.displayTitle + " · " + com.ronimus.marquee.data.FilenameParser.extraLabel(extraPath))
        queue.map { f ->
            when (title) {
                is Show -> title.episodes.first { it.file.key == f.key }.let { "${title.displayTitle} · ${it.code}" + (it.name?.let { n -> " · $n" } ?: "") }
                is Movie -> title.displayTitle + (f.edition?.let { " · $it" } ?: "")
            }
        }
    }

    // An extra is not the film: it records no progress, no Trakt scrobble and no track choices.
    val isExtra = extraPath != null

    // Marathon: the film that follows this one in its collection, if the setting is on.
    val nextFilm: Title? = remember(request) {
        if (isExtra || title !is Movie) null
        else if (request.cinemaRemaining != null) request.cinemaRemaining.firstNotNullOfOrNull { id ->
            (vm.library.value.find(id) as? Movie)?.takeUnless { vm.userState.value.isHidden(id) }
        }
        else if (!settings.collectionAutoplay) null
        else Rows.nextInCollection(title, Rows.collectionOf(title, vm.library.value, vm.userState.value), vm.userState.value)
    }
    var nextFilmDismissed by remember { mutableStateOf(false) }
    var handedOver by remember { mutableStateOf(false) }
    fun recordProgress(fileKey: String, positionMs: Long, durationMs: Long) { if (!isExtra) vm.recordProgress(fileKey, positionMs, durationMs) }
    fun scrobble(action: String, titleId: String, fileKey: String, progress: Float) { if (!isExtra) vm.scrobble(action, titleId, fileKey, progress) }

    val tweaks = remember { Tweaks().apply { night = settings.nightMode; subSize = settings.subtitleSize.coerceIn(0, SUB_SIZES.lastIndex) } }
    // Subtitle look; saved to settings as it changes so the next video uses it too.
    var subColor by remember { mutableStateOf(settings.subtitleColor) }
    var subEdge by remember { mutableStateOf(settings.subtitleEdge) }
    var subPos by remember { mutableIntStateOf(settings.subtitlePosition.coerceIn(0, SUB_POSITIONS.lastIndex)) }
    var subFileStyles by remember { mutableStateOf(settings.subtitleUseFileStyles) }
    var panel by remember { mutableStateOf<Panel?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    var ioError by remember { mutableStateOf<String?>(null) }
    var ioRetryIntent by remember { mutableStateOf(true) }
    var controllerVisible by remember { mutableStateOf(false) }
    val audioSession = remember { Util.generateAudioSessionIdV21(context) }
    var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }
    var playingIndex by remember { mutableStateOf(0) }

    val startupTrace = remember(request) { StartupTrace() }
    val subtitleRecovery = remember(request) { SubtitleRecovery() }
    val sourceFailures = remember(request) { SourceFailureEvidence() }
    val automaticSubtitleChecks = remember(request) { mutableSetOf<String>() }

    fun eligiblePaths(file: VideoFile): List<String> =
        subtitlePathsForPlayback(file, container.offline, subtitleRecovery.excludedFor(file.key))
    val subtitleOutput = remember { SubtitleTimingOutput { key ->
        SubtitleTiming(vm.subtitleOffset(key).coerceAtLeast(0L), vm.subtitleStretch(key))
    } }
    val player = remember {
        ExoPlayer.Builder(context, renderersFactory(context, decodeAudio = settings.audioOutput == "decode", subtitleOutput = subtitleOutput).setEnableDecoderFallback(true))
            .setMediaSourceFactory(DefaultMediaSourceFactory(SmbDataSource.Factory(context, container.fs)))
            .setSeekBackIncrementMs(settings.skipSeconds * 1000L)
            .setSeekForwardIncrementMs(settings.skipSeconds * 1000L)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            // HDMI mode changes can emit AUDIO_BECOMING_NOISY during TV startup.
            // Portable devices retain the normal headphone-disconnection protection.
            .setHandleAudioBecomingNoisy(!isTv || settings.pauseOnTvAudioRouteChange)
            .build()
            .apply {
                subtitleOutput.attach(this)
                setAudioSessionId(audioSession)
                trackSelectionParameters = preferredTracks(trackSelectionParameters, settings, vm.trackMemory(request.titleId),
                    vm.subtitleTrackMemory(queue.first().key).takeUnless { isExtra })
                setMediaItems(queue.mapIndexed { i, f -> mediaItem(f, labels[i], offline = container.offline) }, 0, request.startMs)
                // Capture source identity for parser errors too; a shared error code is not evidence
                // that a failed read belongs to a subtitle. Register before prepare().
                addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
                    override fun onLoadError(
                        eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                        loadEventInfo: androidx.media3.exoplayer.source.LoadEventInfo,
                        mediaLoadData: androidx.media3.exoplayer.source.MediaLoadData,
                        error: java.io.IOException,
                        wasCanceled: Boolean,
                    ) {
                        val timeline = eventTime.timeline
                        val index = eventTime.windowIndex
                        if (index !in 0 until timeline.windowCount) return
                        val mediaId = timeline.getWindow(index, androidx.media3.common.Timeline.Window()).mediaItem.mediaId
                        sourceFailures.record(mediaId, loadEventInfo.dataSpec.uri.toString(), error)
                    }
                })
                // Capture even synchronous startup events, before the view is bound.
                addListener(object : Player.Listener {
                    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                        startupTrace.add("playWhenReady=$playWhenReady reason=$reason" + when (reason) {
                            Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY -> " (audio route changed)"
                            Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS -> " (audio focus lost)"
                            Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST -> " (user request)"
                            else -> ""
                        })
                    }
                    override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
                        startupTrace.add("suppression=$playbackSuppressionReason")
                    }
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        startupTrace.add("isPlaying=$isPlaying")
                    }
                    override fun onPlaybackStateChanged(state: Int) {
                        startupTrace.add("state=$state")
                    }
                    override fun onPlayerError(error: PlaybackException) {
                        startupTrace.add("error=${error.errorCodeName}")
                    }
                    override fun onCues(cueGroup: androidx.media3.common.text.CueGroup) {
                        startupTrace.recordCues(cueGroup.cues.size, cueGroup.cues.count { it.bitmap != null })
                    }
                })
                startupTrace.add("requesting autoplay; route-pause=${!isTv || settings.pauseOnTvAudioRouteChange}")
                playWhenReady = true
                prepare()
            }
    }

    val playerScope = androidx.compose.runtime.rememberCoroutineScope()
    DisposableEffect(player) {
        container.playbackActive.value = true
        onDispose { container.playbackActive.value = false }
    }

    // Scrubbing (Left/Right with the controls hidden): presses move a preview marker with a thumbnail;
    // the seek happens ~0.8 s after the last press, or at once on OK. A run of presses speeds up.
    var scrubTarget by remember { mutableStateOf<Long?>(null) }
    var scrubCommit by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var scrubStreak by remember { mutableStateOf(0) }
    var scrubLastMs by remember { mutableStateOf(0L) }
    var scrubDir by remember { mutableStateOf(0) }
    var thumbs by remember { mutableStateOf<Pair<String, SeekThumbnails>?>(null) }
    DisposableEffect(Unit) { onDispose { thumbs?.second?.close() } }

    fun thumbsForCurrent(): SeekThumbnails? {
        val f = queue.getOrNull(player.currentMediaItemIndex) ?: return null
        thumbs?.takeIf { it.first == f.key }?.let { return it.second }
        thumbs?.second?.close()
        return SeekThumbnails(context, f) {
            container.offline.localVideoUri(f.key)?.toString()
                ?: container.streamServer.urlFor(f.host, f.share, f.path).toString()
        }.also { thumbs = f.key to it }
    }

    fun commitScrub() {
        scrubCommit?.cancel(); scrubCommit = null
        scrubTarget?.let { player.seekTo(it) }
        scrubTarget = null
    }

    fun scrub(dir: Int) {
        val dur = player.duration
        if (dur == C.TIME_UNSET || dur <= 0) {
            if (dir > 0) player.seekForward() else player.seekBack()
            toast = "${if (dir > 0) "+" else "−"}${settings.skipSeconds}s  ${fmt(player.currentPosition)}"
            return
        }
        val now = android.os.SystemClock.uptimeMillis()
        scrubStreak = if (now - scrubLastMs < 900 && dir == scrubDir) scrubStreak + 1 else 1
        scrubLastMs = now; scrubDir = dir
        val mult = when { scrubStreak < 4 -> 1; scrubStreak < 8 -> 3; scrubStreak < 14 -> 6; else -> 12 }
        val base = scrubTarget ?: player.currentPosition
        scrubTarget = (base + dir * settings.skipSeconds * 1000L * mult).coerceIn(0L, dur - 1000L)
        thumbsForCurrent()
        scrubCommit?.cancel()
        scrubCommit = playerScope.launch { kotlinx.coroutines.delay(800); commitScrub() }
    }

    // Delays and progressive stretch operate on all subtitle cue types. Earlier-than-source
    // timing still needs a shifted sidecar because future embedded cues may not be decoded yet.
    var subOffsetMs by remember { mutableLongStateOf(vm.subtitleOffset(queue.first().key).coerceIn(-SubtitleTiming.MAX_DELAY_MS, SubtitleTiming.MAX_DELAY_MS)) }
    var subStretchBps by remember { mutableIntStateOf(vm.subtitleStretch(queue.first().key).coerceIn(0, SubtitleTiming.MAX_STRETCH_BPS)) }
    var shiftJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val shiftedItems = remember { mutableMapOf<Int, Long>() }
    val subtitleFiles = remember(queue) { queue.toMutableStateList() }
    val loadedSubtitlePaths = remember(queue) { queue.map(::eligiblePaths).toMutableList() }
    var visibleTracks by remember(player) { mutableStateOf(player.currentTracks) }
    var pendingSubtitleLoad by remember { mutableStateOf<Pair<Int, Set<String>>?>(null) }
    var subtitleRefreshStatus by remember { mutableStateOf("Not refreshed yet") }
    var refreshJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    fun checkSubtitleLoad(tracks: Tracks) {
        val pending = pendingSubtitleLoad ?: return
        if (player.currentMediaItemIndex != pending.first) return
        val available = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }.flatMap { g ->
            (0 until g.length).filter { g.isTrackSupported(it) }.mapNotNull { SubtitleIdentity.sidecarKey(g.getTrackFormat(it).id) }
        }.toSet()
        if (available.containsAll(pending.second)) {
            pendingSubtitleLoad = null
            subtitleRefreshStatus = "Ready: ${pending.second.size} external subtitle track(s)"
            startupTrace.add("subtitle refresh ready: ${pending.second.size} tracks")
            toast = "Subtitles ready · ${pending.second.size} files"
        }
    }

    LaunchedEffect(pendingSubtitleLoad) {
        val pending = pendingSubtitleLoad ?: return@LaunchedEffect
        delay(15_000)
        if (pendingSubtitleLoad == pending && player.currentMediaItemIndex == pending.first) {
            subtitleRefreshStatus = "Some saved subtitle files did not become available in the player"
            startupTrace.add("subtitle refresh: track discovery timed out")
            android.util.Log.w("Marquee", subtitleRefreshStatus)
            toast = "Subtitle tracks not ready — try Refresh subtitles"
            pendingSubtitleLoad = null
        }
    }

    fun restartAtCurrentItem(idx: Int, item: MediaItem, paths: List<String>) {
        check(player.currentMediaItemIndex == idx)
        val items = (0 until player.mediaItemCount).map { i -> if (i == idx) item else player.getMediaItemAt(i) }
        val position = player.currentPosition.coerceAtLeast(0L)
        val wasPlaying = player.playWhenReady
        // The old track groups belong to a retired source, not the new configuration.
        visibleTracks = Tracks.EMPTY
        player.setMediaItems(items, idx, position)
        loadedSubtitlePaths[idx] = paths
        player.prepare()
        player.playWhenReady = wasPlaying
    }

    // Recreate the merged MediaSource instead of relying on replaceMediaItem's in-place update.
    // The same player, playlist position, playback intent and track preferences are retained.
    fun reloadCurrentSubtitles(idx: Int, f: VideoFile, shifted: Map<String, android.net.Uri>?, announce: Boolean) {
        if (player.currentMediaItemIndex != idx || player.playbackState == Player.STATE_ENDED) return
        val item = mediaItem(f, labels[idx], shifted, container.offline, subtitleRecovery.excludedFor(f.key))
        val configuredIds = item.localConfiguration?.subtitleConfigurations.orEmpty().mapNotNull { it.id }.toSet()
        val paths = eligiblePaths(f).filter { SubtitleIdentity.sidecarId(it) in configuredIds }
        if (announce) {
            pendingSubtitleLoad = if (paths.isNotEmpty()) idx to paths.map(SubtitleIdentity::sidecarId).toSet() else null
            subtitleRefreshStatus = if (paths.isEmpty()) "No external subtitle files" else "Loading ${paths.size} external subtitle file(s)"
            startupTrace.add("subtitle refresh: ${paths.size} sidecars configured")
            toast = if (paths.isEmpty()) "No external subtitle files found" else "Loading subtitle tracks…"
        }
        restartAtCurrentItem(idx, item, paths)
    }

    // Exact choices are per video file, not per title or language.
    fun restoreSubtitleChoice(tracks: Tracks) {
        if (isExtra) return
        val file = subtitleFiles.getOrNull(player.currentMediaItemIndex) ?: return
        val saved = vm.subtitleTrackMemory(file.key) ?: return
        val params = player.trackSelectionParameters
        val disabled = params.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
        if (saved == "off") {
            if (!disabled) player.trackSelectionParameters = params.buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
            return
        }
        val matches = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }.flatMap { g ->
            (0 until g.length).filter { i -> g.isTrackSupported(i) && subtitleKey(player, g.getTrackFormat(i)) == saved }
                .map { i -> TrackSelectionOverride(g.mediaTrackGroup, i) }
        }
        val desired = matches.singleOrNull() ?: return
        if (!disabled && params.overrides[desired.mediaTrackGroup] == desired) return
        player.trackSelectionParameters = params.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setOverrideForType(desired).build()
    }

    fun selectDownloadedSubtitle(file: VideoFile, path: String, lang: String) {
        if (!isExtra) {
            vm.rememberSubtitleTrack(file.key, SubtitleIdentity.sidecarId(path))
            vm.rememberTracks(request.titleId, null, lang)
        }
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setPreferredTextLanguage(lang)
            .setSelectUndeterminedTextLanguage(true)
            .setIgnoredTextSelectionFlags(0)
            .build()
    }

    fun applySubTiming(requestedOffset: Long, requestedStretch: Int, announce: Boolean, reloadSubtitles: Boolean = false) {
        val idx = player.currentMediaItemIndex
        val f = subtitleFiles.getOrNull(idx) ?: return
        val offset = requestedOffset.coerceIn(-SubtitleTiming.MAX_DELAY_MS, SubtitleTiming.MAX_DELAY_MS)
        val stretch = requestedStretch.coerceIn(0, SubtitleTiming.MAX_STRETCH_BPS)
        val shiftable = eligiblePaths(f)
        if (offset < 0L && shiftable.isEmpty() && !reloadSubtitles) {
            if (announce) toast = "Earlier-than-source timing requires a separate subtitle file"
            return
        }
        shiftJob?.cancel()
        subOffsetMs = offset
        subStretchBps = stretch
        vm.saveSubtitleOffset(f.key, offset)
        vm.saveSubtitleStretch(f.key, stretch)
        subtitleOutput.setTiming(SubtitleTiming(offset.coerceAtLeast(0L), stretch))
        // The common delay/drift path never replaces the item or interrupts playback.
        val previousShift = shiftedItems[idx] ?: 0L
        val nextShift = if (shiftable.isEmpty()) 0L else offset.coerceAtMost(0L)
        val needsReload = reloadSubtitles || loadedSubtitlePaths[idx] != shiftable
        if (previousShift == nextShift && !needsReload) return
        shiftJob = playerScope.launch {
            try {
                val shifted = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    if (nextShift == 0L) null else {
                        val dir = java.io.File(context.cacheDir, "subs-shifted").apply { mkdirs() }
                        shiftable.associateWith { path ->
                            val localBytes = container.offline.readLocalSubtitle(f.key, path)
                            val text = (localBytes ?: if (container.offline.localVideoUri(f.key) != null)
                                throw java.io.IOException("Downloaded subtitle copy unavailable")
                            else container.fs.readAll(f.host, f.share, path)).decodeToString()
                            val id = SubtitleIdentity.sidecarId("${f.host}|${f.share}|$path")
                            val out = java.io.File(dir, "$id-$nextShift.${FilenameParser.extension(path)}")
                            val temp = java.io.File.createTempFile("shift-", ".tmp", dir)
                            try {
                                temp.writeText(com.ronimus.marquee.data.SubtitleShift.shift(text, path, nextShift))
                                check(temp.renameTo(out)) { "Could not install adjusted subtitle copy" }
                            } finally { temp.delete() }
                            android.net.Uri.fromFile(out)
                        }
                    }
                }
                if (player.currentMediaItemIndex != idx || subOffsetMs != offset) return@launch
                if (subtitleFiles[idx].subtitles != f.subtitles) return@launch
                reloadCurrentSubtitles(idx, f, shifted, announce = needsReload)
                if (nextShift == 0L) shiftedItems.remove(idx) else shiftedItems[idx] = nextShift
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("Marquee", "subtitle timing or refresh", e)
                if (needsReload) {
                    subtitleRefreshStatus = "Could not load refreshed subtitles: ${e.javaClass.simpleName}"
                    startupTrace.add("subtitle refresh failed: ${e.javaClass.simpleName}")
                }
                if (player.currentMediaItemIndex == idx && subOffsetMs == offset) {
                    if (needsReload) {
                        pendingSubtitleLoad = null
                        toast = "Couldn't load refreshed subtitles — try Refresh subtitles"
                    } else {
                        subOffsetMs = previousShift
                        vm.saveSubtitleOffset(f.key, previousShift)
                        subtitleOutput.setTiming(SubtitleTiming(previousShift.coerceAtLeast(0L), stretch))
                        toast = "Couldn't adjust subtitle file: ${e.message ?: e.javaClass.simpleName}"
                    }
                }
            }
        }
    }

    // Update a queue item even if a download completes after the viewer changes episodes.
    // Only rebuild the current MediaSource when the playable paths changed, or on manual retry.
    fun syncSubtitlePaths(idx: Int, paths: List<String>, force: Boolean = false) {
        val previous = subtitleFiles.getOrNull(idx) ?: return
        val updated = previous.copy(subtitles = paths.distinct())
        if (previous != updated) subtitleFiles[idx] = updated
        val playable = eligiblePaths(updated)
        if (!force && playable == loadedSubtitlePaths[idx] && previous.subtitles == updated.subtitles) return
        if (idx == player.currentMediaItemIndex) {
            if (force || playable != loadedSubtitlePaths[idx]) {
                applySubTiming(vm.subtitleOffset(updated.key), vm.subtitleStretch(updated.key),
                    announce = false, reloadSubtitles = true)
            }
        } else if (playable != loadedSubtitlePaths[idx]) {
            player.replaceMediaItem(idx, mediaItem(updated, labels[idx], offline = container.offline, excludedSubtitleIds = subtitleRecovery.excludedFor(updated.key)))
            loadedSubtitlePaths[idx] = playable
            shiftedItems.remove(idx)
        }
    }

    fun librarySubtitlePaths(lib: com.ronimus.marquee.model.Library): Map<String, List<String>> =
        when (val t = lib.find(request.titleId)) {
            is Movie -> t.allFiles.associate { it.key to it.subtitles }
            is Show -> t.episodes.associate { it.file.key to it.file.subtitles }
            else -> emptyMap()
        }

    fun latestSubtitlePaths(file: VideoFile): List<String> =
        librarySubtitlePaths(container.library.library.value)[file.key] ?: file.subtitles

    // Downloads may come from the playback search, automatic fetch, or a library/background task.
    // Observe changes rather than continuing to use the snapshot captured when playback started.
    LaunchedEffect(player) {
        if (isExtra) return@LaunchedEffect
        container.library.library.collect { lib ->
            val byKey = librarySubtitlePaths(lib)
            subtitleFiles.indices.forEach { idx ->
                val file = subtitleFiles[idx]
                val paths = byKey[file.key]
                if (paths != null && paths != file.subtitles && container.offline.localVideoUri(file.key) == null)
                    syncSubtitlePaths(idx, paths)
            }
        }
    }

    suspend fun discoverSubtitles(idx: Int, manual: Boolean): Boolean {
        val file = subtitleFiles.getOrNull(idx) ?: return false
        if (isExtra) {
            if (manual) {
                subtitleRefreshStatus = "Not available for extras"
                toast = "Refresh subtitles is available for library videos"
            }
            return false
        }
        if (container.offline.localVideoUri(file.key) != null) {
            // A manual retry for a downloaded video only reloads the available local sidecars.
            if (manual && player.currentMediaItemIndex == idx) {
                subtitleRecovery.retry(file.key)
                syncSubtitlePaths(idx, file.subtitles, force = true)
                return true
            }
            return false
        }
        try {
            vm.refreshSubtitles(file.key)
            val paths = latestSubtitlePaths(file)
            // Re-enable previously skipped sources only after a successful explicit refresh.
            val retrySkipped = manual && subtitleRecovery.excludedFor(file.key).isNotEmpty()
            if (retrySkipped) subtitleRecovery.retry(file.key)
            syncSubtitlePaths(idx, paths, force = manual && player.currentMediaItemIndex == idx &&
                (paths == file.subtitles || retrySkipped))
            if (player.currentMediaItemIndex == idx && paths == file.subtitles && !manual &&
                pendingSubtitleLoad == null && subtitleRecovery.excludedFor(file.key).isEmpty())
                subtitleRefreshStatus = "Folder checked: ${eligiblePaths(file).size} external subtitle file(s)"
            return true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("Marquee", "subtitle folder refresh", e)
            if (player.currentMediaItemIndex == idx) {
                subtitleRefreshStatus = "Folder refresh failed: ${e.javaClass.simpleName}"
                startupTrace.add("subtitle folder refresh failed: ${e.javaClass.simpleName}")
                if (manual) toast = "Couldn't refresh subtitles: ${e.message ?: "source unavailable"}"
            }
            return false
        }
    }

    LaunchedEffect(playingIndex) {
        shiftJob?.cancel()
        val f = subtitleFiles.getOrNull(playingIndex) ?: return@LaunchedEffect
        subOffsetMs = vm.subtitleOffset(f.key).coerceIn(-SubtitleTiming.MAX_DELAY_MS, SubtitleTiming.MAX_DELAY_MS)
        subStretchBps = vm.subtitleStretch(f.key).coerceIn(0, SubtitleTiming.MAX_STRETCH_BPS)
        subtitleOutput.setTiming(SubtitleTiming(subOffsetMs.coerceAtLeast(0L), subStretchBps))
        if (subOffsetMs < 0L || playingIndex in shiftedItems || loadedSubtitlePaths[playingIndex] != eligiblePaths(f)) applySubTiming(subOffsetMs, subStretchBps, announce = false)
    }

    // Only open the preview decoder when the user scrubs. Close old episode previews promptly.
    LaunchedEffect(playingIndex) {
        if (thumbs?.first != queue.getOrNull(playingIndex)?.key) {
            thumbs?.second?.close()
            thumbs = null
        }
    }

    fun currentRequest(): PlayRequest {
        val f = queue.getOrNull(player.currentMediaItemIndex) ?: queue.first()
        return PlayRequest(request.titleId, f.key, player.currentPosition.coerceAtLeast(0))
    }

    val playedKeys = remember(player) { mutableSetOf<String>() }
    fun saveProgress() {
        val f = queue.getOrNull(player.currentMediaItemIndex) ?: return
        if (f.key !in playedKeys) return // Opening a file or a decoder failure is not playback.
        val dur = player.duration
        val position = player.currentPosition
        if (title is Movie && position <= 30_000L && vm.userState.value.progress[f.key]?.inProgress == true) return
        if (dur != C.TIME_UNSET && dur > 0) recordProgress(f.key, position, dur)
    }

    fun exitPlayer() {
        saveProgress()
        player.pause()
        vm.back()
    }

    // Audio effects bound to our fixed session id.
    val equalizer = remember { runCatching { Equalizer(0, audioSession) }.getOrNull() }
    val loudness = remember { runCatching { LoudnessEnhancer(audioSession) }.getOrNull() }
    // Night mode: compress loud peaks and lift quiet dialogue (Android 9+).
    val night = remember { if (Build.VERSION.SDK_INT >= 28) runCatching { nightModeEffect(audioSession) }.getOrNull() else null }
    LaunchedEffect(tweaks.night) { runCatching { night?.setEnabled(tweaks.night) } }
    LaunchedEffect(tweaks.eqPreset) {
        equalizer?.runCatching {
            if (tweaks.eqPreset < 0) setEnabled(false) else { usePreset(tweaks.eqPreset.toShort()); setEnabled(true) }
        }
    }
    LaunchedEffect(tweaks.boost) {
        loudness?.runCatching {
            val gain = BOOSTS[tweaks.boost].second
            setTargetGain(gain)
            setEnabled(gain > 0)
        }
    }
    LaunchedEffect(tweaks.speed) { player.setPlaybackSpeed(tweaks.speed) }
    LaunchedEffect(tweaks.aspect, playerViewRef) { playerViewRef?.resizeMode = ASPECTS[tweaks.aspect].second }
    LaunchedEffect(tweaks.subSize, subColor, subEdge, subPos, subFileStyles, playerViewRef) {
        playerViewRef?.subtitleView?.apply {
            setStyle(captionStyle(subColor, subEdge))
            setBottomPaddingFraction(SUB_POSITIONS[subPos].second)
            // Off: our colour/edge/size win over styling inside the subtitle file (ASS colours, fonts, sizes).
            setApplyEmbeddedStyles(subFileStyles)
            setApplyEmbeddedFontSizes(subFileStyles)
        }
        vm.updateSettings {
            it.copy(subtitleSize = tweaks.subSize, subtitleColor = subColor, subtitleEdge = subEdge, subtitlePosition = subPos, subtitleUseFileStyles = subFileStyles)
        }
        playerViewRef?.subtitleView?.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * SUB_SIZES[tweaks.subSize].second)
    }
    // Picture adjustment runs frames through a GL pipeline; only enabled when the user changes it.
    var effectsApplied by remember { mutableStateOf(false) }
    LaunchedEffect(tweaks.brightness, tweaks.contrast, tweaks.saturation) {
        val effects = buildList<Effect> {
            if (tweaks.brightness != 0f) add(Brightness(tweaks.brightness))
            if (tweaks.contrast != 0f) add(Contrast(tweaks.contrast))
            if (tweaks.saturation != 0f) add(HslAdjustment.Builder().adjustSaturation(tweaks.saturation * 100f).build())
        }
        if (effects.isEmpty() && !effectsApplied) return@LaunchedEffect
        effectsApplied = effects.isNotEmpty()
        val idx = player.currentMediaItemIndex
        val pos = player.currentPosition
        player.setVideoEffects(effects)
        // Effects attach when the video renderer is enabled, so restart the pipeline at the same spot.
        player.stop()
        player.prepare()
        player.seekTo(idx, pos)
    }
    LaunchedEffect(tweaks.sleepMinutes, tweaks.sleepStartedMs) {
        val m = tweaks.sleepMinutes
        if (m > 0) {
            delay(m * 60_000L)
            player.pause()
            toast = "Sleep timer: paused"
            tweaks.sleepMinutes = 0
        }
    }

    // Check the current video's folder before downloading anything; the saved library may be stale.
    fun autoSubtitles(idx: Int, tracks: Tracks) {
        if (isExtra) return
        val original = subtitleFiles.getOrNull(idx) ?: return
        if (container.offline.localVideoUri(original.key) != null || !automaticSubtitleChecks.add(original.key)) return
        playerScope.launch {
            if (!discoverSubtitles(idx, manual = false)) return@launch
            if (player.currentMediaItemIndex != idx || !settings.autoSubtitles || !vm.hasOpenSubtitles()) return@launch
            val f = subtitleFiles[idx]
            val initialChoice = vm.subtitleTrackMemory(f.key)
            if (initialChoice != null || player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)) return@launch
            if (f.host == com.ronimus.marquee.smb.LocalFs.HOST) return@launch
            val audio = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }
                ?.let { g -> (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let { g.getTrackFormat(it).language } }
            val texts = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }.flatMap { g -> (0 until g.length).map { g.getTrackFormat(it).language } } +
                eligiblePaths(f).map { SubtitleDiscovery.language(f.fileName, it) }
            val lang = com.ronimus.marquee.data.AutoSubs.needed(audio, texts, com.ronimus.marquee.data.AutoSubs.preferred(settings.subtitleLanguages.ifBlank { "en" }),
                always = settings.subtitleMode == "ALWAYS") ?: return@launch
            val path = try { vm.autoSubtitle(request, f.key, lang) } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("Marquee", "auto subtitles", e)
                if (player.currentMediaItemIndex == idx) {
                    subtitleRefreshStatus = "Subtitle download failed: ${e.javaClass.simpleName}"
                    toast = "Couldn't fetch subtitles: ${e.message ?: "error"}"
                }
                return@launch
            }
            if (path == null) {
                if (player.currentMediaItemIndex == idx) toast = "No ${lang.uppercase()} subtitles found on OpenSubtitles"
                return@launch
            }
            // Always attach the downloaded file, even if the user chose Off while waiting.
            // Only auto-select it when the original subtitle preference is unchanged.
            if (player.currentMediaItemIndex == idx && vm.subtitleTrackMemory(f.key) == initialChoice &&
                !player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)) {
                selectDownloadedSubtitle(f, path, lang)
            }
            syncSubtitlePaths(idx, (latestSubtitlePaths(f) + path).distinct())
            if (player.currentMediaItemIndex == idx) restoreSubtitleChoice(player.currentTracks)
        }
    }

    fun recoverSubtitleFailure(error: PlaybackException): Boolean {
        val idx = player.currentMediaItemIndex
        val file = subtitleFiles.getOrNull(idx) ?: return false
        val item = player.currentMediaItem?.takeIf { it.mediaId == file.key } ?: return false
        val configuration = item.localConfiguration ?: return false
        val sidecars = configuration.subtitleConfigurations
        if (sidecars.isEmpty()) return false
        // The read wrapper preserves both the URI and Media3's original error reason.
        // For extractor/parser errors require an exception-linked analytics load event.
        val read = SourceFailureEvidence.causeChain(error).filterIsInstance<MediaReadException>().firstOrNull()
        val uri = read?.sourceUri?.toString() ?: sourceFailures.matchingUri(file.key, error)
        if (uri == configuration.uri.toString()) return false
        val available = sidecars.mapNotNull { sub ->
            sub.id?.let { SubtitleRecovery.Source(it, sub.uri.toString()) }
        }
        val excludedId = subtitleRecovery.excludeFailed(file.key, uri, available) ?: return false
        val remaining = sidecars.filterNot { it.id == excludedId }
        val remainingIds = remaining.mapNotNull { it.id }.toSet()
        val remainingPaths = file.subtitles.filter { SubtitleIdentity.sidecarId(it) in remainingIds }

        // Cancel any in-flight timing reload so it cannot reattach the broken source.
        shiftJob?.cancel()
        pendingSubtitleLoad = null
        val skippedName = file.subtitles.firstOrNull { SubtitleIdentity.sidecarId(it) == excludedId }
            ?.substringAfterLast('/') ?: "External subtitle"
        subtitleRefreshStatus = "Skipped unavailable subtitle: $skippedName"
        startupTrace.add("subtitle source failed: ${error.errorCodeName}; retrying without one sidecar")
        android.util.Log.w("Marquee", "External subtitle source failed; retrying video without that source")

        return try {
            // Keep the other sidecars, including shifted copies, and leave saved choices intact.
            val params = player.trackSelectionParameters
            player.trackSelectionParameters = params.buildUpon().clearOverridesOfType(C.TRACK_TYPE_TEXT).build()
            restartAtCurrentItem(idx, item.buildUpon().setSubtitleConfigurations(remaining).build(), remainingPaths)
            toast = "Unavailable subtitle skipped — video will continue"
            true
        } catch (e: Exception) {
            startupTrace.add("subtitle recovery failed: ${e.javaClass.simpleName}")
            android.util.Log.w("Marquee", "Could not restart playback after a subtitle failure", e)
            false
        }
    }

    DisposableEffect(player) {
        var checkedItem = -1
        var lastIndex = player.currentMediaItemIndex
        fun pct(): Float = player.duration.takeIf { it > 0 && it != C.TIME_UNSET }?.let { player.currentPosition * 100f / it } ?: 0f
        fun keyAt(i: Int) = queue.getOrNull(i)?.key
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                val key = keyAt(player.currentMediaItemIndex) ?: return
                if (isPlaying) { playedKeys += key; scrobble("start", request.titleId, key, pct()) }
                else if (player.playbackState != Player.STATE_ENDED) scrobble("pause", request.titleId, key, pct())
            }

            override fun onTracksChanged(tracks: Tracks) {
                visibleTracks = tracks
                restoreSubtitleChoice(tracks)
                checkSubtitleLoad(tracks)
                // The player knows the real resolution: remember it for the version labels.
                tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }?.let { g ->
                    (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let(g::getTrackFormat)?.let { fmt ->
                        queue.getOrNull(player.currentMediaItemIndex)?.let { f -> vm.rememberVideoSize(f.key, fmt.width, fmt.height) }
                    }
                }
                if (settings.matchFrameRate) {
                    val video = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }
                    val fmt = video?.let { g -> (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let(g::getTrackFormat) }
                    fmt?.frameRate?.takeIf { it > 0 }?.let { matchDisplayMode(activity, it) }
                }
                val idx = player.currentMediaItemIndex
                if (idx == checkedItem || tracks.groups.isEmpty()) return
                checkedItem = idx
                val audio = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
                val video = tracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
                val reason = when {
                    video.isNotEmpty() && video.none { it.isSupported } -> "This TV can't decode the video (${describeCodec(video.first().getTrackFormat(0))})"
                    audio.isNotEmpty() && audio.none { it.isSupported } -> "This TV can't decode the audio (${describeCodec(audio.first().getTrackFormat(0))})"
                    else -> null
                }
                if (reason != null) {
                    player.pause()
                    vm.builtInCannotPlay(currentRequest(), reason)
                } else autoSubtitles(idx, tracks)
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                playingIndex = player.currentMediaItemIndex
                if (playingIndex != lastIndex) {
                    pendingSubtitleLoad = null
                    subtitleRefreshStatus = "Not refreshed yet"
                    subtitleFiles.getOrNull(playingIndex)?.let { file ->
                        if (subtitleRecovery.excludedFor(file.key).isNotEmpty())
                            subtitleRefreshStatus = "Some external subtitles skipped — Refresh subtitles to retry"
                        player.trackSelectionParameters = preferredTracks(
                            player.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_TEXT).build(),
                            settings, vm.trackMemory(request.titleId), vm.subtitleTrackMemory(file.key).takeUnless { isExtra },
                        )
                    }
                }
                if (player.isPlaying) keyAt(playingIndex)?.let { playedKeys += it }
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                    queue.getOrNull(lastIndex)?.let {
                        recordProgress(it.key, 1, 1) // finished → watched
                        scrobble("stop", request.titleId, it.key, 100f)
                    }
                    if (tweaks.sleepMinutes == -1) {
                        player.pause()
                        tweaks.sleepMinutes = 0
                        toast = "Sleep timer: paused"
                    }
                }
                lastIndex = player.currentMediaItemIndex
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) {
                    queue.getOrNull(player.currentMediaItemIndex)?.let {
                        recordProgress(it.key, 1, 1)
                        scrobble("stop", request.titleId, it.key, 100f)
                    }
                    if (nextFilm != null && !nextFilmDismissed && !handedOver) { handedOver = true; vm.continueWithFilm(nextFilm) }
                    else if (!handedOver) vm.back()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (recoverSubtitleFailure(error)) return
                if (error.errorCode in 2000..2999) {
                    ioRetryIntent = player.playWhenReady
                    val current = subtitleFiles.getOrNull(player.currentMediaItemIndex)
                    val local = current != null && (current.host == com.ronimus.marquee.smb.LocalFs.HOST ||
                        container.offline.localVideoUri(current.key) != null)
                    ioError = if (local) "Couldn't read the local media file (${error.errorCodeName})."
                        else "Couldn't read media from the NAS (${error.errorCodeName})."
                } else {
                    vm.builtInCannotPlay(currentRequest(), "The built-in player failed: ${error.errorCodeName}")
                }
            }
        }
        player.addListener(listener)
        visibleTracks = player.currentTracks
        restoreSubtitleChoice(player.currentTracks)
        // Track discovery can finish before the Compose listener is attached.
        if (player.currentTracks.groups.isNotEmpty()) listener.onTracksChanged(player.currentTracks)
        player.playerError?.let(listener::onPlayerError)
        onDispose {
            saveProgress()
            if (player.playbackState != Player.STATE_ENDED) keyAt(player.currentMediaItemIndex)?.let { scrobble("stop", request.titleId, it, pct()) }
            player.removeListener(listener)
            subtitleOutput.close()
            player.release()
            runCatching { equalizer?.release() }
            runCatching { loudness?.release() }
            runCatching { night?.release() }
        }
    }

    LaunchedEffect(player) {
        while (true) {
            delay(10_000)
            if (player.isPlaying) saveProgress()
        }
    }
    LaunchedEffect(toast) { if (toast != null) { delay(1500); toast = null } }

    // What the audio is actually doing: bitstream to the receiver, or decoded here (from the audio track the player opened).
    var audioOut by remember { mutableStateOf<String?>(null) }
    var audioMode by remember { mutableStateOf(settings.audioOutput) }
    // Playback info overlay (Options → Playback info): what the decoders, network and display are doing.
    var statsOn by remember { mutableStateOf(false) }
    val stats = remember { PlaybackStats(startupTrace) }
    DisposableEffect(player) {
        val l = object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            override fun onAudioTrackInitialized(
                eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                config: androidx.media3.exoplayer.audio.AudioSink.AudioTrackConfig,
            ) { audioOut = describeAudioOutput(config.encoding, config.channelConfig) }
            override fun onVideoDecoderInitialized(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
                stats.videoDecoder = decoderName
            }
            override fun onAudioDecoderInitialized(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
                stats.audioDecoder = decoderName
            }
            override fun onDroppedVideoFrames(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
                stats.droppedFrames += droppedFrames
            }
            override fun onBandwidthEstimate(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, totalLoadTimeMs: Int, totalBytesLoaded: Long, bitrateEstimate: Long) {
                stats.bandwidth = bitrateEstimate
            }
            override fun onLoadCompleted(
                eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                loadEventInfo: androidx.media3.exoplayer.source.LoadEventInfo,
                mediaLoadData: androidx.media3.exoplayer.source.MediaLoadData,
            ) {
                // Read speed of the last chunk from the NAS (or the downloaded copy).
                if (loadEventInfo.loadDurationMs > 0 && loadEventInfo.bytesLoaded > 64_000) {
                    stats.lastReadBps = loadEventInfo.bytesLoaded * 8_000 / loadEventInfo.loadDurationMs
                }
            }
            override fun onMediaItemTransition(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
                stats.droppedFrames = 0
            }
        }
        player.addAnalyticsListener(l)
        onDispose { player.removeAnalyticsListener(l) }
    }

    // A paired phone/tablet works as a remote: act on its controls, and tell it what's playing.
    LaunchedEffect(player) {
        container.remote.commands.collect { cmd ->
            val c = (cmd as? com.ronimus.marquee.data.RemoteLink.Command.Remote)?.control ?: return@collect
            when (c.action) {
                "play" -> player.play()
                "pause" -> player.pause()
                "toggle" -> if (player.playWhenReady) player.pause() else player.play()
                "seekBy" -> player.seekTo((player.currentPosition + c.ms).coerceIn(0, player.duration.takeIf { it > 0 } ?: Long.MAX_VALUE))
                "seekTo" -> player.seekTo(c.ms.coerceAtLeast(0))
                "next" -> if (player.hasNextMediaItem()) player.seekToNextMediaItem()
                    else nextFilm?.takeIf { !handedOver }?.let { handedOver = true; saveProgress(); vm.continueWithFilm(it) }
                "stop" -> exitPlayer()
            }
        }
    }
    LaunchedEffect(player) {
        while (true) {
            container.remote.nowPlaying.value = com.ronimus.marquee.data.RemoteLink.NowPlaying(
                active = true, titleId = request.titleId, label = labels.getOrElse(player.currentMediaItemIndex) { title.displayTitle },
                positionMs = player.currentPosition, durationMs = player.duration.takeIf { it > 0 } ?: 0, playing = player.isPlaying,
                fileKey = queue.getOrNull(player.currentMediaItemIndex)?.key.orEmpty(), isEpisode = title is Show && !isExtra,
            )
            delay(1_000)
        }
    }
    DisposableEffect(Unit) { onDispose { container.remote.nowPlaying.value = com.ronimus.marquee.data.RemoteLink.NowPlaying() } }

    // Chapters from the MKV itself (Media3 doesn't expose them), read when each file starts.
    var chapters by remember { mutableStateOf<List<com.ronimus.marquee.data.MkvChapters.Chapter>>(emptyList()) }
    LaunchedEffect(playingIndex) {
        chapters = emptyList()
        val f = queue.getOrNull(playingIndex) ?: return@LaunchedEffect
        if (!f.fileName.lowercase().let { it.endsWith(".mkv") || it.endsWith(".webm") }) return@LaunchedEffect
        chapters = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { readChapters(context, container, f) }
    }
    var watchedAtCredits by remember { mutableIntStateOf(-1) }
    var creditsAdvancedFor by remember { mutableIntStateOf(-1) }

    // "Up next" card for the last stretch of an episode when another one follows.
    var upNextSeconds by remember { mutableStateOf<Int?>(null) }
    var upNextDismissedFor by remember { mutableIntStateOf(-1) }
    // Skip Intro: the user marks a season's intro once; every episode of that season gets the button.
    val showTitle = title as? Show
    fun introKey(): String? {
        val st = showTitle ?: return null
        val f = queue.getOrNull(player.currentMediaItemIndex) ?: return null
        val ep = st.episodes.firstOrNull { it.file.key == f.key } ?: return null
        return "${st.id}|${ep.season}"
    }
    // Community times (IntroDB) for the item playing now: used wherever you haven't marked your own.
    var playingIdx by remember { mutableIntStateOf(-1) }
    var community by remember { mutableStateOf<com.ronimus.marquee.data.IntroDb.Segments?>(null) }
    LaunchedEffect(playingIdx) {
        community = null
        if (playingIdx < 0 || isExtra) return@LaunchedEffect
        val f = queue.getOrNull(playingIdx) ?: return@LaunchedEffect
        community = when (title) {
            is Show -> title.episodes.firstOrNull { it.file.key == f.key }?.let { vm.communitySegments(title, it.season, it.episode) }
            is Movie -> vm.communitySegments(title, null, null)
        }
    }
    // Credits: an "End Credits" chapter, the season's marked credits (kept as time before the end), else IntroDB's.
    fun creditsAt(): Long? {
        val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: return null
        com.ronimus.marquee.data.MkvChapters.creditsStart(chapters, dur)?.let { return it }
        introKey()?.let { vm.userState.value.intros["$it|credits"] }?.let { mark -> return (dur - mark.startMs).takeIf { it > dur / 2 } }
        return community?.outro?.startMs?.takeIf { it > dur / 2 && it < dur }
    }
    /** Your season mark wins (with slack for cold opens); otherwise this episode's IntroDB intro, which is exact. */
    fun introRange(): Triple<Long, Long, Long>? {
        introKey()?.let { k -> vm.userState.value.intros[k] }?.takeIf { it.endMs > it.startMs }?.let { return Triple(it.startMs, it.endMs, 20_000L) }
        return community?.intro?.let { Triple(it.startMs, it.endMs, 2_000L) }
    }
    var skipIntroTo by remember { mutableStateOf<Long?>(null) }
    var skipLabel by remember { mutableStateOf("Skip Intro") }
    var recapAutoSkippedFor by remember { mutableIntStateOf(-1) }
    var introAutoSkippedFor by remember { mutableIntStateOf(-1) }
    var speedBoosted by remember { mutableStateOf(false) }
    LaunchedEffect(player) {
        while (true) {
            delay(500)
            val idx = player.currentMediaItemIndex
            if (idx != playingIdx) playingIdx = idx
            val dur = player.duration
            val intro = introRange()
            val recap = community?.recap
            val here = player.currentPosition
            // A little slack before your own mark: cold opens differ by a few seconds between episodes.
            val inIntro = intro != null && here in (intro.first - intro.third).coerceAtLeast(0)..(intro.second - 3_000)
            val inRecap = recap != null && here in (recap.startMs - 2_000).coerceAtLeast(0)..(recap.endMs - 3_000)
            skipIntroTo = when {
                inIntro -> { skipLabel = "Skip Intro"; intro!!.second }
                inRecap -> { skipLabel = "Skip Recap"; recap!!.endMs }
                else -> null
            }
            // Skip automatically (setting): once per episode, only once the intro itself starts (not in the
            // slack before it), so a cold open still plays. Recaps too.
            if (settings.autoSkipIntro && player.isPlaying) {
                if (intro != null && introAutoSkippedFor != idx && here in (intro.first - 1_000).coerceAtLeast(0)..(intro.second - 3_000)) {
                    introAutoSkippedFor = idx
                    player.seekTo(intro.second)
                    toast = "Intro skipped"
                } else if (recap != null && recapAutoSkippedFor != idx && here in recap.startMs.coerceAtLeast(0)..(recap.endMs - 3_000)) {
                    recapAutoSkippedFor = idx
                    player.seekTo(recap.endMs)
                    toast = "Recap skipped"
                }
            }
            val pos = player.currentPosition
            val credits = creditsAt()
            // A film reaching its end credits counts as watched (once), so it leaves Continue Watching.
            if (credits != null && pos >= credits && !player.hasNextMediaItem() && title is Movie && !isExtra && watchedAtCredits != idx) {
                watchedAtCredits = idx
                vm.setWatched(title, true)
            }
            val filmNext = nextFilm != null && !nextFilmDismissed && !player.hasNextMediaItem()
            upNextSeconds = if (filmNext && dur != C.TIME_UNSET && dur > 20 * 60_000L) {
                if (credits != null && pos >= credits) {
                    val left = ((credits + CREDITS_COUNTDOWN_MS - pos) / 1000).toInt()
                    if (left <= 0 && !handedOver && player.isPlaying) {
                        handedOver = true
                        saveProgress()
                        vm.continueWithFilm(nextFilm!!)
                    }
                    left.coerceAtLeast(0)
                } else ((dur - pos) / 1000).toInt().takeIf { it in 0..UP_NEXT_SECONDS } // the end itself hands over (STATE_ENDED)
            } else if (player.hasNextMediaItem() && dur != C.TIME_UNSET && dur > 120_000 && idx != upNextDismissedFor) {
                if (credits != null && pos >= credits) {
                    // Credits rolling: count down from the start of the credits, then go on.
                    val left = ((credits + CREDITS_COUNTDOWN_MS - pos) / 1000).toInt()
                    if (left <= 0 && creditsAdvancedFor != idx && player.isPlaying) {
                        creditsAdvancedFor = idx
                        player.seekToNextMediaItem()
                    }
                    left.coerceAtLeast(0)
                } else {
                    val left = ((dur - pos) / 1000).toInt()
                    left.takeIf { it in 0..UP_NEXT_SECONDS }
                }
            } else null
        }
    }

    // Fullscreen; phones rotate to landscape.
    DisposableEffect(Unit) {
        val window = activity.window
        val insets = WindowCompat.getInsetsController(window, window.decorView)
        insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insets.hide(WindowInsetsCompat.Type.systemBars())
        val oldOrientation = activity.requestedOrientation
        if (!isTv) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        activity.playerActive = true
        onDispose {
            insets.show(WindowInsetsCompat.Type.systemBars())
            activity.requestedOrientation = oldOrientation
            activity.playerActive = false
            restoreDisplayMode(activity)
        }
    }

    // A press that opened the player must not also toggle its playback.
    val startupKeys = remember(player) { StartupKeyGuard(activity.activationKeysDown()) }
    // D-pad: with controls hidden, Left/Right skip, OK pauses, Down/Menu open Options.
    DisposableEffect(player) {
        activity.keyInterceptor = handler@{ event ->
            val activation = event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER ||
                event.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER || event.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            if (activation && startupKeys.consume(event.keyCode, event.action == KeyEvent.ACTION_DOWN, event.repeatCount)) return@handler true
            // Back/Stop always leave the player in one press (the Options panel handles its own Back).
            // While scrubbing, Back cancels the preview and OK jumps to it.
            if (ioError != null) return@handler false // The retry dialog owns its remote keys.
            if (scrubTarget != null && event.keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP) { scrubCommit?.cancel(); scrubTarget = null }
                return@handler true
            }
            if (scrubTarget != null && (event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER)) {
                if (event.action == KeyEvent.ACTION_DOWN) commitScrub()
                return@handler true
            }
            if (panel == null && event.keyCode in setOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_MEDIA_STOP, KeyEvent.KEYCODE_ESCAPE)) {
                if (event.action == KeyEvent.ACTION_UP) exitPlayer()
                return@handler true
            }
            // Hold Right (controls hidden): 2× speed while held; a short press still skips forward.
            if (panel == null && event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && playerViewRef?.isControllerFullyVisible != true && upNextSeconds == null) {
                when {
                    event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 1 -> {
                        speedBoosted = true
                        player.setPlaybackSpeed(tweaks.speed * 2f)
                        toast = "▶▶ 2×"
                    }
                    event.action == KeyEvent.ACTION_UP && speedBoosted -> {
                        speedBoosted = false
                        player.setPlaybackSpeed(tweaks.speed)
                    }
                    event.action == KeyEvent.ACTION_UP -> scrub(+1)
                }
                return@handler true
            }
            if (panel == null && skipIntroTo != null && event.action == KeyEvent.ACTION_DOWN &&
                (event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER) &&
                playerViewRef?.isControllerFullyVisible != true
            ) {
                skipIntroTo?.let { player.seekTo(it) }
                return@handler true
            }
            if (event.action != KeyEvent.ACTION_DOWN || panel != null) return@handler false
            // The Up Next card takes D-pad focus while it's showing.
            if (upNextSeconds != null && event.keyCode in setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)) return@handler false
            val view = playerViewRef ?: return@handler false
            when (event.keyCode) {
                KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_SETTINGS -> { panel = Panel.MAIN; true }
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { if (player.playWhenReady) player.pause() else player.play(); true }
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { player.seekForward(); true }
                KeyEvent.KEYCODE_MEDIA_REWIND -> { player.seekBack(); true }
                else -> if (view.isControllerFullyVisible) false else when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> { scrub(-1); true }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> { scrub(+1); true }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        if (player.playWhenReady) { player.pause(); view.showController() } else player.play()
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> { panel = Panel.MAIN; true }
                    else -> false
                }
            }
        }
        onDispose { activity.keyInterceptor = null }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                PlayerView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    // Do not display controls merely because a new media item is opening.
                    setControllerAutoShow(false)
                    this.player = player
                    hideController()
                    setControllerAutoShow(true)
                    keepScreenOn = true
                    setShowSubtitleButton(true)
                    setShowNextButton(queue.size > 1)
                    setShowPreviousButton(queue.size > 1)
                    controllerShowTimeoutMs = 4000
                    setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                    setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v -> controllerVisible = v == View.VISIBLE })
                    playerViewRef = this
                    startupTrace.add("view attached; ready=${player.playWhenReady}")
                }
            },
        )

        // Time left and when it ends, while the controls show (Settings → Playback → Time left).
        var showTimeLeft by remember { mutableStateOf(settings.showTimeLeft) }
        if (showTimeLeft && controllerVisible && panel == null && !activity.inPip) {
            var line by remember { mutableStateOf("") }
            val timeFormat = remember { android.text.format.DateFormat.getTimeFormat(context) }
            LaunchedEffect(Unit) {
                while (true) {
                    val dur = player.duration
                    line = if (dur == C.TIME_UNSET || dur <= 0) "" else {
                        val rest = (dur - player.currentPosition).coerceAtLeast(0)
                        // Ends at: by wall clock, from now at the current speed.
                        val speed = player.playbackParameters.speed.takeIf { it > 0f } ?: 1f
                        com.ronimus.marquee.data.TimeLeft.left(rest) + "  ·  ends " + timeFormat.format(java.util.Date(System.currentTimeMillis() + (rest / speed).toLong()))
                    }
                    delay(1_000)
                }
            }
            if (line.isNotEmpty()) Text(line, color = Color.White, fontSize = if (isTv) 18.sp else 14.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = if (isTv) 46.dp else 20.dp)
                    .background(Color(0x99000000), RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 6.dp))
        }

        if (controllerVisible && panel == null && !activity.inPip) {
            Focusable(onClick = { panel = Panel.MAIN }, shape = RoundedCornerShape(16.dp), modifier = Modifier.align(Alignment.TopEnd).padding(if (isTv) 40.dp else 16.dp)) {
                Text("Options", color = Color.White, modifier = Modifier.background(Color(0x99000000)).padding(horizontal = 14.dp, vertical = 8.dp))
            }
            Row(Modifier.align(Alignment.TopStart).padding(if (isTv) 40.dp else 16.dp), verticalAlignment = Alignment.CenterVertically) {
                if (settings.showPlayerClose) {
                    Focusable(onClick = { exitPlayer() }, shape = RoundedCornerShape(16.dp)) {
                        Text("✕  Close", color = Color.White, modifier = Modifier.background(Color(0x99000000)).padding(horizontal = 14.dp, vertical = 8.dp))
                    }
                }
                Text(labels.getOrElse(player.currentMediaItemIndex) { "" }, color = Color.White, fontSize = 16.sp, modifier = Modifier.padding(start = 14.dp))
            }
        }

        scrubTarget?.let { target ->
            ScrubOverlay(target, player.duration, thumbs?.second, com.ronimus.marquee.data.MkvChapters.at(chapters, target)?.title, chapters.map { it.startMs }, showTimeLeft, Modifier.align(Alignment.BottomCenter).padding(horizontal = if (isTv) 48.dp else 16.dp, vertical = if (isTv) 40.dp else 20.dp))
        }

        upNextSeconds?.let { secs ->
            val film = nextFilm?.takeIf { !nextFilmDismissed && !player.hasNextMediaItem() }
            val next = film?.let { it.displayTitle + (it.displayYear?.let { y -> " ($y)" } ?: "") }
                ?: labels.getOrNull(player.currentMediaItemIndex + 1)
            if (film != null && panel == null) {
                UpNextCard(
                    nextLabel = next!!, seconds = secs,
                    onPlayNow = {
                        if (!handedOver) {
                            handedOver = true
                            saveProgress()
                            vm.continueWithFilm(film)
                        }
                    },
                    onCancel = { nextFilmDismissed = true },
                    modifier = Modifier.align(Alignment.BottomEnd).padding(32.dp),
                )
            } else if (next != null && panel == null) {
                UpNextCard(
                    nextLabel = next, seconds = secs,
                    onPlayNow = { player.seekToNextMediaItem() },
                    onCancel = {
                        upNextDismissedFor = player.currentMediaItemIndex
                        player.pauseAtEndOfMediaItems = true
                    },
                    modifier = Modifier.align(Alignment.BottomEnd).padding(32.dp),
                )
            }
        }

        skipIntroTo?.let { to ->
            if (panel == null && upNextSeconds == null) {
                Focusable(onClick = { player.seekTo(to) }, shape = RoundedCornerShape(8.dp), modifier = Modifier.align(Alignment.BottomEnd).padding(if (isTv) 48.dp else 24.dp)) { f ->
                    Text(
                        skipLabel + if (isTv) "  (OK)" else "",
                        color = if (f) Color.Black else Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.background(if (f) Color.White else Color(0xCC000000)).padding(horizontal = 20.dp, vertical = 12.dp),
                    )
                }
            }
        }

        if (statsOn) {
            val f = queue.getOrNull(playingIndex)
            PlaybackInfoOverlay(
                player, stats, audioOut,
                source = f?.let { if (container.offline.localVideoUri(it.key) != null) "Downloaded copy" else if (it.host == com.ronimus.marquee.smb.LocalFs.HOST) "Local storage" else "NAS · ${it.share}" } ?: "",
                fileName = f?.fileName ?: "", fileSize = f?.size ?: 0L,
                showWarnings = liveSettings.playbackDoctorWarnings,
                display = { displayMode(activity) },
                modifier = Modifier.align(Alignment.TopStart).padding(if (isTv) 32.dp else 12.dp),
            )
        }

        toast?.let {
            Text(it, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.Center).background(Color(0x99000000), RoundedCornerShape(8.dp)).padding(horizontal = 20.dp, vertical = 10.dp))
        }

        if (panel == Panel.SUB_SEARCH) {
            val idx = player.currentMediaItemIndex
            val file = queue.getOrNull(idx)
            if (file != null) SubtitleSearchPanel(
                vm = vm, request = currentRequest(), fileKey = file.key,
                onPicked = { path, lang ->
                    val latest = subtitleFiles[idx]
                    if (player.currentMediaItemIndex == idx) {
                        selectDownloadedSubtitle(latest, path, lang)
                        panel = Panel.SUBS
                    }
                    syncSubtitlePaths(idx, (latestSubtitlePaths(latest) + path).distinct())
                    if (player.currentMediaItemIndex == idx) restoreSubtitleChoice(player.currentTracks)
                },
                onClose = { panel = Panel.MAIN },
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }

        panel?.takeIf { it != Panel.SUB_SEARCH }?.let { p ->
            OptionsPanel(
                panel = p, player = player, tweaks = tweaks, equalizer = equalizer, hasLoudness = loudness != null,
                onNavigate = { panel = it },
                onClose = { panel = null },
                onScreenshot = {
                    panel = null
                    val sv = playerViewRef?.videoSurfaceView as? SurfaceView
                    if (sv == null) toast = "Screenshot isn't available" else takeScreenshot(context, sv, labels.getOrElse(player.currentMediaItemIndex) { "Marquee" }) { toast = it }
                },
                onExternal = {
                    panel = null
                    saveProgress()
                    player.pause()
                    val r = currentRequest()
                    vm.back()
                    vm.start(r, PlayerOption(PlayerChoice.ASK), reason = null)
                },
                onExit = { panel = null; exitPlayer() },
                onNightMode = { on -> vm.updateSettings { it.copy(nightMode = on) } },
                introKey = introKey(),
                introMark = introKey()?.let { vm.userState.value.intros[it] },
                onIntro = { which ->
                    val k = introKey()
                    if (k != null) when (which) {
                        true -> { vm.setIntro(k, player.currentPosition, null); toast = "Intro start marked" }
                        false -> { vm.setIntro(k, null, player.currentPosition); toast = "Intro end marked — Skip Intro is on for this season" }
                        null -> { vm.clearIntro(k); toast = "Intro cleared" }
                    }
                },
                onTracksChosen = { audio, text -> if (!isExtra) vm.rememberTracks(request.titleId, audio, text) },
                subtitleFile = subtitleFiles.getOrNull(playingIndex),
                tracks = visibleTracks,
                subtitleRefreshStatus = subtitleRefreshStatus,
                subtitleRefreshing = refreshJob?.isActive == true || pendingSubtitleLoad != null,
                onRefreshSubtitles = {
                    if (refreshJob?.isActive != true) {
                        val idx = player.currentMediaItemIndex
                        subtitleRefreshStatus = "Checking this video's folder…"
                        refreshJob = playerScope.launch {
                            try { discoverSubtitles(idx, manual = true) }
                            finally { refreshJob = null }
                        }
                    }
                },
                onSubtitleChosen = { key, lang ->
                    if (!isExtra) {
                        subtitleFiles.getOrNull(player.currentMediaItemIndex)?.let { vm.rememberSubtitleTrack(it.key, key) }
                        if (lang != "off") vm.rememberTracks(request.titleId, null, lang)
                    }
                },
                subOffsetMs = subOffsetMs,
                subStretchBps = subStretchBps,
                subtitleHistoryLimited = subtitleOutput.historyLimited,
                onSubTiming = { offset, stretch -> applySubTiming(offset, stretch, announce = true) },
                audioOut = audioOut,
                audioMode = audioMode,
                onAudioMode = {
                    audioMode = if (audioMode == "decode") "auto" else "decode"
                    val next = audioMode
                    vm.updateSettings { it.copy(audioOutput = next) }
                    toast = "Applies from the next video you start"
                },
                chapters = chapters,
                onChapter = { ms -> player.seekTo(ms); panel = null },
                creditsMarked = introKey()?.let { k -> vm.userState.value.intros.containsKey("$k|credits") },
                onCredits = { mark ->
                    val k = introKey()
                    val dur = player.duration
                    if (k != null) {
                        if (mark && dur != C.TIME_UNSET && dur > 0) {
                            // Kept as time before the end, so it fits episodes of different lengths.
                            vm.setIntro("$k|credits", dur - player.currentPosition, null)
                            toast = "Credits marked: Up Next starts there for this season"
                        } else if (!mark) { vm.clearIntro("$k|credits"); toast = "Credits mark cleared" }
                    }
                },
                statsOn = statsOn,
                onStats = { statsOn = !statsOn; panel = null },
                doctorWarnings = liveSettings.playbackDoctorWarnings,
                onDoctorWarnings = { vm.updateSettings { it.copy(playbackDoctorWarnings = !it.playbackDoctorWarnings) } },
                onDiagnosticReport = {
                    val file = subtitleFiles.getOrNull(player.currentMediaItemIndex)
                    val lines = playbackInfoLines(player, stats, audioOut,
                        when {
                            file == null -> "Unknown source"
                            container.offline.localVideoUri(file.key) != null -> "Downloaded copy"
                            file.host == com.ronimus.marquee.smb.LocalFs.HOST -> "Local storage"
                            else -> "NAS · ${file.share}"
                        },
                        file?.fileName.orEmpty(), file?.size ?: 0L, displayMode(activity)) +
                        listOf("Playback position: ${fmt(player.currentPosition)}", "Subtitle correction: delay=${subOffsetMs}ms stretch=${subStretchBps / 100.0}% history-limited=${subtitleOutput.historyLimited} raw-cue-lag-ms=${subtitleOutput.lastRawCueLagMs ?: "unknown"}") +
                        listOf("Subtitle refresh: $subtitleRefreshStatus",
                            "Subtitle files in live record: ${file?.subtitles?.size ?: 0}",
                            "Configured subtitle sources: ${player.currentMediaItem?.localConfiguration?.subtitleConfigurations?.size ?: 0}",
                            "Skipped external subtitle sources this session: ${file?.let { subtitleRecovery.excludedFor(it.key).size } ?: 0}") +
                        subtitleDiagnostics(player, file)
                    vm.saveProblemReport(("Marquee playback diagnostics · ${com.ronimus.marquee.BuildConfig.VERSION_NAME}\n" + lines.joinToString("\n")), playback = true)
                    panel = null
                },
                timeLeftOn = showTimeLeft,
                onTimeLeft = { showTimeLeft = !showTimeLeft; vm.updateSettings { s -> s.copy(showTimeLeft = showTimeLeft) }; panel = null },
                subStyle = SubStyle(subColor, subEdge, subPos, subFileStyles) { st ->
                    subColor = st.color; subEdge = st.edge; subPos = st.position; subFileStyles = st.fileStyles
                },
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }

        ioError?.let { msg ->
            AlertDialog(
                onDismissRequest = { ioError = null },
                title = { Text("Playback interrupted") },
                text = { Text(msg) },
                confirmButton = {
                    TextButton(onClick = {
                        ioError = null
                        val idx = player.currentMediaItemIndex.coerceIn(0, queue.lastIndex)
                        val pos = player.currentPosition.coerceAtLeast(0L)
                        val playIntent = ioRetryIntent
                        val usingOffline = container.offline.localVideoUri(queue[idx].key) != null
                        playerScope.launch {
                            // Reconnecting can take seconds; never block the TV UI thread.
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                if (!usingOffline && queue[idx].host != com.ronimus.marquee.smb.LocalFs.HOST)
                                    container.smb.invalidate(queue[idx].host)
                            }
                            if (player.currentMediaItemIndex != idx) return@launch
                            player.seekTo(idx, pos)
                            player.prepare()
                            player.playWhenReady = playIntent
                        }
                    }) { Text("Retry") }
                },
                dismissButton = { TextButton(onClick = { ioError = null; exitPlayer() }) { Text("Exit") } },
            )
        }
    }
}

private const val UP_NEXT_SECONDS = 20
/** How long the Up Next card counts down once the credits start. */
private const val CREDITS_COUNTDOWN_MS = 10_000L

@Composable
private fun SubtitleSearchPanel(
    vm: AppViewModel,
    request: PlayRequest,
    fileKey: String,
    onPicked: (path: String, language: String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier,
) {
    var results by remember { mutableStateOf<List<com.ronimus.marquee.data.SubtitleResult>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val first = remember { FocusRequester() }
    androidx.activity.compose.BackHandler(onBack = onClose)
    LaunchedEffect(fileKey) {
        try { results = vm.searchSubtitles(request, fileKey) } catch (e: Exception) { error = e.message }
    }
    Column(
        modifier.fillMaxHeight().width(440.dp).background(Color(0xEE111111)).verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text("Download subtitles", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 8.dp))
        val list = results
        when {
            error != null -> Text(error!!, color = Color(0xFFFF8A80), fontSize = 14.sp)
            list == null || busy -> Text(if (busy) "Downloading…" else "Searching…", color = TextDim)
            list.isEmpty() -> Text("No subtitles found for this video.", color = TextDim)
            else -> list.take(40).forEachIndexed { i, r ->
                OptionRow(
                    r.release.take(70),
                    "${r.language.uppercase()} · ${r.downloads} dl" + (if (r.hearingImpaired) " · HI" else "") +
                        (if (r.hashMatched) " · File hash match" else " · Timing unverified"),
                    if (i == 0) Modifier.focusRequester(first) else Modifier,
                ) {
                    busy = true
                    scope.launch {
                        try { onPicked(vm.downloadSubtitle(fileKey, r), r.language) }
                        catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (e: Exception) { error = e.message ?: e.javaClass.simpleName }
                        finally { busy = false }
                    }
                }
            }
        }
        OptionRow("Back", "", if (list.isNullOrEmpty()) Modifier.focusRequester(first) else Modifier, onClick = onClose)
    }
    LaunchedEffect(results, error) { runCatching { first.requestFocus() } }
}

@Composable
private fun UpNextCard(nextLabel: String, seconds: Int, onPlayNow: () -> Unit, onCancel: () -> Unit, modifier: Modifier) {
    val focus = remember { FocusRequester() }
    Column(modifier.width(380.dp).background(Color(0xEE111111), RoundedCornerShape(10.dp)).padding(16.dp)) {
        Text("Up next in $seconds s", color = TextDim, fontSize = 13.sp)
        Text(nextLabel, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(vertical = 8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Focusable(onClick = onPlayNow, shape = RoundedCornerShape(6.dp), modifier = Modifier.focusRequester(focus)) { f ->
                Text("Play now", color = if (f) Color.Black else Color.White, modifier = Modifier.background(if (f) Color.White else Color(0x44FFFFFF)).padding(horizontal = 14.dp, vertical = 8.dp))
            }
            Focusable(onClick = onCancel, shape = RoundedCornerShape(6.dp)) { f ->
                Text("Stop after this", color = if (f) Color.Black else Color.White, modifier = Modifier.background(if (f) Color.White else Color(0x44FFFFFF)).padding(horizontal = 14.dp, vertical = 8.dp))
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
}

@OptIn(UnstableApi::class)
@Composable
private fun OptionsPanel(
    panel: Panel,
    player: ExoPlayer,
    tweaks: Tweaks,
    equalizer: Equalizer?,
    hasLoudness: Boolean,
    onNavigate: (Panel?) -> Unit,
    onClose: () -> Unit,
    onScreenshot: () -> Unit,
    onExternal: () -> Unit,
    onExit: () -> Unit,
    onNightMode: (Boolean) -> Unit,
    introKey: String?,
    introMark: com.ronimus.marquee.model.IntroMark?,
    /** true = mark start, false = mark end, null = clear. */
    onIntro: (Boolean?) -> Unit,
    /** The viewer picked a track: (audio language, subtitle language or "off"); null = unchanged. */
    onTracksChosen: (String?, String?) -> Unit,
    subtitleFile: VideoFile?,
    tracks: Tracks,
    subtitleRefreshStatus: String,
    subtitleRefreshing: Boolean,
    onRefreshSubtitles: () -> Unit,
    onSubtitleChosen: (String?, String?) -> Unit,
    subOffsetMs: Long,
    subStretchBps: Int,
    subtitleHistoryLimited: Boolean,
    onSubTiming: (Long, Int) -> Unit,
    /** What the audio is doing right now, and the Settings choice ("auto"/"decode"). */
    audioOut: String?,
    audioMode: String,
    onAudioMode: () -> Unit,
    chapters: List<com.ronimus.marquee.data.MkvChapters.Chapter>,
    onChapter: (Long) -> Unit,
    /** Shows only: mark (true) or clear (false) where this season's end credits start. */
    creditsMarked: Boolean?,
    onCredits: (Boolean) -> Unit,
    statsOn: Boolean,
    onStats: () -> Unit,
    doctorWarnings: Boolean,
    onDoctorWarnings: () -> Unit,
    onDiagnosticReport: () -> Unit,
    timeLeftOn: Boolean,
    onTimeLeft: () -> Unit,
    subStyle: SubStyle,
    modifier: Modifier,
) {
    val first = remember(panel) { FocusRequester() }
    var firstUsed = false
    fun Modifier.firstFocus(): Modifier = if (!firstUsed) { firstUsed = true; this.focusRequester(first) } else this
    val back: () -> Unit = { if (panel == Panel.MAIN) onClose() else onNavigate(Panel.MAIN) }
    androidx.activity.compose.BackHandler(onBack = back)

    Column(
        modifier.fillMaxHeight().width(380.dp).background(Color(0xEE111111)).verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            when (panel) {
                Panel.MAIN -> "Options"; Panel.SPEED -> "Playback speed"; Panel.AUDIO -> "Audio track"; Panel.SUBS -> "Subtitles"
                Panel.SUB_SIZE -> "Subtitle size"; Panel.SUB_DELAY -> "Subtitle timing"; Panel.ASPECT -> "Aspect ratio"; Panel.EQ -> "Equalizer"; Panel.BOOST -> "Volume boost"
                Panel.SLEEP -> "Sleep timer"
                Panel.SUB_SEARCH -> "Download subtitles"
                Panel.CHAPTERS -> "Chapters"
                Panel.SUB_STYLE -> "Subtitle style"
            },
            color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 8.dp),
        )
        when (panel) {
            Panel.MAIN -> {
                OptionRow("Playback speed", "${tweaks.speed}×", Modifier.firstFocus()) { onNavigate(Panel.SPEED) }
                OptionRow("Audio track", selectedLabel(tracks, C.TRACK_TYPE_AUDIO) ?: "Default") { onNavigate(Panel.AUDIO) }
                // Title says the setting (tap to switch), the value says what's happening right now.
                OptionRow(
                    if (audioMode == "decode") "Surround: decode here" else "Surround: to receiver",
                    audioOut ?: "…",
                    onClick = onAudioMode,
                )
                if (chapters.isNotEmpty()) OptionRow("Chapters", "${chapters.size} · ${com.ronimus.marquee.data.MkvChapters.at(chapters, player.currentPosition)?.title ?: ""}") { onNavigate(Panel.CHAPTERS) }
                OptionRow("Subtitles", selectedLabel(tracks, C.TRACK_TYPE_TEXT) ?: "Off") { onNavigate(Panel.SUBS) }
                OptionRow("Download subtitles…", "From OpenSubtitles") { onNavigate(Panel.SUB_SEARCH) }
                OptionRow("Subtitle size", SUB_SIZES[tweaks.subSize].first) { onNavigate(Panel.SUB_SIZE) }
                OptionRow("Subtitle style", subStyle.summary) { onNavigate(Panel.SUB_STYLE) }
                OptionRow("Subtitle timing", if (subOffsetMs == 0L && subStretchBps == 0) "Original timing" else "%+.2fs · +%.2f%%".format(Locale.US, subOffsetMs / 1000.0, subStretchBps / 100.0)) { onNavigate(Panel.SUB_DELAY) }
                OptionRow("Aspect ratio", ASPECTS[tweaks.aspect].first) { onNavigate(Panel.ASPECT) }
                if (equalizer != null) OptionRow("Equalizer", if (tweaks.eqPreset < 0) "Off" else equalizer.getPresetName(tweaks.eqPreset.toShort())) { onNavigate(Panel.EQ) }
                if (hasLoudness) OptionRow("Volume boost", BOOSTS[tweaks.boost].first) { onNavigate(Panel.BOOST) }
                if (Build.VERSION.SDK_INT >= 28) OptionRow("Night mode", if (tweaks.night) "On — quieter peaks, clearer dialogue" else "Off") {
                    tweaks.night = !tweaks.night
                    onNightMode(tweaks.night)
                }
                OptionRow("Brightness", signed(tweaks.brightness)) { tweaks.brightness = nextStep(tweaks.brightness) }
                OptionRow("Contrast", signed(tweaks.contrast)) { tweaks.contrast = nextStep(tweaks.contrast) }
                OptionRow("Saturation", signed(tweaks.saturation)) { tweaks.saturation = nextStep(tweaks.saturation) }
                if (tweaks.brightness != 0f || tweaks.contrast != 0f || tweaks.saturation != 0f) {
                    OptionRow("Reset picture", "") { tweaks.brightness = 0f; tweaks.contrast = 0f; tweaks.saturation = 0f }
                }
                OptionRow("Sleep timer", sleepLabel(tweaks)) { onNavigate(Panel.SLEEP) }
                OptionRow("Time left", if (timeLeftOn) "Shown with the controls: time left and when it ends" else "Off", onClick = onTimeLeft)
                OptionRow("Playback Doctor", if (statsOn) "Shown: codecs, bitrate, buffer, dropped frames and diagnostic hints" else "Show live diagnostics", onClick = onStats)
                OptionRow("Playback Doctor warnings", if (doctorWarnings) "On" else "Off — statistics only", onClick = onDoctorWarnings)
                OptionRow("Save playback diagnostics", "Save current playback statistics to NAS", onClick = onDiagnosticReport)
                OptionRow("Screenshot", "Saved to Pictures/Marquee", onClick = onScreenshot)
                if (introKey != null) {
                    val mark = introMark
                    OptionRow("Intro starts here", mark?.let { "Marked at ${fmt(it.startMs)}" } ?: "Mark the start of this season's intro") { onIntro(true) }
                    OptionRow("Intro ends here", mark?.takeIf { it.endMs > 0 }?.let { "Marked at ${fmt(it.endMs)}" } ?: "Then mark the end — Skip Intro appears on every episode") { onIntro(false) }
                    if (mark != null) OptionRow("Clear this season's intro", "") { onIntro(null) }
                }
                if (creditsMarked != null) {
                    OptionRow("Credits start here", if (creditsMarked) "Marked: Up Next starts when the credits do" else "Mark where this season's end credits begin") { onCredits(true) }
                    if (creditsMarked) OptionRow("Clear this season's credits mark", "") { onCredits(false) }
                }
                OptionRow("Open in another player", "Continues from here", onClick = onExternal)
                OptionRow("Exit player", "Your place is saved", onClick = onExit)
            }
            Panel.SPEED -> SPEEDS.forEach { s ->
                OptionRow("${s}×", if (s == tweaks.speed) "✓" else "", if (s == tweaks.speed) Modifier.firstFocus() else Modifier) { tweaks.speed = s; onNavigate(Panel.MAIN) }
            }
            Panel.AUDIO -> {
                val groups = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
                if (groups.isEmpty()) Text("No audio tracks", color = TextDim)
                groups.forEach { g ->
                    for (i in 0 until g.length) {
                        val f = g.getTrackFormat(i)
                        val supported = g.isTrackSupported(i)
                        OptionRow(describeTrack(f), (if (g.isTrackSelected(i)) "✓ " else "") + if (supported) "" else "not supported here",
                            if (g.isTrackSelected(i)) Modifier.firstFocus() else Modifier) {
                            if (supported) {
                                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                                    .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i)).build()
                                onTracksChosen(f.language, null)
                                onNavigate(Panel.MAIN)
                            }
                        }
                    }
                }
            }
            Panel.SUBS -> {
                val off = player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
                OptionRow("Off", if (off) "✓" else "", Modifier.firstFocus()) {
                    onSubtitleChosen("off", "off")
                    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                        .clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
                    onNavigate(Panel.MAIN)
                }
                OptionRow("Refresh subtitles", if (subtitleRefreshing) "Refreshing…" else "Reload available subtitle files", onClick = onRefreshSubtitles)
                Text(subtitleRefreshStatus, color = TextDim, fontSize = 13.sp, modifier = Modifier.padding(vertical = 4.dp))
                tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }.forEach { g ->
                    for (i in 0 until g.length) {
                        val format = g.getTrackFormat(i)
                        val supported = g.isTrackSupported(i)
                        val source = subtitleSource(player, format, subtitleFile)
                        val detail = (if (!off && g.isTrackSelected(i)) "✓ · " else "") + source +
                            (if (supported) "" else " · Not supported")
                        OptionRow(describeTrack(format), detail) {
                            if (supported) {
                                onSubtitleChosen(subtitleKey(player, format), format.language)
                                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                    .setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i)).build()
                                onNavigate(Panel.MAIN)
                            }
                        }
                    }
                }
            }
            Panel.SUB_DELAY -> {
                Text("Delay: %+.2fs · Stretch: +%.2f%%".format(Locale.US, subOffsetMs / 1000.0, subStretchBps / 100.0),
                    color = Color.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 4.dp))
                OptionRow("Later by 0.25s", "Words appear too early", Modifier.firstFocus()) { onSubTiming(subOffsetMs + 250, subStretchBps) }
                OptionRow("Earlier by 0.25s", "Words appear too late") { onSubTiming(subOffsetMs - 250, subStretchBps) }
                OptionRow("Later by 1s", "") { onSubTiming(subOffsetMs + 1000, subStretchBps) }
                OptionRow("Earlier by 1s", "") { onSubTiming(subOffsetMs - 1000, subStretchBps) }
                Text("If subtitles get further ahead as the movie plays, increase stretch. +0.10% adds 3.6s per hour.", color = TextDim, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
                OptionRow("Stretch +0.10%", "Slower subtitle timeline") { onSubTiming(subOffsetMs, subStretchBps + 10) }
                OptionRow("Stretch −0.10%", "Less correction") { onSubTiming(subOffsetMs, subStretchBps - 10) }
                OptionRow("Stretch +1.00%", "Adds 36s per hour") { onSubTiming(subOffsetMs, subStretchBps + 100) }
                OptionRow("Stretch −1.00%", "") { onSubTiming(subOffsetMs, subStretchBps - 100) }
                OptionRow("25 to 23.976 fps", "+4.27% stretch") { onSubTiming(subOffsetMs, 427) }
                OptionRow("Reset timing", "Original subtitle timestamps") { onSubTiming(0L, 0) }
                if (subtitleHistoryLimited) Text("Cue history limit reached. A matching subtitle file is recommended if cues are missing.", color = Color(0xFFFFD180), fontSize = 13.sp)
                Text("Saved per video. Reset timing when comparing a different subtitle track. Delay and stretch do not change playback speed. Earlier-than-source timing needs a separate subtitle file. Large corrections may need a restart from the beginning to build cue history.", color = TextDim, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
            }
            Panel.SUB_SIZE -> SUB_SIZES.forEachIndexed { i, (name, _) ->
                OptionRow(name, if (i == tweaks.subSize) "✓" else "", if (i == tweaks.subSize) Modifier.firstFocus() else Modifier) { tweaks.subSize = i; onNavigate(Panel.MAIN) }
            }
            Panel.ASPECT -> ASPECTS.forEachIndexed { i, (name, _) ->
                OptionRow(name, if (i == tweaks.aspect) "✓" else "", if (i == tweaks.aspect) Modifier.firstFocus() else Modifier) { tweaks.aspect = i; onNavigate(Panel.MAIN) }
            }
            Panel.EQ -> {
                OptionRow("Off", if (tweaks.eqPreset < 0) "✓" else "", Modifier.firstFocus()) { tweaks.eqPreset = -1; onNavigate(Panel.MAIN) }
                val count = equalizer?.runCatching { numberOfPresets.toInt() }?.getOrNull() ?: 0
                for (i in 0 until count) {
                    OptionRow(equalizer!!.getPresetName(i.toShort()), if (i == tweaks.eqPreset) "✓" else "") { tweaks.eqPreset = i; onNavigate(Panel.MAIN) }
                }
            }
            Panel.BOOST -> BOOSTS.forEachIndexed { i, (name, _) ->
                OptionRow(name, if (i == tweaks.boost) "✓" else "", if (i == tweaks.boost) Modifier.firstFocus() else Modifier) { tweaks.boost = i; onNavigate(Panel.MAIN) }
            }
            Panel.SUB_SEARCH -> {} // rendered by SubtitleSearchPanel
            Panel.SUB_STYLE -> {
                // Each row cycles through its choices; the subtitles on screen change as you go.
                OptionRow("Colour", SUB_COLORS.firstOrNull { it.first == subStyle.color }?.second?.first ?: "White", Modifier.firstFocus()) {
                    val i = SUB_COLORS.indexOfFirst { it.first == subStyle.color }
                    subStyle.onChange(subStyle.copy(color = SUB_COLORS[(i + 1) % SUB_COLORS.size].first))
                }
                OptionRow("Edge", SUB_EDGES.firstOrNull { it.first == subStyle.edge }?.second ?: "Outline") {
                    val i = SUB_EDGES.indexOfFirst { it.first == subStyle.edge }
                    subStyle.onChange(subStyle.copy(edge = SUB_EDGES[(i + 1) % SUB_EDGES.size].first))
                }
                OptionRow("Height", SUB_POSITIONS[subStyle.position].first) {
                    subStyle.onChange(subStyle.copy(position = (subStyle.position + 1) % SUB_POSITIONS.size))
                }
                OptionRow("Styling in the subtitle file", if (subStyle.fileStyles) "Used (colours/fonts from the file)" else "Ignored (always your style)") {
                    subStyle.onChange(subStyle.copy(fileStyles = !subStyle.fileStyles))
                }
                OptionRow("Back", "") { onNavigate(Panel.MAIN) }
            }
            Panel.CHAPTERS -> {
                val now = com.ronimus.marquee.data.MkvChapters.at(chapters, player.currentPosition)
                chapters.forEachIndexed { i, ch ->
                    val here = ch == now
                    OptionRow((if (here) "▶ " else "") + "${i + 1}. ${ch.title}", fmt(ch.startMs), if (here) Modifier.firstFocus() else Modifier) { onChapter(ch.startMs) }
                }
            }
            Panel.SLEEP -> SLEEP.forEach { (name, minutes) ->
                OptionRow(name, if (minutes == tweaks.sleepMinutes) "✓" else "", if (minutes == tweaks.sleepMinutes) Modifier.firstFocus() else Modifier) {
                    tweaks.sleepMinutes = minutes
                    tweaks.sleepStartedMs = System.currentTimeMillis()
                    onNavigate(Panel.MAIN)
                }
            }
        }
    }
    LaunchedEffect(panel) { runCatching { first.requestFocus() } }
}

@Composable
private fun OptionRow(title: String, value: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Focusable(onClick = onClick, focusScale = 1.02f, shape = RoundedCornerShape(6.dp), modifier = modifier.fillMaxWidth()) { focused ->
        val titleColor = if (focused) Color.Black else Color.White
        val valueColor = if (focused) Color.DarkGray else TextDim
        val rowModifier = Modifier.fillMaxWidth().background(if (focused) Color.White else SurfaceRaised)
            .padding(horizontal = 14.dp, vertical = 10.dp)
        // Long descriptions get the full width; compact values cannot squeeze the title to a few letters.
        if (value.length > 27) {
            Column(rowModifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, color = titleColor, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(value, color = valueColor, fontSize = 13.sp)
            }
        } else {
            Row(rowModifier, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, color = titleColor, fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                if (value.isNotEmpty()) Text(value, color = valueColor, fontSize = 13.sp,
                    textAlign = TextAlign.End, modifier = Modifier.weight(0.85f, fill = false))
            }
        }
    }
}

private fun nextStep(v: Float): Float {
    val i = PICTURE_STEPS.indexOfFirst { kotlin.math.abs(it - v) < 0.001f }
    return PICTURE_STEPS[(i + 1).mod(PICTURE_STEPS.size)]
}

private fun signed(v: Float): String = if (v == 0f) "Normal" else "%+d".format((v * 100).toInt())

private fun sleepLabel(t: Tweaks): String = when (t.sleepMinutes) {
    0 -> "Off"
    -1 -> "End of this video"
    else -> {
        val left = t.sleepMinutes - ((System.currentTimeMillis() - t.sleepStartedMs) / 60_000).toInt()
        "${left.coerceAtLeast(0)} min left"
    }
}

private fun selectedLabel(tracks: Tracks, type: Int): String? =
    tracks.groups.filter { it.type == type }.firstNotNullOfOrNull { g ->
        (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let { describeTrack(g.getTrackFormat(it)) }
    }

private fun hasMergedSubtitles(player: ExoPlayer): Boolean =
    player.currentMediaItem?.localConfiguration?.subtitleConfigurations?.isNotEmpty() == true

private fun subtitleKey(player: ExoPlayer, format: Format): String? =
    SubtitleIdentity.key(format.id, hasMergedSubtitles(player))

private fun subtitleSource(player: ExoPlayer, format: Format, file: VideoFile?): String {
    val sidecar = SubtitleIdentity.sidecarKey(format.id)
    if (sidecar != null) {
        val name = file?.subtitles?.firstOrNull { SubtitleIdentity.sidecarId(it) == sidecar }
            ?.substringAfterLast('/')
        return name?.let { "File: $it" } ?: "External subtitle"
    }
    return if (hasMergedSubtitles(player) && format.id?.startsWith("0:") != true)
        "Source unidentified" else "Embedded"
}

private fun subtitleDiagnostics(player: ExoPlayer, file: VideoFile?): List<String> =
    player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }.flatMap { g ->
        (0 until g.length).map { i ->
            val format = g.getTrackFormat(i)
            "Subtitle track: ${if (g.isTrackSelected(i)) "selected" else "not selected"} · " +
                "${describeTrack(format)} · ${subtitleSource(player, format, file)} · id=${format.id ?: "unknown"}"
        }
    }

private fun describeTrack(f: Format): String {
    val lang = f.language?.takeIf { it != "und" }?.let { Locale.forLanguageTag(it).displayLanguage }
    val channels = when (f.channelCount) { Format.NO_VALUE -> null; 1 -> "mono"; 2 -> "stereo"; 6 -> "5.1"; 8 -> "7.1"; else -> "${f.channelCount}ch" }
    return listOfNotNull(f.label, lang, describeCodec(f).takeIf { it.isNotEmpty() }, channels).distinct().joinToString(" · ").ifEmpty { "Track" }
}

private fun describeCodec(f: Format): String {
    val mime = if (f.sampleMimeType == MimeTypes.APPLICATION_MEDIA3_CUES) f.codecs else f.sampleMimeType
    return when (mime) {
    MimeTypes.AUDIO_TRUEHD -> "TrueHD"
    MimeTypes.AUDIO_DTS -> "DTS"
    MimeTypes.AUDIO_DTS_HD -> "DTS-HD"
    MimeTypes.AUDIO_DTS_EXPRESS -> "DTS Express"
    MimeTypes.AUDIO_AC3 -> "Dolby Digital"
    MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC -> "Dolby Digital Plus"
    MimeTypes.AUDIO_AC4 -> "AC-4"
    MimeTypes.AUDIO_AAC -> "AAC"
    MimeTypes.AUDIO_OPUS -> "Opus"
    MimeTypes.AUDIO_FLAC -> "FLAC"
    MimeTypes.AUDIO_MPEG -> "MP3"
    MimeTypes.VIDEO_H265 -> "HEVC"
    MimeTypes.VIDEO_H264 -> "H.264"
    MimeTypes.VIDEO_AV1 -> "AV1"
    MimeTypes.VIDEO_VP9 -> "VP9"
    MimeTypes.VIDEO_DOLBY_VISION -> "Dolby Vision"
    MimeTypes.APPLICATION_SUBRIP -> "SRT"
    MimeTypes.TEXT_SSA -> "SSA/ASS"
    MimeTypes.APPLICATION_PGS -> "PGS"
    MimeTypes.APPLICATION_VOBSUB -> "VobSub"
    MimeTypes.TEXT_VTT -> "WebVTT"
    else -> if (f.sampleMimeType == MimeTypes.APPLICATION_MEDIA3_CUES) "Subtitles" else mime?.substringAfter('/')?.uppercase() ?: ""
    }
}

/**
 * Starting track choice: what you picked last time for this title, else the Settings defaults.
 * Subtitles in FORCED mode ignore "default"-flagged tracks so only forced ones (foreign dialogue)
 * show; OFF ignores both. You can still pick any track in Options.
 */
private fun preferredTracks(
    base: androidx.media3.common.TrackSelectionParameters,
    settings: com.ronimus.marquee.data.AppSettings,
    memory: com.ronimus.marquee.ui.AppViewModel.TrackMemory?,
    fileSubtitleChoice: String? = null,
): androidx.media3.common.TrackSelectionParameters {
    val b = base.buildUpon()
    (memory?.audio ?: settings.audioLanguage.ifBlank { null })?.let { b.setPreferredAudioLanguage(it) }
    val subLang = settings.subtitleLanguages.split(',', ' ', ';').map { it.trim() }.firstOrNull { it.isNotEmpty() }
    val explicitOff = fileSubtitleChoice == "off" || (fileSubtitleChoice == null && memory?.text == "off")
    b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, explicitOff)
        .setPreferredTextLanguage(null).setSelectUndeterminedTextLanguage(false)
    when {
        explicitOff -> b.setIgnoredTextSelectionFlags(C.SELECTION_FLAG_DEFAULT or C.SELECTION_FLAG_FORCED)
        memory?.text != null && memory.text != "off" -> b.setPreferredTextLanguage(memory.text)
            .setSelectUndeterminedTextLanguage(true).setIgnoredTextSelectionFlags(0)
        fileSubtitleChoice != null -> b.setPreferredTextLanguage(subLang)
            .setSelectUndeterminedTextLanguage(true).setIgnoredTextSelectionFlags(0)
        settings.subtitleMode == "ALWAYS" -> b.setPreferredTextLanguage(subLang).setSelectUndeterminedTextLanguage(true)
            .setIgnoredTextSelectionFlags(0)
        settings.subtitleMode == "OFF" -> b.setIgnoredTextSelectionFlags(C.SELECTION_FLAG_DEFAULT or C.SELECTION_FLAG_FORCED)
        else -> b.setIgnoredTextSelectionFlags(C.SELECTION_FLAG_DEFAULT)
    }
    return b.build()
}

private fun subtitlePathsForPlayback(
    f: VideoFile, offline: com.ronimus.marquee.data.OfflineStore?,
    excludedSubtitleIds: Set<String>,
): List<String> = eligibleSidecars(
    SubtitleDiscovery.playable(f.subtitles), offlineVideo = offline?.localVideoUri(f.key) != null,
    hasLocalCopy = { offline?.localSubtitleUri(f.key, it) != null },
    excluded = { excludedSubtitleIds.isNotEmpty() && SubtitleIdentity.sidecarId(it) in excludedSubtitleIds },
)

private fun mediaItem(
    f: VideoFile, label: String, shifted: Map<String, android.net.Uri>? = null,
    /** A downloaded copy on this device: played instead of the NAS file. */
    offline: com.ronimus.marquee.data.OfflineStore? = null,
    excludedSubtitleIds: Set<String> = emptySet(),
): MediaItem {
    val localVideo = offline?.localVideoUri(f.key)
    val paths = subtitlePathsForPlayback(f, offline, excludedSubtitleIds)
    val subs = paths.mapNotNull { path ->
        val mime = when (FilenameParser.extension(path)) {
            "srt" -> MimeTypes.APPLICATION_SUBRIP
            "ass", "ssa" -> MimeTypes.TEXT_SSA
            "vtt" -> MimeTypes.TEXT_VTT
            else -> return@mapNotNull null // MicroDVD .sub needs a frame rate; not supported by Media3
        }
        // "Movie.en.forced.srt" → language "en", label "en forced"
        val tags = SubtitleDiscovery.tags(f.fileName, path)
        val lang = SubtitleDiscovery.language(f.fileName, path)
        val localSub = offline?.localSubtitleUri(f.key, path)
        // A local subtitle may disappear between filter and configuration; never fall back to NAS.
        val source = shifted?.get(path) ?: localSub ?: if (localVideo != null) return@mapNotNull null
            else SmbUri.build(f.host, f.share, path)
        MediaItem.SubtitleConfiguration.Builder(source)
            .setMimeType(mime)
            .setId(SubtitleIdentity.sidecarId(path))
            .setLanguage(lang)
            .setLabel(tags.ifEmpty { "External" })
            .setSelectionFlags(if (tags.contains("forced", true)) C.SELECTION_FLAG_FORCED else 0)
            .build()
    }
    return MediaItem.Builder()
        .setUri(localVideo ?: SmbUri.build(f.host, f.share, f.path))
        .setMediaId(f.key)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(label).build())
        .setSubtitleConfigurations(subs)
        .build()
}

private fun fmt(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

private fun takeScreenshot(context: Context, view: SurfaceView, label: String, onDone: (String) -> Unit) {
    if (view.width == 0 || view.height == 0) return onDone("Screenshot failed")
    val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
    PixelCopy.request(view, bmp, { result ->
        if (result != PixelCopy.SUCCESS) return@request onDone("Screenshot failed (protected or not ready)")
        val name = label.replace(Regex("""[^\w .-]+"""), "_").take(60) + " " + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".png"
        val ok = runCatching { savePng(context, bmp, name) }.isSuccess
        onDone(if (ok) "Screenshot saved" else "Couldn't save screenshot")
    }, Handler(Looper.getMainLooper()))
}

private fun savePng(context: Context, bmp: Bitmap, name: String) {
    if (Build.VERSION.SDK_INT >= 29) {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Marquee")
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("insert failed")
        context.contentResolver.openOutputStream(uri)!!.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    } else {
        // Pre-Android 10 needs a storage permission for shared Pictures; use the app's own folder instead.
        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "Marquee").apply { mkdirs() }
        FileOutputStream(File(dir, name)).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

fun Context.findActivity(): Activity {
    var c = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    error("No activity")
}

/**
 * Switches the TV to a refresh rate that's a whole multiple of the video's frame rate (24p film →
 * 24/48/120 Hz) at the current resolution, removing the judder of showing 24 fps at 60 Hz. The TV
 * may blank for a second while it switches.
 */
private fun matchDisplayMode(activity: Activity, fps: Float) {
    if (Build.VERSION.SDK_INT < 23) return
    @Suppress("DEPRECATION")
    val display = (if (Build.VERSION.SDK_INT >= 30) activity.display else activity.windowManager.defaultDisplay) ?: return
    val current = display.mode
    val candidates = display.supportedModes.filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
    fun multiple(rate: Float): Int? = (1..5).firstOrNull { k -> kotlin.math.abs(rate - fps * k) < 0.02f * k }
    val best = candidates.filter { multiple(it.refreshRate) != null }.minByOrNull { multiple(it.refreshRate)!! } ?: return
    if (best.modeId == current.modeId) return
    val attrs = activity.window.attributes
    if (attrs.preferredDisplayModeId != best.modeId) {
        attrs.preferredDisplayModeId = best.modeId
        activity.window.attributes = attrs
    }
}

private fun restoreDisplayMode(activity: Activity) {
    if (Build.VERSION.SDK_INT < 23) return
    val attrs = activity.window.attributes
    if (attrs.preferredDisplayModeId != 0) {
        attrs.preferredDisplayModeId = 0
        activity.window.attributes = attrs
    }
}

@androidx.annotation.RequiresApi(28)
private fun nightModeEffect(session: Int): android.media.audiofx.DynamicsProcessing {
    val config = android.media.audiofx.DynamicsProcessing.Config.Builder(
        android.media.audiofx.DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
        2, false, 0, true, 1, false, 0, true,
    ).build()
    // One full-range compressor band: −30 dB threshold, 4:1, with make-up gain to lift dialogue.
    config.setMbcBandAllChannelsTo(0, android.media.audiofx.DynamicsProcessing.MbcBand(
        true, 20000f, 3f, 80f, 4f, -30f, 6f, -90f, 1f, 0f, 9f,
    ))
    config.setLimiterAllChannelsTo(android.media.audiofx.DynamicsProcessing.Limiter(
        true, true, 0, 1f, 60f, 10f, -3f, 0f,
    ))
    return android.media.audiofx.DynamicsProcessing(0, session, config).apply { setEnabled(false) }
}

/** Scrub preview: thumbnail and time above a progress bar with the target marked. */
@Composable
private fun ScrubOverlay(target: Long, duration: Long, thumbs: SeekThumbnails?, chapterTitle: String?, chapterStarts: List<Long>, timeLeft: Boolean, modifier: Modifier) {
    val latest by (thumbs?.latest ?: kotlinx.coroutines.flow.MutableStateFlow(null)).collectAsState()
    val problem by (thumbs?.problem ?: kotlinx.coroutines.flow.MutableStateFlow(null)).collectAsState()
    val exact = thumbs?.frameFor(target)
    // Show the exact frame when ready, else the last one made (dimmed) so the box doesn't flash empty.
    val shown = exact ?: latest?.second
    val isExact = exact != null || (latest?.first == thumbs?.bucketOf(target))
    val frac = if (duration > 0) (target.toFloat() / duration).coerceIn(0f, 1f) else 0f
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxWidth()) {
        val boxW = 240.dp
        val x = ((maxWidth - boxW) * frac).coerceAtLeast(0.dp)
        Column(Modifier.fillMaxWidth()) {
            Column(Modifier.offset(x = x).width(boxW), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier.width(boxW).height(boxW * 9 / 16).clip(RoundedCornerShape(6.dp)).background(Color.Black)
                        .border(2.dp, Color(0xE6FFFFFF), RoundedCornerShape(6.dp)),
                ) {
                    if (shown != null) androidx.compose.foundation.Image(
                        shown.asImageBitmap(), null, contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (problem != null && shown == null) {
                        Text(problem!!, color = Color(0xFFDDDDDD), fontSize = 12.sp, modifier = Modifier.align(Alignment.Center).padding(10.dp))
                    } else if (!isExact && problem == null) {
                        // Still making this picture: keep the last one fully visible and show a small spinner.
                        androidx.compose.material3.CircularProgressIndicator(
                            color = Color.White, strokeWidth = 2.dp,
                            modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(18.dp),
                        )
                    }
                }
                Text(fmt(target) + (if (duration > 0) "  /  ${fmt(duration)}" else "") +
                    (if (timeLeft && duration > 0) "   ·   " + com.ronimus.marquee.data.TimeLeft.left(duration - target) + " from here" else ""), color = Color.White, fontSize = 16.sp,
                    modifier = Modifier.padding(top = 6.dp).background(Color(0x99000000), RoundedCornerShape(4.dp)).padding(horizontal = 8.dp, vertical = 2.dp))
                chapterTitle?.let {
                    Text(it, color = Color(0xFFDDDDDD), fontSize = 13.sp, maxLines = 1,
                        modifier = Modifier.padding(top = 2.dp).background(Color(0x99000000), RoundedCornerShape(4.dp)).padding(horizontal = 8.dp, vertical = 1.dp))
                }
            }
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.padding(top = 10.dp).fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(Color(0x66FFFFFF))) {
                Box(Modifier.fillMaxWidth(frac).fillMaxHeight().background(Color(0xFFE50914)))
                // Chapter starts as small ticks on the bar.
                if (duration > 0) chapterStarts.filter { it > 0 }.forEach { st ->
                    Box(Modifier.offset(x = maxWidth * (st.toFloat() / duration).coerceIn(0f, 1f)).width(2.dp).fillMaxHeight().background(Color(0xCC000000)))
                }
            }
        }
    }
}

/**
 * The player's renderers. With [decodeAudio], audio is always decoded here to PCM: a sink built
 * without a context assumes no receiver passthrough. Otherwise Media3 sends Dolby/DTS untouched to a
 * receiver or TV that reports support for it (and decodes what it doesn't support).
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private fun renderersFactory(context: android.content.Context, decodeAudio: Boolean, subtitleOutput: SubtitleTimingOutput): DefaultRenderersFactory =
    object : DefaultRenderersFactory(context) {
        @Suppress("DEPRECATION") // the context-free builder is exactly "no passthrough"
        override fun buildAudioSink(context: android.content.Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean) =
            if (!decodeAudio) super.buildAudioSink(context, enableFloatOutput, enableAudioTrackPlaybackParams)
            else androidx.media3.exoplayer.audio.DefaultAudioSink.Builder()
                .setEnableFloatOutput(enableFloatOutput)
                .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                .build()

        override fun buildTextRenderers(
            context: Context,
            output: androidx.media3.exoplayer.text.TextOutput,
            outputLooper: Looper,
            extensionRendererMode: Int,
            out: java.util.ArrayList<androidx.media3.exoplayer.Renderer>,
        ) {
            super.buildTextRenderers(context, subtitleOutput.wrap(output, outputLooper), outputLooper, extensionRendererMode, out)
        }
    }

/** "Dolby TrueHD → receiver (bitstream)" or "Decoded here · 5.1 PCM". */
private fun describeAudioOutput(encoding: Int, channelConfig: Int): String = when (encoding) {
    C.ENCODING_AC3 -> "Dolby Digital → receiver (bitstream)"
    C.ENCODING_E_AC3 -> "Dolby Digital Plus → receiver (bitstream)"
    C.ENCODING_E_AC3_JOC -> "Dolby Atmos (DD+) → receiver (bitstream)"
    C.ENCODING_AC4 -> "Dolby AC-4 → receiver (bitstream)"
    C.ENCODING_DOLBY_TRUEHD -> "Dolby TrueHD / Atmos → receiver (bitstream)"
    C.ENCODING_DTS -> "DTS → receiver (bitstream)"
    C.ENCODING_DTS_HD -> "DTS-HD → receiver (bitstream)"
    C.ENCODING_DTS_UHD_P2 -> "DTS:X → receiver (bitstream)"
    else -> {
        val ch = Integer.bitCount(channelConfig)
        val layout = when (ch) { 1 -> "mono"; 2 -> "stereo"; 6 -> "5.1"; 8 -> "7.1"; else -> "$ch ch" }
        "Decoded here · $layout PCM"
    }
}

/** Chapters of [f], from the downloaded copy when there is one, else from the NAS. Empty if none. */
private fun readChapters(context: android.content.Context, container: com.ronimus.marquee.AppContainer, f: VideoFile): List<com.ronimus.marquee.data.MkvChapters.Chapter> =
    runCatching {
        val local = container.offline.localVideoUri(f.key)
        if (local != null) {
            context.contentResolver.openFileDescriptor(local, "r")!!.use { pfd ->
                java.io.FileInputStream(pfd.fileDescriptor).channel.use { ch ->
                    com.ronimus.marquee.data.MkvChapters.read { pos, len ->
                        val buf = java.nio.ByteBuffer.allocate(len)
                        val n = ch.read(buf, pos)
                        if (n <= 0) ByteArray(0) else buf.array().copyOf(n)
                    }
                }
            }
        } else container.fs.open(f.host, f.share, f.path).use { src ->
            com.ronimus.marquee.data.MkvChapters.read { pos, len ->
                if (pos >= src.size) ByteArray(0) else {
                    val want = minOf(len.toLong(), src.size - pos).toInt()
                    val buf = ByteArray(want)
                    var got = 0
                    while (got < want) { val n = src.read(buf, pos + got, got, want - got); if (n <= 0) break; got += n }
                    buf.copyOf(got)
                }
            }
        }
    }.onFailure { android.util.Log.w("Marquee", "couldn't read chapters of ${f.path}", it) }.getOrDefault(emptyList())


/** Counters for the Playback info overlay, filled in by the player's analytics listener. */
private class PlaybackStats(val startup: StartupTrace) {
    var videoDecoder: String? = null
    var audioDecoder: String? = null
    var droppedFrames: Int = 0
    var bandwidth: Long = 0
    var lastReadBps: Long = 0
}

@OptIn(UnstableApi::class)
@Composable
private fun PlaybackInfoOverlay(
    player: ExoPlayer, stats: PlaybackStats, audioOut: String?, source: String, fileName: String, fileSize: Long,
    showWarnings: Boolean, display: () -> android.view.Display.Mode?, modifier: Modifier,
) {
    var lines by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(player, audioOut, source, fileName, fileSize, showWarnings) {
        while (true) {
            lines = playbackInfoLines(player, stats, audioOut, source, fileName, fileSize, display()).filter { !it.startsWith("Startup: ") && (showWarnings || !it.startsWith("Doctor: ")) }
            delay(1_000)
        }
    }
    Column(modifier.background(Color(0xCC000000), RoundedCornerShape(8.dp)).padding(12.dp)) {
        lines.forEach { Text(it, color = Color.White, fontSize = 12.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace) }
    }
}

@OptIn(UnstableApi::class)
private fun playbackInfoLines(
    player: ExoPlayer, stats: PlaybackStats, audioOut: String?, source: String, fileName: String, fileSize: Long, mode: android.view.Display.Mode?,
): List<String> = buildList {
    fun mbps(bps: Long) = if (bps <= 0) "–" else "%.1f Mbit/s".format(bps / 1_000_000.0)
    add(fileName.ifEmpty { "–" })
    val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0 }
    add("Source: $source" + (if (fileSize > 0) " · %.2f GB".format(fileSize / 1e9) else "") +
        (com.ronimus.marquee.data.PlaybackDoctor.averageBitrate(fileSize, dur ?: 0L)?.let { " · avg ${mbps(it)}" } ?: ""))
    player.videoFormat?.let { v ->
        val hdr = when (v.colorInfo?.colorTransfer) {
            C.COLOR_TRANSFER_ST2084 -> " · HDR10 (PQ)"
            C.COLOR_TRANSFER_HLG -> " · HLG"
            else -> ""
        }
        val dv = if (v.sampleMimeType == androidx.media3.common.MimeTypes.VIDEO_DOLBY_VISION) " · Dolby Vision" else ""
        val fps = if (v.frameRate > 0) " · %.3f fps".format(v.frameRate) else ""
        add("Video: ${v.codecs ?: v.sampleMimeType} · ${v.width}×${v.height}$fps$hdr$dv" + (if (v.bitrate > 0) " · ${mbps(v.bitrate.toLong())}" else ""))
        add("  decoder ${stats.videoDecoder ?: "–"} · dropped ${stats.droppedFrames}")
    }
    player.audioFormat?.let { a ->
        add("Audio: ${a.codecs ?: a.sampleMimeType} · ${a.channelCount} ch · ${a.sampleRate} Hz" + (a.language?.let { " · $it" } ?: ""))
        add("  ${audioOut ?: "starting…"}" + (stats.audioDecoder?.let { " · $it" } ?: ""))
    }
    val subtitle = player.currentTracks.groups.firstOrNull { it.type == C.TRACK_TYPE_TEXT && it.isSelected }
    val subtitleFormat = subtitle?.let { group -> (0 until group.length).firstOrNull { group.isTrackSelected(it) }?.let(group::getTrackFormat) }
    add("Subtitles: " + (subtitleFormat?.let { "${describeCodec(it)} · ${it.sampleMimeType ?: "unknown"} · ${it.language ?: "unknown language"}" } ?: "off"))
    add("Subtitle events: ${stats.startup.cueUpdates} · bitmap updates ${stats.startup.bitmapCueUpdates} · active ${stats.startup.activeCues}")
    add("Playback: ready=${player.playWhenReady} · state=${player.playbackState} · suppression=${player.playbackSuppressionReason}")
    addAll(stats.startup.snapshot().map { "Startup: $it" })
    add("Buffer: %.1f s ahead".format(player.totalBufferedDuration / 1000.0) + " · read ${mbps(stats.lastReadBps)} · estimate ${mbps(stats.bandwidth)}")
    mode?.let { add("Display: ${it.physicalWidth}×${it.physicalHeight} @ %.3f Hz".format(it.refreshRate)) }
    val average = com.ronimus.marquee.data.PlaybackDoctor.averageBitrate(fileSize, dur ?: 0L)
    addAll(com.ronimus.marquee.data.PlaybackDoctor.hints(average, stats.bandwidth, player.totalBufferedDuration, stats.droppedFrames, player.playbackState == Player.STATE_BUFFERING, source.startsWith("NAS")).map { "Doctor: $it" })
}

/** The display's current mode; Activity.getDisplay needs API 30, so this uses the older call. */
@Suppress("DEPRECATION")
private fun displayMode(activity: android.app.Activity): android.view.Display.Mode? = activity.windowManager.defaultDisplay?.mode
