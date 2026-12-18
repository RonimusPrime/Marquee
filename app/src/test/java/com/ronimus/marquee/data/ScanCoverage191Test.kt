package com.ronimus.marquee.data

import com.ronimus.marquee.model.Source
import com.ronimus.marquee.model.SourceKind
import com.ronimus.marquee.model.SourceType
import com.ronimus.marquee.model.VideoFile
import org.junit.Assert.*
import org.junit.Test

class ScanCoverage191Test {
    private val movies = Source("movies", "old-nas", "video", "Movies", SourceKind.MOVIES)
    private val tv = Source("tv", "old-nas", "video", "TV", SourceKind.TV)
    private fun video(path: String, source: Source = movies) =
        VideoFile("${source.share}/$path".lowercase(), source.id, source.host, source.share, path, 1, 0)

    @Test fun failedSubtreeRetainsOnlyItsOwnFilesNotSuccessfulSiblings() {
        val coverage = ScanCoverage()
        coverage.mark(movies, "Movies/Locked")
        assertTrue(coverage.incomplete)
        assertFalse(coverage.complete(movies))
        assertTrue(coverage.complete(tv))
        assertEquals(movies, coverage.retainedSource(video("movies/locked/Film A.mkv")))
        assertNull(coverage.retainedSource(video("Movies/Locked2/Film B.mkv")))
        assertNull(coverage.retainedSource(video("Movies/Accessible/Deleted.mkv")))
        assertNull(coverage.retainedSource(video("Movies/Locked/Film A.mkv", tv)))
    }

    @Test fun entireRootFailureRetainsEarlierMediaButNotOtherConfiguredRoots() {
        val coverage = ScanCoverage()
        coverage.mark(movies, "Movies/Locked")
        coverage.mark(movies, "Movies")
        assertEquals(movies, coverage.retainedSource(video("Movies/Other/Film.mkv")))
        assertNull(coverage.retainedSource(video("TV/Old.mkv")))
        assertNull(coverage.retainedSource(video("Movies2/Old.mkv")))
        assertTrue(coverage.complete(tv))
    }

    @Test fun addressReplacementKeepsFileIdentityAndReturnsNewSource() {
        val migrated = movies.copy(host = "new-nas")
        val coverage = ScanCoverage()
        coverage.mark(migrated, "Movies")
        val original = video("Movies/Title.mkv")
        val retained = coverage.retainedSource(original)
        assertEquals(migrated, retained)
        assertEquals(original.key, original.copy(host = retained!!.host).key)
        assertNull(coverage.retainedSource(original.copy(share = "different")))
    }

    @Test fun optionalSidecarGapDoesNotMarkTheVideoUnreadable() {
        val coverage = ScanCoverage()
        coverage.mark(movies, "Movies/Film/Subs")
        assertNull(coverage.retainedSource(video("Movies/Film/Film.mkv")))
        assertTrue(coverage.unreadable(movies.id, movies.share, "Movies/Film/Subs/English.srt"))
        assertFalse(coverage.unreadable(movies.id, movies.share, "Movies/Film/English.srt"))
        assertFalse(coverage.complete(movies))
    }

    @Test fun localFolderCaseIsRespectedAndCleanScansNeverRetainMissingFiles() {
        val local = Source("local", "local", "local", "", SourceKind.MOVIES, type = SourceType.LOCAL)
        val coverage = ScanCoverage()
        assertFalse(coverage.incomplete)
        assertNull(coverage.retainedSource(video("Gone.mkv", local)))
        coverage.mark(local, "Films/Locked")
        assertEquals(local, coverage.retainedSource(video("Films/Locked/A.mkv", local)))
        assertNull(coverage.retainedSource(video("films/locked/A.mkv", local)))
    }
}
