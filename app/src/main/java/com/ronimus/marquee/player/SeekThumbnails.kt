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
class SeekThumbnails(private val fs: MediaFs, private val file: VideoFile) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cache = LruCache<Long, Bitmap>(80)
    private val requests = Channel<Long>(Channel.CONFLATED)
    private val _latest = MutableStateFlow<Pair<Long, Bitmap>?>(null)
    /** The most recent frame made: (bucket start ms, bitmap). */
    val latest: StateFlow<Pair<Long, Bitmap>?> = _latest.asStateFlow()

    @Volatile private var retriever: MediaMetadataRetriever? = null
    @Volatile private var source: RandomSource? = null
    @Volatile private var broken = false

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
                    null
                } ?: continue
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
        return if (Build.VERSION.SDK_INT >= 27) {
            r.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, WIDTH, WIDTH * 9 / 16)
        } else {
            r.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { full ->
                val h = (WIDTH.toFloat() * full.height / full.width).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(full, WIDTH, h, true).also { if (it !== full) full.recycle() }
            }
        }
    }

    private fun open(): MediaMetadataRetriever {
        // Its own connection to the file, separate from playback's.
        val src = fs.open(file.host, file.share, file.path).also { source = it }
        return MediaMetadataRetriever().apply {
            setDataSource(object : MediaDataSource() {
                override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
                    if (position >= src.size) return -1
                    val n = src.read(buffer, position, offset, size)
                    return if (n <= 0) -1 else n
                }
                override fun getSize(): Long = src.size
                override fun close() {}
            })
        }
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
