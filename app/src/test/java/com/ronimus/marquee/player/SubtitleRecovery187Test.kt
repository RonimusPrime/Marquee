package com.ronimus.marquee.player

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class SubtitleRecovery187Test {
    private val first = SubtitleRecovery.Source("en", "smb://nas/Movies/Film.en.srt")
    private val second = SubtitleRecovery.Source("es", "smb://nas/Movies/Film.es.srt")
    private val third = SubtitleRecovery.Source("fr", "smb://nas/Movies/Film.fr.srt")

    @Test fun videoOrUnknownFailureNeverRemovesAnExternalSubtitle() {
        val recovery = SubtitleRecovery()
        assertNull(recovery.excludeFailed("film", "smb://nas/Movies/Film.mkv", listOf(first, second)))
        assertNull(recovery.excludeFailed("film", null, listOf(first, second)))
        assertNull(recovery.excludeFailed("film", first.uri, listOf(first, first.copy(id = "duplicate"))))
        assertTrue(recovery.excludedFor("film").isEmpty())
    }

    @Test fun recoverySkipsOnlyConfirmedSourceAndCannotLoop() {
        val recovery = SubtitleRecovery(maxAttemptsPerVideo = 2)
        assertEquals("en", recovery.excludeFailed("film", first.uri, listOf(first, second, third)))
        assertEquals(setOf("en"), recovery.excludedFor("film"))
        assertNull(recovery.excludeFailed("film", first.uri, listOf(first, second, third)))
        assertEquals("es", recovery.excludeFailed("film", second.uri, listOf(second, third)))
        assertNull(recovery.excludeFailed("film", third.uri, listOf(third)))
        assertEquals(setOf("en", "es"), recovery.excludedFor("film"))
        assertTrue(recovery.excludedFor("episode").isEmpty())
    }

    @Test fun explicitRetryOnlyResetsTheSelectedVideo() {
        val recovery = SubtitleRecovery()
        recovery.excludeFailed("film", first.uri, listOf(first))
        recovery.excludeFailed("episode", second.uri, listOf(second))
        recovery.retry("film")
        assertTrue(recovery.excludedFor("film").isEmpty())
        assertEquals(setOf("es"), recovery.excludedFor("episode"))
        assertEquals("en", recovery.excludeFailed("film", first.uri, listOf(first)))
    }

    @Test fun parserEvidenceMustBeTheSameExceptionOrCauseForTheSameVideo() {
        val evidence = SourceFailureEvidence()
        val readFailure = IOException("same description")
        evidence.record("movie", first.uri, readFailure)
        assertEquals(first.uri, evidence.matchingUri("movie", IOException("wrapped", readFailure)))
        assertNull(evidence.matchingUri("movie", IOException("same description")))
        assertNull(evidence.matchingUri("another movie", IOException("wrapped", readFailure)))
        evidence.record("movie", second.uri, IOException("wrapped", readFailure))
        assertNull(evidence.matchingUri("movie", IOException("ambiguous", readFailure)))
    }

    @Test fun oldFailureEvidenceIsBounded() {
        val evidence = SourceFailureEvidence(capacity = 2)
        val old = IOException("old")
        val newest = IOException("new")
        evidence.record("film", first.uri, old)
        evidence.record("film", second.uri, IOException("other"))
        evidence.record("film", third.uri, newest)
        assertNull(evidence.matchingUri("film", old))
        assertEquals(third.uri, evidence.matchingUri("film", newest))
    }

    @Test fun offlineVideoOnlyUsesLocalSidecarsAndHonorsExclusions() {
        val paths = listOf("remote.en.srt", "local.es.srt", "local.fr.srt")
        val local: (String) -> Boolean = { it.startsWith("local") }
        val excluded: (String) -> Boolean = { it == "local.fr.srt" }
        assertEquals(listOf("local.es.srt"), eligibleSidecars(paths, true, local, excluded))
        assertEquals(listOf("remote.en.srt", "local.es.srt"), eligibleSidecars(paths, false, local, excluded))
        assertEquals(paths, eligibleSidecars(paths, false, { error("No local lookup for online files") }, { false }))
    }
}
