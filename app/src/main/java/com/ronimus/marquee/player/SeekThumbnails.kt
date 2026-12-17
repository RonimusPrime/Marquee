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

    private var broken = false
    private var failures = 0
    private val _problem = MutableStateFlow<String?>(null)
    /** Why previews aren't showing, if they can't be made for this file. */
    val problem: StateFlow<String?> = _problem.asStateFlow()

    private var useHardware = true
    private val decoder = FrameDecodeSession(
        create = {
            ExperimentalFrameExtractor(
                appContext,
                ExperimentalFrameExtractor.Configuration.Builder()
                    .setSeekParameters(SeekParameters.CLOSEST_SYNC)
                    .setMediaCodecSelector(if (useHardware) MediaCodecSelector.DEFAULT else MediaCodecSelector.PREFER_SOFTWARE)
                    .build(),
            )
        },
        prepare = { it.setMediaItem(MediaItem.fromUri(mediaUrl), listOf(Presentation.createForHeight(HEIGHT))) },
        release = { releaseExtractor(it) },
    )

    init {
        val worker = scope.launch {
            try {
                while (true) {
                    // Only user-demanded frames; release the secondary decoder once scrubbing stops.
                    val next = withTimeoutOrNull(IDLE_RELEASE_MS) { requests.receiveCatching() }
                    val bucket = if (next == null) {
                        decoder.close()
                        requests.receiveCatching().getOrNull() ?: break
                    } else next.getOrNull() ?: break
                    if (broken) continue
                    val bmp = cache.get(bucket) ?: decode(bucket)?.also { cache.put(bucket, it) } ?: continue
                    _latest.value = bucket to bmp
                }
            } finally {
                decoder.close()
            }
        }
        // Completion runs after the coroutine has stopped using its decoder.
        worker.invokeOnCompletion {
            cache.evictAll()
            _latest.value = null
            thread.quitSafely()
        }
    }

    private suspend fun decode(bucket: Long): Bitmap? = try {
        decoder.read(FRAME_TIMEOUT_MS) { it.getFrame(bucket).awaitFrame().bitmap }
            ?: throw IllegalStateException("timed out decoding a preview frame")
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        // The session has already retired the failed decoder, including on software retries.
        Log.w(TAG, "thumbnail failed at $bucket (hw=$useHardware) for ${file.path}", e)
        if (useHardware) {
            useHardware = false
        } else if (++failures >= 3) {
            broken = true
            _latest.value = null
            _problem.value = "No preview: ${e.message ?: e.javaClass.simpleName}"
        }
        null
    }.also { if (it != null) failures = 0 }

    /** The frame for [positionMs] if it's ready; otherwise it's requested and arrives via [latest]. */
    fun frameFor(positionMs: Long): Bitmap? {
        if (closed.get()) return null
        val bucket = bucketOf(positionMs)
        cache.get(bucket)?.let { return it }
        requests.trySend(bucket)
        return null
    }

    fun bucketOf(positionMs: Long) = (positionMs.coerceAtLeast(0) / STEP_MS) * STEP_MS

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
        private const val IDLE_RELEASE_MS = 1500L
    }
}

@OptIn(UnstableApi::class)
private fun releaseExtractor(extractor: ExperimentalFrameExtractor) {
    try {
        extractor.release()
    } catch (e: Exception) {
        Log.w("SeekThumbnails", "Frame extractor release failed", e)
    }
}

/**
 * Do not cancel Media3's future when a coroutine stops waiting. In 1.8.0 cancellation can
 * complete its request chain before the internal frame completer has been cleared. The
 * owning session releases the decoder instead and will never issue another request to it.
 */
private suspend fun <T> ListenableFuture<T>.awaitFrame(): T = suspendCancellableCoroutine { cont ->
    addListener({
        if (!cont.isActive) return@addListener
        try {
            cont.resume(get())
        } catch (e: ExecutionException) {
            cont.resumeWithException(e.cause ?: e)
        } catch (e: java.util.concurrent.CancellationException) {
            cont.resumeWithException(IllegalStateException("Frame extractor cancelled its request", e))
        } catch (e: Exception) {
            cont.resumeWithException(e)
        }
    }, Runnable::run)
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
                val session = FrameDecodeSession(
                    create = {
                        ExperimentalFrameExtractor(
                            context.applicationContext,
                            ExperimentalFrameExtractor.Configuration.Builder()
                                .setSeekParameters(SeekParameters.CLOSEST_SYNC)
                                .setMediaCodecSelector(if (software) MediaCodecSelector.PREFER_SOFTWARE else MediaCodecSelector.DEFAULT)
                                .build(),
                        )
                    },
                    prepare = { it.setMediaItem(MediaItem.fromUri(url), listOf(Presentation.createForHeight(height))) },
                    release = { releaseExtractor(it) },
                )
                try {
                    for (ms in positionsMs) {
                        val bmp = try {
                            session.read(15_000L) { it.getFrame(ms).awaitFrame().bitmap }
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.w("GrabFrames", "frame at $ms failed (software=$software)", e); null
                        } ?: continue
                        out += ms to bmp
                        onFrame(out.size)
                    }
                } finally {
                    session.close()
                }
                if (out.isNotEmpty()) break
            }
            out
        }
    } finally {
        thread.quitSafely()
    }
}
