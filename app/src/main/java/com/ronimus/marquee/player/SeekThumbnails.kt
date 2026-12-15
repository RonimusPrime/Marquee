package com.ronimus.marquee.player

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.LruCache
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.transformer.ExperimentalFrameExtractor
import com.google.common.util.concurrent.ListenableFuture
import com.ronimus.marquee.model.VideoFile
import com.ronimus.marquee.smb.MediaFs
import com.ronimus.marquee.smb.RandomSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ExecutionException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Preview frames for scrubbing, decoded on demand with Media3's frame extractor — the same engine
 * that plays the file, reading it through Marquee's loopback stream server. Android's own
 * MediaMetadataRetriever can't read NAS files on the Shield (both its callback and URL routes fail),
 * so it isn't used here. HDR is tone-mapped to SDR and frames are scaled down on the GPU, so a 4K
 * frame never lands in memory at full size.
 *
 * Frames come from the nearest keyframe at 10-second steps and are kept in a small cache. Only the
 * latest request is worked on, so fast scrubbing never builds a backlog.
 */
@OptIn(UnstableApi::class)
class SeekThumbnails(
    context: Context,
    private val file: VideoFile,
    /** A loopback http:// URL for the file (Marquee's local stream server). */
    private val urlFor: () -> String,
) : AutoCloseable {
    private val appContext = context.applicationContext
    // The extractor must be used from one thread that has a Looper; this one is ours alone.
    private val thread = HandlerThread("SeekThumbnails").apply { start() }
    private val scope = CoroutineScope(SupervisorJob() + Handler(thread.looper).asCoroutineDispatcher())
    private val closed = java.util.concurrent.atomic.AtomicBoolean(false)
    private val mediaUrl by lazy { urlFor() }
    private val cache = LruCache<Long, Bitmap>(80)
    private val requests = Channel<Long>(Channel.CONFLATED)
    private val _latest = MutableStateFlow<Pair<Long, Bitmap>?>(null)
    /** The most recent frame made: (bucket start ms, bitmap). */
    val latest: StateFlow<Pair<Long, Bitmap>?> = _latest.asStateFlow()

    private var extractor: ExperimentalFrameExtractor? = null
    private var broken = false
    private var failures = 0
    private val _problem = MutableStateFlow<String?>(null)
    /** Why previews aren't showing, if they can't be made for this file. */
    val problem: StateFlow<String?> = _problem.asStateFlow()

    private var useHardware = true
    private var lastUserBucket: Long? = null
    private var step = 0L

    init {
        val worker = scope.launch {
            try {
            var prefetch: Long? = null
            var prefetched = 0
            while (true) {
                // A new user request always wins over a look-ahead frame.
                val asked = requests.tryReceive().getOrNull()
                    ?: if (prefetch == null) {
                        // Release decoder resources after an idle period; keep cached preview frames.
                        val next = withTimeoutOrNull(IDLE_RELEASE_MS) { requests.receiveCatching() }
                        if (next == null) {
                            resetExtractor()
                            lastUserBucket = null
                            step = 0L
                            requests.receiveCatching().getOrNull() ?: break
                        } else next.getOrNull() ?: break
                    } else null
                val bucket = asked ?: prefetch!!
                val isPrefetch = asked == null
                prefetch = null
                if (broken) continue
                if (!isPrefetch) {
                    lastUserBucket?.let { prev -> if (bucket != prev) step = bucket - prev }
                    lastUserBucket = bucket
                    prefetched = 0
                }
                val cached = cache.get(bucket)
                if (cached != null) {
                    if (!isPrefetch) _latest.value = bucket to cached
                } else {
                    val bmp = decode(bucket, isPrefetch) ?: continue
                    cache.put(bucket, bmp)
                    if (!isPrefetch) _latest.value = bucket to bmp
                }
                // Look ahead in the direction of scrubbing, a few frames at most.
                if (step != 0L && prefetched < PREFETCH) {
                    val ahead = bucket + step
                    if (ahead >= 0) { prefetch = ahead; prefetched++ }
                }
            }
            } finally {
                resetExtractor()
            }
        }
        // Completion runs after the coroutine has stopped using its decoder.
        worker.invokeOnCompletion {
            cache.evictAll()
            _latest.value = null
            thread.quitSafely()
        }
    }

    private suspend fun decode(bucket: Long, isPrefetch: Boolean): Bitmap? = try {
        withTimeoutOrNull(FRAME_TIMEOUT_MS) { frameAt(bucket) }
            ?: throw IllegalStateException("timed out decoding a preview frame")
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        val cause = (e as? ExecutionException)?.cause ?: e
        Log.w(TAG, "thumbnail failed at $bucket (hw=$useHardware, prefetch=$isPrefetch) for ${file.path}", cause)
        if (useHardware) {
            // Some hardware decoders refuse a second session or a flush; software always works, just slower.
            useHardware = false
            resetExtractor()
        } else if (!isPrefetch && ++failures >= 3) {
            broken = true
            _problem.value = "No preview: ${cause.message ?: cause.javaClass.simpleName}"
            resetExtractor()
        }
        null
    }.also { if (it != null && !isPrefetch) failures = 0 }

    /** The frame for [positionMs] if it's ready; otherwise it's requested and arrives via [latest]. */
    fun frameFor(positionMs: Long): Bitmap? {
        if (closed.get()) return null
        val bucket = bucketOf(positionMs)
        cache.get(bucket)?.let { return it }
        requests.trySend(bucket)
        return null
    }

    fun bucketOf(positionMs: Long) = (positionMs.coerceAtLeast(0) / STEP_MS) * STEP_MS

    private suspend fun frameAt(ms: Long): Bitmap {
        val ex = extractor ?: ExperimentalFrameExtractor(
            appContext,
            ExperimentalFrameExtractor.Configuration.Builder()
                .setSeekParameters(SeekParameters.CLOSEST_SYNC) // keyframes only: fast
                .setMediaCodecSelector(if (useHardware) MediaCodecSelector.DEFAULT else MediaCodecSelector.PREFER_SOFTWARE)
                .build(),
        ).also {
            extractor = it
            it.setMediaItem(MediaItem.fromUri(mediaUrl), listOf(Presentation.createForHeight(HEIGHT)))
        }
        return ex.getFrame(ms).await().bitmap
    }

    private fun resetExtractor() {
        runCatching { extractor?.release() }
        extractor = null
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        requests.close()
        scope.cancel()
    }

    companion object {
        private const val TAG = "SeekThumbnails"
        const val STEP_MS = 10_000L
        private const val HEIGHT = 180
        private const val FRAME_TIMEOUT_MS = 8_000L
        private const val PREFETCH = 1
        private const val IDLE_RELEASE_MS = 1500L
    }
}

