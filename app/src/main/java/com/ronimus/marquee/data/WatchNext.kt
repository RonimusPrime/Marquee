package com.ronimus.marquee.data

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import androidx.tvprovider.media.tv.TvContractCompat
import androidx.tvprovider.media.tv.WatchNextProgram
import com.ronimus.marquee.model.Library
import com.ronimus.marquee.model.Movie
import com.ronimus.marquee.model.Show
import com.ronimus.marquee.model.UserState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch

/**
 * Mirrors Marquee's Continue Watching into the Android/Google TV home screen ("Play Next" /
 * "Continue watching"), so you can resume without opening the app. TV devices only.
 */
class WatchNext(private val context: Context, private val library: LibraryRepository, private val userState: UserStateStore) {

    private val isTv = context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)

    @OptIn(FlowPreview::class)
    fun start(scope: CoroutineScope) {
        if (!isTv) return
        scope.launch(Dispatchers.IO) {
            combine(library.library, userState.state) { lib, st -> lib to st }
                .debounce(5_000)
                .collect { (lib, st) -> runCatching { publish(lib, st) }.onFailure { Log.w(TAG, "watch next update failed", it) } }
        }
    }

    private data class Entry(val providerId: String, val program: WatchNextProgram)

    private fun entries(lib: Library, st: UserState): List<Entry> =
        Rows.continueWatching(lib.titles.filterNot { st.isHidden(it.id) }, st).take(20).mapNotNull { t ->
            val target = Rows.playTarget(t, st)
            val file = target.file
            val p = st.progress[file.key]
            val poster = t.posterUrl?.takeIf { it.startsWith("http") } ?: return@mapNotNull null
            val b = WatchNextProgram.Builder()
                .setWatchNextType(if (p?.inProgress == true) TvContractCompat.WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE else TvContractCompat.WatchNextPrograms.WATCH_NEXT_TYPE_NEXT)
                .setLastEngagementTimeUtcMillis(p?.updatedMs ?: System.currentTimeMillis())
                .setTitle(t.displayTitle)
                .setPosterArtUri(Uri.parse(poster))
                .setPosterArtAspectRatio(TvContractCompat.PreviewProgramColumns.ASPECT_RATIO_2_3)
                .setInternalProviderId(file.key)
                .setIntentUri(Uri.parse("marquee://play?title=${Uri.encode(t.id)}&key=${Uri.encode(file.key)}"))
            t.meta?.overview?.takeIf { it.isNotBlank() }?.let { b.setDescription(it) }
            when (t) {
                is Movie -> b.setType(TvContractCompat.PreviewProgramColumns.TYPE_MOVIE)
                is Show -> {
                    val ep = target.episode
                    b.setType(TvContractCompat.PreviewProgramColumns.TYPE_TV_EPISODE)
                    if (ep != null) {
                        b.setSeasonNumber(ep.season).setEpisodeNumber(ep.episode)
                        ep.name?.let { b.setEpisodeTitle(it) }
                    }
                }
            }
            if (p != null && p.durationMs > 0) {
                b.setDurationMillis(p.durationMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                b.setLastPlaybackPositionMillis(p.positionMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            }
            Entry(file.key, b.build())
        }

    @SuppressLint("RestrictedApi")
    private fun publish(lib: Library, st: UserState) {
        val resolver = context.contentResolver
        // Our existing rows, by internal provider id (the file key).
        val existing = HashMap<String, Long>()
        resolver.query(TvContractCompat.WatchNextPrograms.CONTENT_URI, WatchNextProgram.PROJECTION, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val program = WatchNextProgram.fromCursor(c)
                program.internalProviderId?.let { existing[it] = program.id }
            }
        }
        val wanted = entries(lib, st)
        val wantedIds = wanted.map { it.providerId }.toSet()
        for ((pid, id) in existing) {
            if (pid !in wantedIds) resolver.delete(TvContractCompat.buildWatchNextProgramUri(id), null, null)
        }
        for (e in wanted) {
            val id = existing[e.providerId]
            if (id == null) resolver.insert(TvContractCompat.WatchNextPrograms.CONTENT_URI, e.program.toContentValues())
            else resolver.update(TvContractCompat.buildWatchNextProgramUri(id), e.program.toContentValues(), null, null)
        }
    }

    companion object {
        private const val TAG = "WatchNext"
    }
}

