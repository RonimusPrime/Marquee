package com.ronimus.marquee.data

import android.content.Context
import android.os.Environment
import android.os.StatFs
import android.util.Log
import com.ronimus.marquee.model.VideoFile
import com.ronimus.marquee.smb.MediaFs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/**
 * Copies of NAS videos kept on this device for watching away from home (meant for the tablet).
 * Files live in the app's own storage (removed with the app, no permission needed). Downloads run
 * one at a time, resume where they stopped (also after the app is closed), and the player uses the
 * local copy whenever it's complete.
 */
class OfflineStore(private val context: Context, private val fs: MediaFs, private val scope: CoroutineScope) {
    @Serializable
    data class Item(
        val key: String,
        val titleId: String,
        val label: String,
        val size: Long,
        /** Absolute path of the local video. */
        val video: String,
        /** Subtitle path within the share → absolute local path. */
        val subs: Map<String, String> = emptyMap(),
        val done: Boolean = false,
        val addedMs: Long = 0,
        /** Where it came from, so it can be re-queued after a restart. */
        val host: String = "",
        val share: String = "",
        val path: String = "",
        val subtitlePaths: List<String> = emptyList(),
    )

    /** A running or failed download: how far it got, and why it stopped if it did. */
    data class Status(val fraction: Float, val error: String? = null)

    private val root: File = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: File(context.filesDir, "offline")
    private val store = JsonFile(File(context.filesDir, "offline.json"), ListSerializer(Item.serializer()))
    private val _items = MutableStateFlow(store.read().orEmpty().associateBy { it.key })
    val items: StateFlow<Map<String, Item>> = _items.asStateFlow()
    private val _status = MutableStateFlow<Map<String, Status>>(emptyMap())
    val status: StateFlow<Map<String, Status>> = _status.asStateFlow()

    private val queue = Channel<String>(Channel.UNLIMITED)
    @Volatile private var current: String? = null
    private var worker: Job? = null

