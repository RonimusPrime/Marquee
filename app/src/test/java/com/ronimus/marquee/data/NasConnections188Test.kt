package com.ronimus.marquee.data

import com.ronimus.marquee.model.Source
import com.ronimus.marquee.model.SourceKind
import com.ronimus.marquee.model.SourceType
import org.junit.Assert.*
import org.junit.Test

class NasConnections188Test {
    private val old = NasConnection("192.168.1.10", "ron", "WORKGROUP")
    private val next = NasConnection("192.168.1.20", "newuser")
    private val movie = Source("movie", old.host, "video", "Movies", SourceKind.MOVIES, old.username, old.domain)
    private val tv = Source("tv", old.host, "video", "TV", SourceKind.TV)
    private val local = Source("usb", "local", "usb", "", SourceKind.MOVIES, type = SourceType.LOCAL)
    private val baseline = AppSettings(sources = listOf(movie, tv, local), skipSeconds = 30)

    @Test fun legacySourcesAndOrphanCredentialsAreVisibleWithoutSecretValues() {
        assertEquals(listOf(old), NasConnections.configured(baseline))
        val visible = NasConnections.visible(baseline, setOf("192.168.1.10|ron", "192.168.1.5|olduser", "os_password"))
        assertEquals(listOf(old, NasConnection("192.168.1.5", "olduser")), visible)
    }

    @Test fun replacementPreservesAllSourceIdsPathsKindsAndOtherSettings() {
        val migrated = NasConnections.save(baseline, old, next)
        assertEquals(listOf(movie, tv).map { it.copy(host = next.host, username = next.username, domain = next.domain) } + local, migrated.sources)
        assertEquals(30, migrated.skipSeconds)
        assertEquals(listOf(old, next), NasConnections.configured(migrated))
        assertEquals(emptyList<Source>(), NasConnections.folders(migrated, old.host))
        assertEquals(listOf(next), NasConnections.configured(NasConnections.remove(migrated, old.host)))
    }

    @Test fun removalCannotDetachActiveMediaFolders() {
        assertThrows(IllegalArgumentException::class.java) { NasConnections.remove(baseline, old.host) }
        assertEquals(baseline.sources, NasConnections.remove(baseline, "unrelated").sources)
    }

    @Test fun replacementIncludesFoldersAlreadyMovedToNewAddress() {
        val partial = baseline.copy(sources = listOf(movie.copy(host = next.host), tv, local))
        assertEquals(setOf("movie", "tv"), NasConnections.affected(partial, old, next).map { it.id }.toSet())
        val result = NasConnections.save(partial, old, next)
        assertEquals(listOf(next.host, next.host, local.host), result.sources.map { it.host })
        assertEquals(listOf(next.username, next.username, local.username), result.sources.map { it.username })
    }

    @Test fun newConnectionIsIndependentAndDuplicateHostsAreRejected() {
        val added = NasConnections.save(baseline, null, next)
        assertEquals(baseline.sources, added.sources)
        assertThrows(IllegalArgumentException::class.java) { NasConnections.save(added, null, next) }
        assertFalse(NasConnections.validHost("smb://nas/movies"))
        assertFalse(NasConnections.validHost("nas/share"))
        assertTrue(NasConnections.validHost("nas.local"))
    }

    @Test fun standaloneLoginSurvivesRemovingLastFolderAndCaseInsensitiveEdit() {
        val detached = NasConnections.withRegistered(baseline).copy(sources = listOf(local))
        assertEquals(listOf(old), NasConnections.configured(detached))
        val named = NasConnection("NAS.local", "account")
        val changed = NasConnections.save(AppSettings(nasConnections = listOf(named)), named, named.copy(host = "nas.LOCAL", username = "other"))
        assertEquals(listOf(NasConnection("nas.LOCAL", "other")), NasConnections.configured(changed))
    }
}
