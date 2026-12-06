package com.ronimus.marquee.smb

import android.net.Uri
import coil.ImageLoader
import coil.decode.DataSource
import coil.decode.ImageSource
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.fetch.SourceResult
import coil.request.Options
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.Buffer

/** Lets Coil load poster.jpg / fanart.jpg straight from the NAS via smb:// URIs. */
class SmbImageFetcher(private val uri: Uri, private val options: Options, private val pool: SmbPool) : Fetcher {
    override suspend fun fetch(): FetchResult {
        val p = SmbUri.parse(uri)
        val bytes = withContext(Dispatchers.IO) { pool.readAll(p.host, p.share, p.path) }
        return SourceResult(
            source = ImageSource(Buffer().write(bytes), options.context),
            mimeType = null,
            dataSource = DataSource.NETWORK,
        )
    }

    class Factory(private val pool: SmbPool) : Fetcher.Factory<Uri> {
        override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? =
            if (data.scheme == "smb") SmbImageFetcher(data, options, pool) else null
    }
}
