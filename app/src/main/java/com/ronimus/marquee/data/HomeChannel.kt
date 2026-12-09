package com.ronimus.marquee.data

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.tvprovider.media.tv.PreviewChannel
import androidx.tvprovider.media.tv.PreviewChannelHelper
import androidx.tvprovider.media.tv.PreviewProgram
import androidx.tvprovider.media.tv.TvContractCompat
import com.ronimus.marquee.model.Library
import com.ronimus.marquee.model.Movie
import com.ronimus.marquee.model.Show
import com.ronimus.marquee.model.UserState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * A "Marquee · Recently added" row on the Android TV home screen (Shield, Google TV), with posters
 * that open the film's or show's page. TV devices only; switched off in Settings → TV home screen.
 */
class HomeChannel(
    private val context: Context,
    private val library: LibraryRepository,
    private val userState: UserStateStore,
    private val settings: SettingsStore,
) {
    private val isTv = context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
    private val helper by lazy { PreviewChannelHelper(context) }

    @OptIn(FlowPreview::class)
    fun start(scope: CoroutineScope) {
        if (!isTv) return
        scope.launch(Dispatchers.IO) {
            combine(library.library, userState.state, settings.settings.map { it.homeChannel }.distinctUntilChanged()) { lib, st, on ->
                if (on) picks(lib, st) else null
            }
                .distinctUntilChanged()
                .debounce(10_000)
                .collect { picks ->
                    runCatching { if (picks == null) removeChannel() else publish(picks) }
                        .onFailure { Log.w(TAG, "home channel update failed", it) }
                }
        }
    }

    /** What the row shows; compared between updates so unrelated changes don't rewrite it. */
    private data class Pick(val id: String, val title: String, val poster: String, val description: String?, val isShow: Boolean, val year: Int?)

    private fun picks(lib: Library, st: UserState): List<Pick> =
        lib.titles.filterNot { st.isHidden(it.id) }.sortedByDescending { it.addedMs }
            .mapNotNull { t ->
                // The launcher loads the poster itself, so it must be a web address (not a NAS file).
                val poster = t.posterUrl?.takeIf { it.startsWith("https://") } ?: return@mapNotNull null
                Pick(t.id, t.displayTitle, poster, t.meta?.overview?.takeIf { it.isNotBlank() }, t is Show, t.displayYear)
            }
            .take(MAX_PROGRAMS)

    @SuppressLint("RestrictedApi")
    private fun channelId(): Long? = helper.allChannels.firstOrNull { it.internalProviderId == CHANNEL_KEY }?.id

    @SuppressLint("RestrictedApi")
    private fun publish(picks: List<Pick>) {
        val channel = channelId() ?: run {
            val logo = ContextCompat.getDrawable(context, com.ronimus.marquee.R.mipmap.ic_launcher)!!.toBitmap(160, 160)
            helper.publishDefaultChannel(
                PreviewChannel.Builder()
                    .setDisplayName("Marquee · Recently added")
                    .setInternalProviderId(CHANNEL_KEY)
                    .setAppLinkIntentUri(Uri.parse("marquee://home"))
                    .setLogo(logo)
                    .build(),
            )
        }
        // Programs already in our row, by title id.
        val existing = HashMap<String, Long>()
        context.contentResolver.query(TvContractCompat.buildPreviewProgramsUriForChannel(channel), PreviewProgram.PROJECTION, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val p = PreviewProgram.fromCursor(c)
                p.internalProviderId?.let { existing[it] = p.id }
            }
        }
        val wanted = picks.map { it.id }.toSet()
        existing.filterKeys { it !in wanted }.values.forEach { helper.deletePreviewProgram(it) }
        picks.forEachIndexed { i, p ->
            val b = PreviewProgram.Builder()
                .setChannelId(channel)
                .setType(if (p.isShow) TvContractCompat.PreviewPrograms.TYPE_TV_SERIES else TvContractCompat.PreviewPrograms.TYPE_MOVIE)
                .setTitle(p.title)
                .setPosterArtUri(Uri.parse(p.poster))
                .setPosterArtAspectRatio(TvContractCompat.PreviewProgramColumns.ASPECT_RATIO_2_3)
                .setInternalProviderId(p.id)
                .setIntentUri(Uri.parse("marquee://details?title=${Uri.encode(p.id)}"))
                // Higher weight shows first: newest additions on the left.
                .setWeight(MAX_PROGRAMS - i)
            p.description?.let { b.setDescription(it) }
            p.year?.let { b.setReleaseDate(it.toString()) }
            val id = existing[p.id]
            if (id == null) helper.publishPreviewProgram(b.build()) else helper.updatePreviewProgram(id, b.build())
        }
    }

    @SuppressLint("RestrictedApi")
    private fun removeChannel() {
        channelId()?.let { helper.deletePreviewChannel(it) }
    }

    companion object {
        private const val TAG = "HomeChannel"
        private const val CHANNEL_KEY = "recently-added"
        private const val MAX_PROGRAMS = 20
    }
}
