package com.ronimus.marquee

import android.content.Context
import coil.imageLoader
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Size
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope

/**
 * Downloads every poster into the on-device artwork cache in the background, a few at a time, so
 * scrolling an 800-title library shows art immediately instead of fetching it card by card.
 * Already-cached images are skipped, so after the first run this costs almost nothing.
 */
class ArtworkWarmer(private val context: Context, private val container: AppContainer) {

    @OptIn(FlowPreview::class)
    fun start() {
        container.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            delay(4_000) // let the first screen load its own images first
            container.library.library
                .distinctUntilChangedBy { lib -> lib.titles.map { it.posterUrl } }
                .debounce(3_000)
                .collectLatest { lib -> warm(lib.titles.mapNotNull { it.posterUrl?.let(::cardUrl) }.distinct()) }
        }
    }

    private suspend fun warm(urls: List<String>) = coroutineScope {
        val loader = context.imageLoader
        val disk = loader.diskCache ?: return@coroutineScope
        // Bound both requests and queued coroutines, and yield bandwidth during playback.
        for (batch in urls.chunked(4)) {
            while (container.playbackActive.value) delay(1_000)
            coroutineScope {
                for (url in batch) launch {
                    val key = if (url.startsWith("smb:") || url.startsWith("local:")) com.ronimus.marquee.smb.SmbImageFetcher.cacheKey(url) else url
                    if (disk.openSnapshot(key)?.use { true } == true) return@launch
                    loader.execute(
                        ImageRequest.Builder(context).data(url).size(Size(8, 8))
                            .memoryCachePolicy(CachePolicy.DISABLED).build(),
                    )
                }
            }
        }
    }

    companion object {
        /** Same rewrite the poster cards use, so the cache keys match. */
        fun cardUrl(url: String): String = url.replace("/t/p/w500/", "/t/p/w342/")
    }
}
