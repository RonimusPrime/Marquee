@file:OptIn(UnstableApi::class)

package com.ronimus.marquee.smb

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import com.hierynomus.smbj.share.File
import java.io.IOException

/** smb://host/share/path/to/file.mkv — path segments are URI-encoded. */
object SmbUri {
    /** smb://host/share/path, or local://local/<sourceId>/path for device folders. */
    fun build(host: String, share: String, path: String): Uri = Uri.Builder()
        .scheme(if (host == LocalFs.HOST) "local" else "smb")
        .encodedAuthority(Uri.encode(host, ":[]"))
        .appendPath(share)
        .apply { path.trim('/').split('/').filter { it.isNotEmpty() }.forEach { appendPath(it) } }
        .build()

    data class Parts(val host: String, val share: String, val path: String)

    fun parse(uri: Uri): Parts {
        require(uri.scheme == "smb" || uri.scheme == "local") { "Not an smb:// or local:// URI: $uri" }
        val segs = uri.pathSegments
        require(uri.host != null && segs.isNotEmpty()) { "Malformed smb:// URI: $uri" }
        return Parts(uri.host!!, segs[0], segs.drop(1).joinToString("/"))
    }
}

/**
 * Media3 DataSource over smbj. Reads ahead in [BUFFER] chunks because each SMB READ is a
 * network round trip; ExoPlayer asks for small slices. Loops because smbj returns at most the
 * server's negotiated max READ size per call.
 */
@OptIn(UnstableApi::class)
class SmbDataSource(private val pool: SmbPool) : BaseDataSource(/* isNetwork = */ true) {

    private var file: File? = null
    private var uri: Uri? = null
    private var position = 0L
    private var bytesRemaining = 0L
    // Allocate only for an actual SMB read, not local/USB/content playback or an unused factory.
    private var buffer: ByteArray? = null
    private var bufferStart = 0L
    private var bufferLength = 0
    private var opened = false
    private var host: String? = null

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        val parts = SmbUri.parse(dataSpec.uri)
        host = parts.host
        val f = try {
            pool.openRead(parts.host, parts.share, parts.path)
        } catch (e: Exception) {
            throw DataSourceException(e, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)
        }
        file = f
        val size = try { pool.size(f) } catch (e: Exception) {
            close()
            throw DataSourceException(e, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)
        }
        if (dataSpec.position > size) {
            close()
            throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        }
        position = dataSpec.position
        // A bounded request must not read beyond the actual source.
        bytesRemaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) minOf(dataSpec.length, size - position) else size - position
        bufferLength = 0
        opened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(target: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        val f = file ?: throw IOException("read() before open()")
        val inBuffer = position - bufferStart
        if (bufferLength == 0 || inBuffer < 0 || inBuffer >= bufferLength) {
            bufferStart = position
            bufferLength = fill(f, position)
            if (bufferLength <= 0) return C.RESULT_END_OF_INPUT
        }
        val from = (position - bufferStart).toInt()
        val n = minOf(length.toLong(), (bufferLength - from).toLong(), bytesRemaining).toInt()
        System.arraycopy(checkNotNull(buffer), from, target, offset, n)
        position += n
        bytesRemaining -= n
        bytesTransferred(n)
        return n
    }

    private fun fill(f: File, at: Long): Int {
        val bytes = buffer ?: ByteArray(BUFFER).also { buffer = it }
        val want = minOf(bytes.size.toLong(), bytesRemaining).toInt()
        var got = 0
        try {
            while (got < want) {
                val n = f.read(bytes, at + got, got, want - got)
                if (n <= 0) throw java.io.EOFException("SMB source ended before the expected length")
                got += n
            }
        } catch (e: Exception) {
            // Drop the dead session so ExoPlayer's automatic retry reopens on a fresh one.
            host?.let { runCatching { pool.invalidate(it) } }
            throw DataSourceException(e, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)
        }
        return got
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        uri = null
        try {
            file?.close()
        } catch (_: Exception) {
            // Closing a handle on a dropped connection fails; nothing to recover.
        } finally {
            file = null
            buffer = null
            bufferLength = 0
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }

    /** Routes smb:// to SMB, local:// to device storage, anything else (e.g. content://) to Media3's default. */
    class Factory(private val context: android.content.Context, private val fs: MediaFs) : DataSource.Factory {
        override fun createDataSource(): DataSource = RoutingDataSource(context, fs)
    }

    companion object {
        const val BUFFER = 1 shl 20
    }
}

/** Retain the original (not resolved content-provider) URI when Media3 reports the failure. */
internal class MediaReadException(val sourceUri: Uri, cause: IOException) : DataSourceException(
    cause, (cause as? DataSourceException)?.reason ?: PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
)

@OptIn(UnstableApi::class)
private class RoutingDataSource(context: android.content.Context, private val fs: MediaFs) : DataSource {
    private val smb = SmbDataSource(fs.smb)
    private val other = androidx.media3.datasource.DefaultDataSource(context, false)
    private var active: DataSource? = null
    private var originalUri: Uri? = null

    override fun addTransferListener(transferListener: androidx.media3.datasource.TransferListener) {
        smb.addTransferListener(transferListener)
        other.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        originalUri = dataSpec.uri
        try {
            return when (dataSpec.uri.scheme) {
                "smb" -> smb.also { active = it }.open(dataSpec)
                "local" -> {
                    val p = SmbUri.parse(dataSpec.uri)
                    val content = try { fs.local.documentUri(p.share, p.path) } catch (e: Exception) {
                        throw DataSourceException(e, PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND)
                    }
                    other.also { active = it }.open(dataSpec.buildUpon().setUri(content).build())
                }
                else -> other.also { active = it }.open(dataSpec)
            }
        } catch (e: IOException) {
            throw MediaReadException(dataSpec.uri, e)
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        try {
            return checkNotNull(active).read(buffer, offset, length)
        } catch (e: IOException) {
            throw (originalUri?.let { MediaReadException(it, e) } ?: e)
        }
    }
    override fun getUri(): Uri? = originalUri
    override fun getResponseHeaders(): Map<String, List<String>> = active?.responseHeaders ?: emptyMap()
    override fun close() {
        try { active?.close() } finally {
            active = null
            originalUri = null
        }
    }
}
