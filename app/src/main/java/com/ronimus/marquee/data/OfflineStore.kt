package com.ronimus.marquee.data

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import android.provider.DocumentsContract
import android.util.Log
import com.ronimus.marquee.model.VideoFile
import com.ronimus.marquee.smb.MediaFs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/**
 * Copies of NAS videos kept on this device for watching away from home (meant for the tablet).
 *
 * Where they go is the user's choice ([folderFor]): Marquee's private storage (no permission, removed
 * with the app), or a folder they picked (a document tree, e.g. Movies or an SD card), where the
 * copies are ordinary files other apps can see and that survive uninstalling Marquee.
 *
 * Locations are kept as "refs": an absolute path for private storage, a content:// URI for a chosen
 * folder. Downloads run one at a time, resume where they stopped (also after the app is closed), and
 * the player uses the local copy whenever it's complete.
 */
class OfflineStore(
    private val context: Context,
    private val fs: MediaFs,
    private val scope: CoroutineScope,
    private val playbackActive: () -> Boolean = { false },
    /** The chosen folder (tree URI) for new downloads, or null for private storage. Read per download. */
    private val folderFor: () -> String?,
) {
    @Serializable
    data class Item(
        val key: String,
        val titleId: String,
        val label: String,
        val size: Long,
        /** Ref of the finished video (empty until a chosen-folder download completes). */
        val video: String,
        /** Subtitle path within the share → ref of the local copy. */
        val subs: Map<String, String> = emptyMap(),
        val done: Boolean = false,
        val addedMs: Long = 0,
        /** Where it came from, so it can be re-queued after a restart. */
        val host: String = "",
        val share: String = "",
        val path: String = "",
        val subtitlePaths: List<String> = emptyList(),
        /** Chosen folder (tree URI) this goes to; empty = private storage. */
        val tree: String = "",
        /** Ref of this item's own folder, and of the file being written (chosen-folder downloads). */
        val dir: String = "",
        val part: String = "",
        /** File name the finished video gets. */
        val fileName: String = "",
        val sourceModifiedMs: Long = 0,
    )

    /** A running or failed download: how far it got, and why it stopped if it did. */
    data class Status(val fraction: Float, val error: String? = null)

    private val resolver: ContentResolver = context.contentResolver
    private val root: File = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: File(context.filesDir, "offline")
    private val store = JsonFile(File(context.filesDir, "offline.json"), ListSerializer(Item.serializer()))
    private val persistLock = Mutex()
    private val _items = MutableStateFlow(store.read().orEmpty().associateBy { it.key })
    val items: StateFlow<Map<String, Item>> = _items.asStateFlow()
    private val _status = MutableStateFlow<Map<String, Status>>(emptyMap())
    val status: StateFlow<Map<String, Status>> = _status.asStateFlow()

    private val queue = Channel<String>(Channel.UNLIMITED)
    @Volatile private var current: String? = null

    init {
        root.mkdirs()
        scope.launch(Dispatchers.IO) {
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
                    _status.update { it + (key to Status(progressOf(_items.value[key] ?: item), e.message ?: e.javaClass.simpleName)) }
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

    // --- what the player uses

    /** The finished local copy of [key] as a URI the player can open, or null. */
    fun localVideoUri(key: String): Uri? = _items.value[key]?.takeIf { it.done && exists(it.video) }?.let { uriOf(it.video) }

    fun localSubtitleUri(key: String, sharePath: String): Uri? =
        _items.value[key]?.takeIf { it.done }?.subs?.get(sharePath)?.takeIf(::exists)?.let(::uriOf)

    fun readLocalSubtitle(key: String, sharePath: String): ByteArray? =
        localSubtitleUri(key, sharePath)?.let { u -> runCatching { resolver.openInputStream(u)?.use { it.readBytes() } }.getOrNull() }

    // --- space

    val usedBytes: Long get() = _items.value.values.sumOf { i -> if (i.done) lengthOf(i.video) else lengthOf(partOf(i)) }

    /** Free space where new downloads go. */
    val freeBytes: Long get() = freeAt(folderFor().orEmpty()) ?: 0L

    /** Free space at private storage ("") or a chosen folder; null when it can't be told (e.g. a cloud folder). */
    private fun freeAt(tree: String): Long? = runCatching {
        if (tree.isEmpty()) return@runCatching StatFs(root.path).availableBytes
        val docId = DocumentsContract.getTreeDocumentId(Uri.parse(tree))
        val volume = docId.substringBefore(':')
        val path = if (volume == "primary") Environment.getExternalStorageDirectory().path else "/storage/$volume"
        StatFs(path).availableBytes
    }.getOrNull()

    /** Why [f] can't be downloaded right now (not enough space), or null if it can. */
    fun spaceProblem(f: VideoFile): String? {
        val existing = _items.value[f.key]
        val free = freeAt(existing?.tree ?: folderFor().orEmpty()) ?: return null
        val have = existing?.let { lengthOf(partOf(it)) } ?: 0L
        val needed = f.size - have + RESERVE
        return if (free >= needed) null else
            "Not enough space: needs %.1f GB free, the download folder has %.1f GB".format(needed / 1e9, free / 1e9)
    }

    // --- queueing

    /** Queues [f]; returns why it couldn't be queued (space), or null when it was. */
    fun enqueue(f: VideoFile, titleId: String, label: String): String? {
        spaceProblem(f)?.let { return it }
        // Already here, or already queued: nothing to do. A failed one is queued again (it resumes).
        val existing = _items.value[f.key]
        val queued = _status.value[f.key]?.let { it.error == null } == true
        if (existing != null && (existing.done || queued)) return null
        val item = existing ?: run {
            val tree = folderFor().orEmpty()
            val name = safeName(f.fileName)
            if (tree.isEmpty()) {
                val dir = File(root, hash(f.key)).apply { mkdirs() }
                Item(
                    key = f.key, titleId = titleId, label = label, size = f.size, video = File(dir, name).path,
                    addedMs = System.currentTimeMillis(), host = f.host, share = f.share, path = f.path, sourceModifiedMs = f.modifiedMs,
                    subtitlePaths = f.subtitles, fileName = name, dir = dir.path,
                )
            } else Item(
                // The folder and file are made by the worker (it does the I/O), named after the title.
                key = f.key, titleId = titleId, label = label, size = f.size, video = "",
                addedMs = System.currentTimeMillis(), host = f.host, share = f.share, path = f.path, sourceModifiedMs = f.modifiedMs,
                subtitlePaths = f.subtitles, tree = tree, fileName = name,
            )
        }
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
            runCatching {
                when {
                    item.dir.startsWith("content://") -> DocumentsContract.deleteDocument(resolver, Uri.parse(item.dir))
                    item.dir.isNotEmpty() -> File(item.dir).deleteRecursively()
                    else -> File(item.video).parentFile?.deleteRecursively() // items from before build 79
                }
            }.onFailure { Log.w(TAG, "couldn't delete ${item.label}", it) }
        }
    }

    fun removeAll() = _items.value.keys.toList().forEach(::remove)

    /**
     * The NAS share was renamed: file keys ("share/path") and the source of each download follow,
     * so finished copies keep playing and unfinished ones resume from the new share.
     */
    fun migrateShare(oldShare: String, newShare: String) {
        val from = oldShare.lowercase() + "/"
        val to = newShare.lowercase() + "/"
        if (from == to) return
        _items.update { m ->
            m.values.associate { i ->
                if (i.key.startsWith(from) && i.share.equals(oldShare, true)) {
                    val moved = i.copy(key = to + i.key.removePrefix(from), share = newShare)
                    moved.key to moved
                } else i.key to i
            }
        }
        _status.update { st -> st.mapKeys { (k, _) -> if (k.startsWith(from)) to + k.removePrefix(from) else k } }
        persist()
        // A download under way stops when its old key disappears; queue the unfinished ones again (they resume).
        _items.value.values.filter { !it.done && it.key.startsWith(to) }.forEach { queue.trySend(it.key) }
    }

    // --- the work

    private suspend fun download(start: Item) {
        var item = prepare(start)
        var attempt = 0
        while (true) {
            try {
                val have = lengthOf(partOf(item))
                verifySource(item, have)
                val free = freeAt(item.tree)
                val needed = item.size - have + RESERVE
                if (free != null && free < needed) {
                    throw IllegalStateException("Not enough space: needs %.1f GB free, the download folder has %.1f GB".format(needed / 1e9, free / 1e9))
                }
                copyVideo(item, have)
                if (_items.value[item.key] == null) return
                verifySource(item, lengthOf(partOf(item)))
                check(lengthOf(partOf(item)) == item.size) { "Incomplete download; retry before playing" }
                break
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (_items.value[item.key] == null) return // removed while downloading
                Log.w(TAG, "download failed for ${item.path} (attempt ${attempt + 1})", e)
                if (e is IllegalStateException || e is com.ronimus.marquee.smb.ShareMissingException || ++attempt >= 3) {
                    _status.update { it + (item.key to Status(progressOf(item), e.message ?: e.javaClass.simpleName)) }
                    return
                }
                delay(5_000L * attempt)
            }
        }
        if (_items.value[item.key] == null) return
        val video = finish(item)
        item = item.copy(video = video)
        // Subtitles are small: copy each beside the video, keeping only the file name.
        val subs = item.subtitlePaths.mapNotNull { p ->
            runCatching {
                val bytes = fs.readAll(item.host, item.share, p)
                p to writeSmall(item, safeName(p.substringAfterLast('/')), bytes)
            }.onFailure { Log.w(TAG, "subtitle copy failed: $p", it) }.getOrNull()
        }.toMap()
        _items.update { m -> m[item.key]?.let { m + (item.key to it.copy(done = true, video = video, subs = subs)) } ?: m }
        _status.update { it - item.key }
        persist()
    }

    /** Makes a chosen-folder download's own folder ("Title · …") and its .part file, once. */
    private fun prepare(item: Item): Item {
        if (item.tree.isEmpty() || item.part.isNotEmpty()) return item
        val tree = Uri.parse(item.tree)
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val dir = DocumentsContract.createDocument(resolver, parent, DocumentsContract.Document.MIME_TYPE_DIR, safeName(item.label))
            ?: throw IllegalStateException("Couldn't make a folder in the download location. Is it still there? (Settings → Downloads)")
        val part = DocumentsContract.createDocument(resolver, dir, "application/octet-stream", item.fileName + ".part")
            ?: throw IllegalStateException("Couldn't create the file in the download location")
        val ready = item.copy(dir = dir.toString(), part = part.toString())
        _items.update { m -> if (m.containsKey(item.key)) m + (item.key to ready) else m }
        persist()
        return ready
    }

    private fun verifySource(item: Item, partialBytes: Long) {
        val entry = fs.list(item.host, item.share, item.path.substringBeforeLast('/', ""))
            .firstOrNull { !it.isDirectory && it.name == item.path.substringAfterLast('/') }
            ?: throw java.io.IOException("Download source no longer exists")
        DownloadIntegrity.validate(item.size, item.sourceModifiedMs, entry.size, entry.modifiedMs, partialBytes)
    }

    private suspend fun copyVideo(item: Item, from: Long) {
        fs.open(item.host, item.share, item.path).use { src ->
            check(src.size == item.size) { "Source size changed; remove this download and queue it again" }
            openForWrite(partOf(item)).use { out ->
                out.channel.position(from)
                val buf = ByteArray(CHUNK)
                var pos = from
                var lastReport = 0f
                while (pos < src.size) {
                    coroutineContext.ensureActive()
                    while (playbackActive()) {
                        if (_items.value[item.key] == null) return
                        delay(1_000)
                    }
                    if (_items.value[item.key] == null) return // removed
                    val n = src.read(buf, pos, 0, minOf(CHUNK.toLong(), src.size - pos).toInt())
                    if (n <= 0) throw java.io.IOException("NAS stopped sending data at $pos of ${src.size}")
                    val bb = ByteBuffer.wrap(buf, 0, n)
                    while (bb.hasRemaining()) out.channel.write(bb)
                    pos += n
                    val f = pos.toFloat() / src.size
                    if (f - lastReport >= 0.005f) {
                        lastReport = f
                        _status.update { it + (item.key to Status(f)) }
                    }
                }
                out.channel.force(true)
            }
        }
    }

    /** Renames the .part file to the final name; returns the finished video's ref. */
    private fun finish(item: Item): String {
        val part = partOf(item)
        if (part.startsWith("content://")) {
            // The provider may give the renamed document a new URI.
            val renamed = DocumentsContract.renameDocument(resolver, Uri.parse(part), item.fileName)
            return (renamed ?: throw IllegalStateException("Could not finalize the downloaded file")).toString()
        }
        val target = File(item.video)
        if (!File(part).renameTo(target)) throw IllegalStateException("Couldn't finish ${target.name}")
        return target.path
    }

    private fun writeSmall(item: Item, name: String, bytes: ByteArray): String {
        if (item.dir.startsWith("content://")) {
            val doc = DocumentsContract.createDocument(resolver, Uri.parse(item.dir), "application/octet-stream", name)
                ?: throw IllegalStateException("Couldn't create $name")
            resolver.openOutputStream(doc, "w")!!.use { it.write(bytes) }
            return doc.toString()
        }
        val dir = if (item.dir.isNotEmpty()) File(item.dir) else File(item.video).parentFile!!
        return File(dir, name).apply { writeBytes(bytes) }.path
    }

    // --- refs: an absolute path, or a content:// URI

    private fun partOf(item: Item): String = item.part.ifEmpty { item.video + ".part" }

    private fun uriOf(ref: String): Uri = if (ref.startsWith("content://")) Uri.parse(ref) else Uri.fromFile(File(ref))

    private fun exists(ref: String): Boolean = when {
        ref.isEmpty() -> false
        ref.startsWith("content://") -> runCatching {
            resolver.query(Uri.parse(ref), arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)?.use { it.moveToFirst() } == true
        }.getOrDefault(false)
        else -> File(ref).exists()
    }

    private fun lengthOf(ref: String): Long = when {
        ref.isEmpty() -> 0L
        ref.startsWith("content://") -> runCatching { resolver.openFileDescriptor(Uri.parse(ref), "r")?.use { it.statSize } ?: 0L }.getOrDefault(0L)
        else -> File(ref).length()
    }

    /** A FileChannel to write at any position: a private file, or a chosen-folder document. */
    private class Out(val channel: FileChannel, private val closer: () -> Unit) : AutoCloseable {
        override fun close() { runCatching { channel.close() }; runCatching { closer() } }
    }

    private fun openForWrite(ref: String): Out {
        if (ref.startsWith("content://")) {
            val pfd = resolver.openFileDescriptor(Uri.parse(ref), "rw")
                ?: throw IllegalStateException("Couldn't open the file in the download location")
            return Out(FileOutputStream(pfd.fileDescriptor).channel) { pfd.close() }
        }
        val raf = RandomAccessFile(ref, "rw")
        return Out(raf.channel) { raf.close() }
    }

    private fun progressOf(item: Item): Float =
        if (item.size <= 0) 0f else (lengthOf(partOf(item)).toFloat() / item.size).coerceIn(0f, 1f)

    private fun persist() {
        scope.launch(Dispatchers.IO) {
            persistLock.withLock { store.write(_items.value.values.toList()) }
        }
    }

    companion object {
        private const val TAG = "OfflineStore"
        private const val CHUNK = 1 shl 20
        /** Space left free on the device after a download. */
        private const val RESERVE = 500L * 1024 * 1024

        private fun hash(key: String): String =
            MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).take(8).joinToString("") { "%02x".format(it) }

        /** File and folder names that every file system accepts ("Alien: Romulus" → "Alien - Romulus"). */
        private fun safeName(name: String): String =
            name.replace(": ", " - ").replace(" · ", " - ").replace(Regex("""[\\/:*?"<>|]"""), "_").trim().ifEmpty { "Marquee download" }
    }
}
