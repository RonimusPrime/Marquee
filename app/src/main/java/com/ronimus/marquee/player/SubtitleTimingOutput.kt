@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.ronimus.marquee.player

import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.Tracks
import androidx.media3.common.text.CueGroup
import androidx.media3.exoplayer.text.TextOutput

/**
 * Delay/stretches subtitle presentation on the application looper, leaving Media3's
 * actual text renderer, audio/video clock and media source lifecycle intact.
 *
 * All raw cue groups (including empty ones) are timed against the media position, not wall
 * time. A seek, item or text-track change discards old cues. With correction at zero,
 * the original Media3 output is forwarded immediately.
 */
internal class SubtitleTimingOutput(
    private val timingFor: (String) -> SubtitleTiming,
) : Player.Listener {
    private val handler = Handler(Looper.getMainLooper())
    private val history = SubtitleCueHistory<CueGroup>()
    private val period = Timeline.Period()
    private var player: Player? = null
    private var downstream: TextOutput? = null
    private var timing = SubtitleTiming()
    private var shown: SubtitleCueHistory.Event<CueGroup>? = null
    private var hasVisibleOutput = false
    private var selectedText = emptyList<Pair<androidx.media3.common.TrackGroup, Int>>()
    private var closed = false
    private val tick = Runnable { refresh() }

    val historyLimited: Boolean get() = history.limited
    var lastRawCueLagMs: Long? = null
        private set

    fun wrap(output: TextOutput, looper: Looper): TextOutput {
        check(looper == handler.looper) { "Subtitle output must use the main player looper" }
        downstream = output
        return object : TextOutput {
            override fun onCues(cueGroup: CueGroup) {
                receive(cueGroup)
            }
        }
    }

    fun attach(p: Player) {
        check(player == null && p.applicationLooper == handler.looper)
        player = p
        p.addListener(this)
    }

    fun setTiming(value: SubtitleTiming) {
        if (closed || timing == value) return
        timing = value
        shown = null
        if (!timing.active) {
            handler.removeCallbacks(tick)
            history.last?.let { emit(it.value); shown = it } ?: clearVisible()
        } else refresh()
    }

    private fun receive(group: CueGroup) {
        if (closed) return
        val p = player ?: return
        val position = p.currentPosition.coerceAtLeast(0L)
        val timeline = p.currentTimeline
        val index = p.currentPeriodIndex
        val time = if (group.presentationTimeUs != C.TIME_UNSET && index in 0 until timeline.periodCount) {
            val origin = timeline.getPeriod(index, period).positionInWindowMs
            (origin + group.presentationTimeUs / 1_000L).coerceAtLeast(0L)
        } else position
        if (group.cues.isNotEmpty()) lastRawCueLagMs = position - time
        // Bitmap subtitles can be much larger than text. Keep memory bounded even for dense tracks.
        val bytes = group.cues.sumOf { it.bitmap?.allocationByteCount?.toLong() ?: 256L + (it.text?.length ?: 0) * 2L }
        history.append(time, group, bytes)
        // Keep enough history to adjust live; the normal path retains only the last 30 seconds.
        val lag = timing.dueAt(position) - position
        history.prune((position - maxOf(30_000L, lag + 5_000L)).coerceAtLeast(0L))
        if (!timing.active) {
            emit(group)
            shown = history.last
        } else refresh()
    }

    private fun refresh() {
        handler.removeCallbacks(tick)
        val p = player ?: return
        if (closed || !timing.active) return
        val position = p.currentPosition.coerceAtLeast(0L)
        val event = history.current(position, timing)
        if (event !== shown) {
            shown = event
            if (event == null) clearVisible()
            else {
                val original = event.value
                val lag = timing.dueAt(event.sourceMs) - event.sourceMs
                val presentation = if (original.presentationTimeUs == C.TIME_UNSET) C.TIME_UNSET
                    else original.presentationTimeUs + lag * 1_000L
                emit(CueGroup(original.cues, presentation))
            }
        } else if (event == null) clearVisible()
        // Follow the media clock: no queue advances during a pause or buffer stall.
        if (p.isPlaying) history.next(position, timing)?.let { due ->
            val speed = p.playbackParameters.speed.coerceAtLeast(0.1f)
            handler.postDelayed(tick, ((due - position) / speed).toLong().coerceIn(10L, 250L))
        }
    }

    @Suppress("DEPRECATION")
    private fun emit(group: CueGroup) {
        if (closed) return
        hasVisibleOutput = group.cues.isNotEmpty()
        downstream?.onCues(group.cues)
        downstream?.onCues(group)
    }

    private fun clearVisible() {
        if (hasVisibleOutput) emit(CueGroup.EMPTY_TIME_ZERO)
    }

    private fun invalidate() {
        handler.removeCallbacks(tick)
        history.clear()
        lastRawCueLagMs = null
        shown = null
        clearVisible()
    }

    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        invalidate()
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        invalidate()
        timing = mediaItem?.mediaId?.let(timingFor) ?: SubtitleTiming()
    }

    override fun onTracksChanged(tracks: Tracks) {
        val selected = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }.flatMap { group ->
            (0 until group.length).filter(group::isTrackSelected).map { group.mediaTrackGroup to it }
        }
        if (selected != selectedText) {
            selectedText = selected
            invalidate()
        }
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) { refresh() }
    override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) { refresh() }
    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState == Player.STATE_ENDED || playbackState == Player.STATE_IDLE) invalidate()
        else refresh()
    }

    fun close() {
        closed = true
        handler.removeCallbacks(tick)
        player?.removeListener(this)
        player = null
        downstream = null
        history.clear()
        shown = null
    }
}
