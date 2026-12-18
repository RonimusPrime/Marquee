package com.ronimus.marquee.smb

import com.ronimus.marquee.model.Source
import com.ronimus.marquee.model.SourceKind
import com.ronimus.marquee.model.SourceType
import kotlinx.coroutines.Job
import org.junit.Assert.*
import org.junit.Test

class FolderWatchJobs189Test {
    private val movie = Source("movie", "nas", "video", "Movies", SourceKind.MOVIES, "olduser")
    private val tv = movie.copy(id = "tv", path = "TV", kind = SourceKind.TV)
    private val other = movie.copy(id = "other", host = "other")
    private val local = movie.copy(id = "local", type = SourceType.LOCAL)

    @Test fun sameSourcesStayRunningAndChangedSourceRetiresItsOldJob() {
        val starts = mutableListOf<Pair<Source, Job>>()
        val watches = FolderWatchJobs { source -> Job().also { starts += source to it } }
        watches.watch(listOf(movie, tv, local))
        assertEquals(listOf(movie, tv), starts.map { it.first })
        watches.watch(listOf(movie, tv, local))
        assertEquals(2, starts.size)
        val changed = movie.copy(username = "newuser")
        watches.watch(listOf(changed, tv))
        assertEquals(changed, starts.last().first)
        assertTrue(starts[0].second.isCancelled)
        assertTrue(starts[1].second.isActive)
        watches.watch(listOf(changed))
        assertTrue(starts[1].second.isCancelled)
        watches.stopAll()
        assertTrue(starts.all { it.second.isCancelled })
    }

    @Test fun refreshRestartsOnlyTheTargetHostEvenWhenSourceMetadataIsUnchanged() {
        val starts = mutableListOf<Pair<Source, Job>>()
        val watches = FolderWatchJobs { source -> Job().also { starts += source to it } }
        watches.watch(listOf(movie, tv, other))
        watches.refresh("NAS")
        assertEquals(5, starts.size)
        assertTrue(starts[0].second.isCancelled)
        assertTrue(starts[1].second.isCancelled)
        assertTrue(starts[2].second.isActive)
        assertEquals(setOf(movie, tv), starts.drop(3).map { it.first }.toSet())
        watches.stopAll()
        watches.refresh("nas")
        assertEquals(5, starts.size)
    }
}