    init {
        root.mkdirs()
        worker = scope.launch(Dispatchers.IO) {
            for (key in queue) {
                val item = _items.value[key] ?: continue
                if (item.done) continue
                current = key
                try {
                    download(item)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "download stopped for ${item.path}", e)
                    _status.update { it + (key to Status(progressOf(item), e.message ?: e.javaClass.simpleName)) }
                } finally {
                    current = null
                }
            }
        }
        // Anything unfinished when the app last closed carries on.
        val unfinished = _items.value.values.filter { !it.done }
        unfinished.forEach { item ->
            _status.update { it + (item.key to Status(progressOf(item))) }
            queue.trySend(item.key)
        }
        if (unfinished.isNotEmpty()) DownloadService.start(context)
    }

    fun localVideo(key: String): File? = _items.value[key]?.takeIf { it.done }?.let { File(it.video) }?.takeIf { it.exists() }

    fun localSubtitle(key: String, sharePath: String): File? =
        _items.value[key]?.takeIf { it.done }?.subs?.get(sharePath)?.let(::File)?.takeIf { it.exists() }

    val usedBytes: Long get() = _items.value.values.sumOf { i -> File(i.video).let { if (it.exists()) it.length() else File(i.video + ".part").length() } }
    val freeBytes: Long get() = runCatching { StatFs(root.path).availableBytes }.getOrDefault(0L)

    /** Why [f] can't be downloaded right now (not enough space), or null if it can. */
    fun spaceProblem(f: VideoFile): String? {
        val have = _items.value[f.key]?.let { File(it.video + ".part").length() } ?: 0L
        val needed = f.size - have + RESERVE
        val free = freeBytes
        return if (free >= needed) null else
            "Not enough space: needs %.1f GB free, this device has %.1f GB".format(needed / 1e9, free / 1e9)
    }

    /** Queues [f]; returns why it couldn't be queued (space), or null when it was. */
    fun enqueue(f: VideoFile, titleId: String, label: String): String? {
        spaceProblem(f)?.let { return it }
        // Already here, or already queued: nothing to do. A failed one is queued again (it resumes).
        val existing = _items.value[f.key]
        val queued = _status.value[f.key]?.let { it.error == null } == true
        if (existing != null && (existing.done || queued)) return null
        val dir = File(root, hash(f.key)).apply { mkdirs() }
        val item = _items.value[f.key] ?: Item(
            key = f.key, titleId = titleId, label = label, size = f.size,
            video = File(dir, safeName(f.fileName)).path,
            addedMs = System.currentTimeMillis(),
            host = f.host, share = f.share, path = f.path, subtitlePaths = f.subtitles,
        )
        _items.update { it + (f.key to item) }
        _status.update { it + (f.key to Status(progressOf(item))) }
        persist()
        queue.trySend(f.key)
        DownloadService.start(context)
        return null
    }

    /** Deletes the local copy (and stops it if it's downloading). */
    fun remove(key: String) {
        val item = _items.value[key] ?: return
        _items.update { it - key }
        _status.update { it - key }
        persist()
        // The worker notices the item is gone at its next chunk and stops.
        scope.launch(Dispatchers.IO) {
            delay(if (current == key) 500 else 0)
            File(item.video).parentFile?.deleteRecursively()
        }
    }

    fun removeAll() = _items.value.keys.toList().forEach(::remove)

    private suspend fun download(item: Item) {
        val target = File(item.video)
        val part = File(item.video + ".part")
        target.parentFile?.mkdirs()
        var attempt = 0
        while (true) {
            try {
                val have = part.length()
                val needed = item.size - have + RESERVE
                if (freeBytes < needed) throw IllegalStateException("Not enough space: needs %.1f GB free, this device has %.1f GB".format(needed / 1e9, freeBytes / 1e9))
                copyVideo(item, part, have)
                break
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (_items.value[item.key] == null) return // removed while downloading
                Log.w(TAG, "download failed for ${item.path} (attempt ${attempt + 1})", e)
                if (e is IllegalStateException || ++attempt >= 3) {
                    _status.update { it + (item.key to Status(progressOf(item), e.message ?: e.javaClass.simpleName)) }
                    return
                }
                delay(5_000L * attempt)
            }
        }
        if (_items.value[item.key] == null) return
        if (!part.renameTo(target)) throw IllegalStateException("Couldn't finish ${target.name}")
        // Subtitles are small: copy each beside the video, keeping only the file name.
        val subs = item.subtitlePaths.mapNotNull { p ->
            runCatching {
                val out = File(target.parentFile, safeName(p.substringAfterLast('/')))
                out.writeBytes(fs.readAll(item.host, item.share, p))
                p to out.path
            }.onFailure { Log.w(TAG, "subtitle copy failed: $p", it) }.getOrNull()
        }.toMap()
        _items.update { m -> m[item.key]?.let { m + (item.key to it.copy(done = true, subs = subs)) } ?: m }
        _status.update { it - item.key }
        persist()
    }

    private suspend fun copyVideo(item: Item, part: File, from: Long) {
        fs.open(item.host, item.share, item.path).use { src ->
            RandomAccessFile(part, "rw").use { out ->
                out.seek(from)
                val buf = ByteArray(CHUNK)
                var pos = from
                var lastReport = 0f
                while (pos < src.size) {
                    coroutineContext.ensureActive()
                    if (_items.value[item.key] == null) return // removed
                    val n = src.read(buf, pos, 0, minOf(CHUNK.toLong(), src.size - pos).toInt())
                    if (n <= 0) throw java.io.IOException("NAS stopped sending data at $pos of ${src.size}")
                    out.write(buf, 0, n)
                    pos += n
                    val f = pos.toFloat() / src.size
                    if (f - lastReport >= 0.005f) {
                        lastReport = f
                        _status.update { it + (item.key to Status(f)) }
                    }
                }
            }
        }
    }

    private fun progressOf(item: Item): Float =
        if (item.size <= 0) 0f else (File(item.video + ".part").length().toFloat() / item.size).coerceIn(0f, 1f)

    private fun persist() {
        val snapshot = _items.value.values.toList()
        scope.launch(Dispatchers.IO) { store.write(snapshot) }
    }

    companion object {
        private const val TAG = "OfflineStore"
        private const val CHUNK = 1 shl 20
        /** Space left free on the device after a download. */
        private const val RESERVE = 500L * 1024 * 1024

        private fun hash(key: String): String =
            MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).take(8).joinToString("") { "%02x".format(it) }

        private fun safeName(name: String): String = name.replace(Regex("""[\\/:*?"<>|]"""), "_")
    }
}
