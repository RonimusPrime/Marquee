package com.ronimus.marquee.smb

import android.net.Uri
import coil.ImageLoader
import coil.decode.DataSource
import coil.decode.ImageSource
import coil.disk.DiskCache
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.fetch.SourceResult
import coil.request.Options
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.Buffer

/**
 * Lets Coil load poster.jpg / fanart.jpg straight from the NAS via smb:// URIs, with Coil's disk
 * cache in front so scrolling doesn't re-read every image over SMB.
 */
class SmbImageFetcher(
    private val uri: Uri,
    private val options: Options,
    private val fs: MediaFs,
    private val diskCache: DiskCache?,
) : Fetcher {

    override suspend fun fetch(): FetchResult = withContext(Dispatchers.IO) {
        val key = options.diskCacheKey ?: uri.toString()
        val readCache = options.diskCachePolicy.readEnabled
        val writeCache = options.diskCachePolicy.writeEnabled

        if (diskCache != null && readCache) {
            diskCache.openSnapshot(key)?.let { snap ->
                return@withContext SourceResult(
                    source = ImageSource(file = snap.data, fileSystem = diskCache.fileSystem, diskCacheKey = key, closeable = snap),
                    mimeType = null,
                    dataSource = DataSource.DISK,
                )
            }
        }

        val p = SmbUri.parse(uri)
        val bytes = fs.readAll(p.host, p.share, p.path)

        if (diskCache != null && writeCache) {
            diskCache.openEditor(key)?.let { editor ->
                try {
                    diskCache.fileSystem.write(editor.data) { write(bytes) }
                    editor.commitAndOpenSnapshot()?.let { snap ->
                        return@withContext SourceResult(
                            source = ImageSource(file = snap.data, fileSystem = diskCache.fileSystem, diskCacheKey = key, closeable = snap),
                            mimeType = null,
                            dataSource = DataSource.NETWORK,
                        )
                    }
                } catch (e: Exception) {
                    runCatching { editor.abort() }
                }
            }
        }
        SourceResult(source = ImageSource(Buffer().write(bytes), options.context), mimeType = null, dataSource = DataSource.NETWORK)
    }

    class Factory(private val fs: MediaFs) : Fetcher.Factory<Uri> {
        override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? =
            if (data.scheme == "smb" || data.scheme == "local") SmbImageFetcher(data, options, fs, imageLoader.diskCache) else null
    }

}
