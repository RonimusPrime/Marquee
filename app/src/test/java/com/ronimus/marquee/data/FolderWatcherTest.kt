package com.ronimus.marquee.data

import com.ronimus.marquee.data.NasChanges
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderWatcherTest {
    @Test fun whatTriggersARescan() {
        assertTrue(NasChanges.matters("Alien (1979)\\Alien (1979).mkv"))
        assertTrue(NasChanges.matters("Dr. Strangelove (1964)"))
        assertTrue(NasChanges.matters("Alien.1979.1080p"))
        assertFalse(NasChanges.matters("Alien (1979)\\Alien (1979).nfo"))
        assertFalse(NasChanges.matters("Alien (1979)\\Subs\\English.srt"))
        assertFalse(NasChanges.matters("Alien (1979)\\poster.jpg"))
        assertFalse(NasChanges.matters(".marquee\\state.json"))
        assertFalse(NasChanges.matters("@eaDir\\Alien.mkv"))
    }
}
