package com.ronimus.marquee.player

import android.graphics.Bitmap
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.Log
import android.util.LruCache
import com.ronimus.marquee.model.VideoFile
import com.ronimus.marquee.smb.MediaFs
import com.ronimus.marquee.smb.RandomSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Preview frames for scrubbing, made on demand from the file itself (no pre-generated sprites). Frames
 * are taken at the nearest keyframe, which is fast, at 10-second steps, and kept in a small memory
 * cache. Only the latest request is worked on, so scrubbing quickly never builds a backlog, and nothing
 * is decoded while you aren't scrubbing (playback keeps the decoder to itself).
 */
class SeekThumbnails(
    private val fs: MediaFs,
    private val file: VideoFile,
    /** A loopback http:// URL for the file (Marquee's local stream server), the route that works on the Shield. */
    private val urlFor: (() -> String)? = null,
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cache = LruCache<Long, Bitmap>(80)
    private val requests = Channel<Long>(Channel.CONFLATED)
    private val _latest = MutableStateFlow<Pair<Long, Bitmap>?>(null)
    /** The most recent frame made: (bucket start ms, bitmap). */
    val latest: StateFlow<Pair<Long, Bitmap>?> = _latest.asStateFlow()

    @Volatile private var retriever: MediaMetadataRetriever? = null
    @Volatile private var source: RandomSource? = null
    @Volatile private var broken = false
    private var emptyFrames = 0
    private val _problem = MutableStateFlow<String?>(null)
    /** Why previews aren't showing, if they can't be made for this file. */
    val problem: StateFlow<String?> = _problem.asStateFlow()

    init {
        scope.launch {
            for (bucket in requests) {
                if (broken) continue
                val cached = cache.get(bucket)
                if (cached != null) { _latest.value = bucket to cached; continue }
                val bmp = try {
                    frameAt(bucket)
                } catch (e: Exception) {
                    Log.w(TAG, "thumbnail failed at $bucket for ${file.path}", e)
                    broken = true // an unreadable file won't get better: stop trying
                    _problem.value = "No preview: ${e.message ?: e.javaClass.simpleName}"
                    null
                }
                if (bmp == null) {
                    // Android's extractor returns nothing for formats it can't decode to a picture
                    // (often 10-bit 4K HDR on TV boxes). Give up after a few tries.
                    if (!broken && ++emptyFrames >= 3) { broken = true; _problem.value = "No preview for this video format (often 4K HDR)" }
                    continue
                }
                emptyFrames = 0
                cache.put(bucket, bmp)
                _latest.value = bucket to bmp
            }
        }
    }

    /** The frame for [positionMs] if it's ready; otherwise it's requested and arrives via [latest]. */
    fun frameFor(positionMs: Long): Bitmap? {
        val bucket = bucketOf(positionMs)
        cache.get(bucket)?.let { return it }
        requests.trySend(bucket)
        return null
    }

    fun bucketOf(positionMs: Long) = (positionMs.coerceAtLeast(0) / STEP_MS) * STEP_MS

    private fun frameAt(ms: Long): Bitmap? {
        val r = retriever ?: open().also { retriever = it }
        val us = ms * 1000
        val scaled = if (Build.VERSION.SDK_INT >= 27) {
            runCatching { r.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, WIDTH, WIDTH * 9 / 16) }.getOrNull()
        } else null
        if (scaled != null) return scaled
        // Second route: a full frame in RGB_565 (some decoders only manage that), scaled here.
        val full = if (Build.VERSION.SDK_INT >= 28) {
            val params = MediaMetadataRetriever.BitmapParams().apply { preferredConfig = Bitmap.Config.RGB_565 }
            runCatching { r.getFrameAtTime(us, MediaMetadataRetriever.OPTION_PREVIOUS_SYNC, params) }.getOrNull()
        } else {
            r.getFrameAtTime(us, MediaMetadataRetriever.OPTION_PREVIOUS_SYNC)
        } ?: return null
        val h = (WIDTH.toFloat() * full.height / full.width).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(full, WIDTH, h, true).also { if (it !== full) full.recycle() }
    }

    private fun open(): MediaMetadataRetriever {
        // Preferred: the loopback web server (range requests). Handing Android's retriever a
        // MediaDataSource callback fails on the Shield ("setDataSourceCallback failed: 0x80000000").
        urlFor?.let { url ->
            val r = MediaMetadataRetriever()
            val ok = runCatching { r.setDataSource(url(), emptyMap()) }
                .onFailure { Log.w(TAG, "url source failed for ${file.path}", it) }.isSuccess
            if (ok) return r
            runCatching { r.release() }
        }
        // Fallback: read the file directly through Marquee's own file access.
        val src = fs.open(file.host, file.share, file.path).also { source = it }
        return MediaMetadataRetriever().apply { setDataSource(dataSourceOf(src)) }
    }

    override fun close() {
        scope.cancel()
        requests.close()
        runCatching { retriever?.release() }
        runCatching { source?.close() }
        retriever = null; source = null
    }

    companion object {
        private const val TAG = "SeekThumbnails"
        const val STEP_MS = 10_000L
        private const val WIDTH = 320
    }
}

/** Lets Android's MediaMetadataRetriever read a NAS/local file through Marquee's own file access. */
fun dataSourceOf(src: RandomSource): MediaDataSource = object : MediaDataSource() {
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position >= src.size) return -1
        val n = src.read(buffer, position, offset, size)
        return if (n <= 0) -1 else n
    }
    override fun getSize(): Long = src.size
    override fun close() {}
}

/** The video's height in pixels, read from the file's header only (no decoding). */
fun probeVideoHeight(fs: MediaFs, file: VideoFile): Int? {
    val src = fs.open(file.host, file.share, file.path)
    val r = MediaMetadataRetriever()
    return try {
        r.setDataSource(dataSourceOf(src))
        val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
        val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
        val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        // Scope/cropped films are wider than 16:9: judge 4K by width as well as height.
        if (h == null || w == null) h else if (rot == 90 || rot == 270) minOf(w, h).coerceAtLeast(w * 9 / 16) else maxOf(h, w * 9 / 16)
    } finally {
        runCatching { r.release() }
        runCatching { src.close() }
    }
}
