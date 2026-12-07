package com.ronimus.marquee.data

import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryAuditTest {
    private fun e(p: String, dir: Boolean = false) = LibraryAudit.Entry(p, dir, if (dir) 0 else 1_500_000_000)

    @Test fun flagsRenamedCategoryFolderStraysAndGaps() {
        val entries = listOf(
            e("TV/The Wire (2002)", true), e("TV/The Wire (2002)/Lost", true), e("TV/The Wire (2002)/Lost/lost.s01e01.mkv"),
            e("TV/The Wire (2002)/Wire", true), e("TV/The Wire (2002)/Wire/wire.s01e01.mkv"),
            e("TV/Empty", true),
            e("TV/Dark (2017)", true), e("TV/Dark (2017)/Season 01", true), e("TV/Dark (2017)/Season 01/Dark (2017) - S01E01.mkv"),
            e("TV/Dark (2017)/Season 01/old.name.en.srt"), e("TV/Dark (2017)/tvshow.nfo"), e("TV/Dark (2017)/stray.en.srt"),
            e("TV/mystery.mkv"),
        )
        val titles = listOf(
            LibraryAudit.TitleInfo("Lost", true, 4607, true, false, listOf("TV/The Wire (2002)/Lost/lost.s01e01.mkv")),
            LibraryAudit.TitleInfo("The Wire", true, 1438, false, false, listOf("TV/The Wire (2002)/Wire/wire.s01e01.mkv")),
            LibraryAudit.TitleInfo("Dark", true, 70523, true, true, listOf("TV/Dark (2017)/Season 01/Dark (2017) - S01E01.mkv")),
        )
        val r = LibraryAudit.report(listOf("Marquee audit"), listOf(LibraryAudit.Source("TV", "TV", entries)), titles)
        assertTrue(r, r.contains("FOLDER NAMED LIKE ONE TITLE BUT HOLDS 2"))
        assertTrue(r, r.contains("VIDEO NOT IN THE LIBRARY (1)\n   TV/mystery.mkv"))
        assertTrue(r, r.contains("MATCH NOT CERTAIN (check with Fix Info) (1)"))
        assertTrue(r, r.contains("NO .nfo (1)\n   Lost"))
        // A loose subtitle in a one-video folder is that video's; one in a folder with no video is a stray.
        assertTrue(r, r.contains("SUBTITLE/.nfo WITH NO MATCHING VIDEO (1)\n   TV/Dark (2017)/stray.en.srt"))
        assertTrue(r, r.contains("EMPTY FOLDER (1)\n   TV/Empty"))
        assertTrue(r, !r.contains("NOT IN ITS OWN FOLDER") || !r.contains("Dark  —"))
        assertTrue(r, r.contains("-- FULL TREE"))
    }
}
