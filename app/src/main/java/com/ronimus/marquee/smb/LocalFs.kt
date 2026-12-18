package com.ronimus.marquee.smb

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.util.concurrent.ConcurrentHashMap

/**
 * Folders on this device or a USB drive, reached through the Storage Access Framework (the user
 * picks a folder once; Marquee keeps a persistent read grant). Paths are relative to the picked
 * folder, so the rest of the app can treat them like SMB paths.
 */
class LocalFs(private val context: Context, private val treeUriFor: (sourceId: String) -> Uri?) {
    private val resolver get() = context.contentResolver
    /** "sourceId/relative/path" → document id; filled while listing so lookups rarely query. */
    private val docIds = ConcurrentHashMap<String, String>()

    private fun tree(sourceId: String): Uri = treeUriFor(sourceId) ?: throw FileNotFoundException("Device folder was removed from Settings")

    private fun docIdFor(sourceId: String, path: String): String {
        val clean = path.trim('/')
        val key = "$sourceId/$clean"
        docIds[key]?.let { return it }
        val tree = tree(sourceId)
        var id = DocumentsContract.getTreeDocumentId(tree)
        var walked = ""
        for (segment in clean.split('/').filter { it.isNotEmpty() }) {
            walked = if (walked.isEmpty()) segment else "$walked/$segment"
            id = docIds["$sourceId/$walked"] ?: run {
                children(tree, id).firstOrNull { it.name == segment }?.id
                    ?: throw FileNotFoundException("Not found: $walked")
            }.also { docIds["$sourceId/$walked"] = it }
        }
        docIds[key] = id
        return id
    }

    private data class Child(val id: String, val name: String, val isDir: Boolean, val size: Long, val modified: Long)

    private fun children(tree: Uri, parentId: String): List<Child> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        val out = mutableListOf<Child>()
        val cursor = resolver.query(uri, cols, null, null, null)
            ?: throw FileNotFoundException("Device folder could not be listed")
        cursor.use { c ->
            while (c.moveToNext()) {
                out += Child(
                    id = c.getString(0), name = c.getString(1) ?: continue,
                    isDir = c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR,
                    size = if (c.isNull(3)) 0 else c.getLong(3),
                    modified = if (c.isNull(4)) 0 else c.getLong(4),
                )
            }
        }
        return out
    }

    fun list(sourceId: String, path: String): List<SmbEntry> {
        val tree = tree(sourceId)
        val parent = docIdFor(sourceId, path)
        val base = path.trim('/')
        return children(tree, parent).map { ch ->
            docIds["$sourceId/" + (if (base.isEmpty()) ch.name else "$base/${ch.name}")] = ch.id
            SmbEntry(ch.name, ch.isDir, ch.size, ch.modified)
        }
    }

    fun documentUri(sourceId: String, path: String): Uri =
        DocumentsContract.buildDocumentUriUsingTree(tree(sourceId), docIdFor(sourceId, path))

    fun exists(sourceId: String, path: String): Boolean = runCatching { docIdFor(sourceId, path) }.isSuccess

    fun openFd(sourceId: String, path: String): ParcelFileDescriptor =
        resolver.openFileDescriptor(documentUri(sourceId, path), "r") ?: throw FileNotFoundException(path)

    fun readAll(sourceId: String, path: String): ByteArray =
        openFd(sourceId, path).use { pfd -> FileInputStream(pfd.fileDescriptor).use { it.readBytes() } }

    internal fun readArtwork(sourceId: String, path: String): ByteArray =
        openFd(sourceId, path).use { pfd ->
            if (pfd.statSize > ArtworkLimits.MAX_BYTES) throw ArtworkTooLargeException(ArtworkLimits.MAX_BYTES)
            FileInputStream(pfd.fileDescriptor).use { ArtworkLimits.read(it) }
        }

    companion object {
        const val HOST = "local"
    }
}

/** Random-access reads over either storage, for the loopback stream server. */
interface RandomSource : AutoCloseable {
    val size: Long
    fun read(buf: ByteArray, position: Long, offset: Int, length: Int): Int
}

/**
 * One entry point for "a file at host/share/path": SMB normally, the device's own storage when
 * host is [LocalFs.HOST] (share = source id).
 */
class MediaFs(val smb: SmbPool, val local: LocalFs) {
    private fun isLocal(host: String) = host == LocalFs.HOST

    fun list(host: String, share: String, path: String): List<SmbEntry> =
        if (isLocal(host)) local.list(share, path) else smb.list(host, share, path)

    fun readAll(host: String, share: String, path: String): ByteArray =
        if (isLocal(host)) local.readAll(share, path) else smb.readAll(host, share, path)

    internal fun readArtwork(host: String, share: String, path: String): ByteArray =
        if (isLocal(host)) local.readArtwork(share, path) else smb.readArtwork(host, share, path)

    fun exists(host: String, share: String, path: String): Boolean =
        if (isLocal(host)) local.exists(share, path) else smb.exists(host, share, path)

    fun open(host: String, share: String, path: String): RandomSource = if (isLocal(host)) {
        val pfd = local.openFd(share, path)
        val channel = FileInputStream(pfd.fileDescriptor).channel
        object : RandomSource {
            override val size = pfd.statSize
            override fun read(buf: ByteArray, position: Long, offset: Int, length: Int): Int =
                channel.read(java.nio.ByteBuffer.wrap(buf, offset, length), position)
            override fun close() { runCatching { channel.close() }; runCatching { pfd.close() } }
        }
    } else {
        val lease = smb.openReadTracked(host, share, path)
        val length = try { smb.useRead(lease, smb::size) } catch (e: Exception) {
            runCatching { lease.file.close() }
            throw e
        }
        object : RandomSource {
            override val size = length
            override fun read(buf: ByteArray, position: Long, offset: Int, length: Int): Int =
                smb.useRead(lease) { it.read(buf, position, offset, length) }
            override fun close() { runCatching { lease.file.close() } }
        }
    }

    /** Write operations (rename, delete, saving subtitles) are NAS-only for now. */
    fun requireNas(host: String, what: String) {
        if (isLocal(host)) throw IllegalStateException("$what isn't available for device folders yet")
    }
}