private suspend fun <T> ListenableFuture<T>.await(): T = suspendCancellableCoroutine { cont ->
    addListener({
        try {
            cont.resume(get())
        } catch (e: ExecutionException) {
            cont.resumeWithException(e.cause ?: e)
        } catch (e: Throwable) {
            cont.resumeWithException(e)
        }
    }, Runnable::run)
    cont.invokeOnCancellation { cancel(false) }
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

/**
 * One-off full-size frames (for choosing a backdrop): decodes each of [positionsMs] at [height] px from
 * the nearest keyframe, on a private Looper thread as the extractor requires. Hardware first, then
 * software if the hardware decoder refuses. Positions that fail are skipped; never throws.
 */
@OptIn(UnstableApi::class)
suspend fun grabFrames(context: Context, url: String, positionsMs: List<Long>, height: Int = 720, onFrame: (Int) -> Unit = {}): List<Pair<Long, Bitmap>> {
    val thread = HandlerThread("GrabFrames").apply { start() }
    try {
        return kotlinx.coroutines.withContext(Handler(thread.looper).asCoroutineDispatcher()) {
            val out = mutableListOf<Pair<Long, Bitmap>>()
            for (software in listOf(false, true)) {
                val ex = ExperimentalFrameExtractor(
                    context.applicationContext,
                    ExperimentalFrameExtractor.Configuration.Builder()
                        .setSeekParameters(SeekParameters.CLOSEST_SYNC)
                        .setMediaCodecSelector(if (software) MediaCodecSelector.PREFER_SOFTWARE else MediaCodecSelector.DEFAULT)
                        .build(),
                )
                try {
                    ex.setMediaItem(MediaItem.fromUri(url), listOf(Presentation.createForHeight(height)))
                    for (ms in positionsMs) {
                        val bmp = try {
                            withTimeoutOrNull(15_000L) { ex.getFrame(ms).await().bitmap }
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.w("GrabFrames", "frame at $ms failed (software=$software)", e); null
                        } ?: continue
                        out += ms to bmp
                        onFrame(out.size)
                    }
                } finally {
                    runCatching { ex.release() }
                }
                if (out.isNotEmpty()) break
            }
            out
        }
    } finally {
        thread.quitSafely()
    }
}
