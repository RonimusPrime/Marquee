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
        val key = options.diskCacheKey ?: cacheKey(uri.toString())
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
        // NAS artwork is often 2000×3000+ and several MB; cache a screen-sized copy instead so later
        // loads (and the decode) are fast.
        val bytes = shrink(fs.readAll(p.host, p.share, p.path))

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

    private fun shrink(original: ByteArray): ByteArray {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(original, 0, original.size, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0) return original
        val maxW = if (h > w) 600 else 1600 // posters vs backdrops
        if (w <= maxW * 1.3) return original
        var sample = 1
        while (w / (sample * 2) >= maxW) sample *= 2
        val bmp = android.graphics.BitmapFactory.decodeByteArray(original, 0, original.size,
            android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }) ?: return original
        return java.io.ByteArrayOutputStream().use { out ->
            bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, out)
            bmp.recycle()
            out.toByteArray()
        }
    }

    companion object {
        /** Versioned so originals cached by older builds are replaced by the shrunk copies. */
        fun cacheKey(url: String) = "t1|$url"
    }

    class Factory(private val fs: MediaFs) : Fetcher.Factory<Uri> {
        override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? =
            if (data.scheme == "smb" || data.scheme == "local") SmbImageFetcher(data, options, fs, imageLoader.diskCache) else null
    }

}
