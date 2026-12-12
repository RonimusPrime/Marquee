package com.ronimus.marquee.data

import com.ronimus.marquee.model.Episode
import com.ronimus.marquee.model.Library
import com.ronimus.marquee.model.Meta
import com.ronimus.marquee.model.Movie
import com.ronimus.marquee.model.Progress
import com.ronimus.marquee.model.Show
import com.ronimus.marquee.model.UserState
import com.ronimus.marquee.model.VideoFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MarathonTest {
    private fun f(k: String) = VideoFile(k, "s", "h", "Media", "$k.mkv", 1, 0)
    private fun m(id: String, year: Int, coll: Int? = 8091) = Movie(id, id, year, f(id), Meta(tmdbId = year, collectionId = coll, collectionName = "Alien"))
    private val alien = m("alien", 1979)
    private val aliens = m("aliens", 1986)
    private val alien3 = m("alien3", 1992)
    private val heat = m("heat", 1995, coll = null)
    private val lib = Library(listOf(alien, aliens, alien3, heat), emptyList())
    private fun watched(vararg ids: String) = UserState(progress = ids.associateWith { Progress(1, 1, 1, watched = true) })

    @Test fun nextIsTheFollowingFilm() {
        val c = Rows.collectionOf(alien, lib, UserState())
        assertEquals("aliens", Rows.nextInCollection(alien, c, UserState())?.id)
        assertEquals("alien3", Rows.nextInCollection(aliens, c, UserState())?.id)
        assertNull(Rows.nextInCollection(alien3, c, UserState()))
        assertNull(Rows.collectionOf(heat, lib, UserState()))
    }

    @Test fun skipsWatchedFilmsUnlessAllAre() {
        val st = watched("aliens")
        assertEquals("alien3", Rows.nextInCollection(alien, Rows.collectionOf(alien, lib, st), st)?.id)
        val all = watched("aliens", "alien3")
        assertEquals("aliens", Rows.nextInCollection(alien, Rows.collectionOf(alien, lib, all), all)?.id)
    }

    @Test fun filmsAddedToATmdbCollectionJoinIt() {
        val reboot = m("alienrb", 2026, coll = null)
        val lib2 = Library(listOf(alien, aliens, alien3, heat, reboot), emptyList())
        val st = UserState(collections = mapOf("tmdb:8091" to com.ronimus.marquee.model.CustomCollection("Alien Collection", listOf("alienrb"), 1)))
        val c = Rows.collections(lib2, st).first { it.id == "tmdb:8091" }
        assertEquals(listOf("alien", "aliens", "alien3", "alienrb"), c.titles.map { it.id })
        // The added-to entry isn't listed as a separate user collection.
        assertEquals(1, Rows.collections(lib2, st).count { it.name.startsWith("Alien") })
        // A TMDB collection with one owned film plus one added film appears too.
        val solo = Library(listOf(m("hb", 2004, coll = 17235), m("hb19", 2019, coll = null)), emptyList())
        val st2 = UserState(collections = mapOf("tmdb:17235" to com.ronimus.marquee.model.CustomCollection("Hellboy Collection", listOf("hb19"), 1)))
        assertEquals(listOf("hb", "hb19"), Rows.collections(solo, st2).single().titles.map { it.id })
    }

    @Test fun shuffleKeepsEveryEpisodeAndIsStablePerSeed() {
        val show = Show("s", "S", 2000, (1..12).map { Episode(1, it, f("e$it")) }, null)
        val a = Rows.shuffled(show, 42)
        assertEquals(show.episodes.toSet(), a.toSet())
        assertEquals(a, Rows.shuffled(show, 42))
        assertNotEquals(show.episodes, a)
    }
}

class CollectionArtTest {
    private fun f(k: String) = VideoFile(k, "s", "h", "Media", "$k.mkv", 1, 0)
    private fun m(id: String, coll: Int? = null) = Movie(id, id, 2000, f(id), Meta(tmdbId = id.hashCode(), poster = "p/$id", backdrop = "b/$id", collectionId = coll, collectionName = "Alien"))
    private val films = listOf("a", "b", "c", "d", "e").map { m(it) }
    private val lib = Library(films + listOf(m("x", 8091), m("y", 8091)), emptyList())
    private fun cc(ids: List<String>, poster: String? = null, backdrop: String? = null, onHome: Boolean = false) =
        com.ronimus.marquee.model.CustomCollection("Favorites", ids, 1, poster = poster, backdrop = backdrop, onHome = onHome)

    @Test fun automaticArtIsMosaicFromFourPosters() {
        val three = Rows.collections(lib, UserState(collections = mapOf("user:1" to cc(listOf("a", "b", "c"))))).first { it.id == "user:1" }
        assertEquals("p/a", three.poster)
        val four = Rows.collections(lib, UserState(collections = mapOf("user:1" to cc(listOf("a", "b", "c", "d", "e"))))).first { it.id == "user:1" }
        org.junit.Assert.assertTrue(four.isMosaic)
        assertEquals(listOf("p/a", "p/b", "p/c", "p/d"), four.mosaic)
    }

    @Test fun chosenArtWinsForUserAndTmdbCollections() {
        val st = UserState(collections = mapOf(
            "user:1" to cc(listOf("a", "b"), poster = "smb://h/Media/.marquee/collections/fav.jpg", backdrop = "b/b"),
            "tmdb:8091" to com.ronimus.marquee.model.CustomCollection("Alien Collection", emptyList(), 1, poster = "p/mine"),
        ))
        val all = Rows.collections(lib, st)
        assertEquals("smb://h/Media/.marquee/collections/fav.jpg", all.first { it.id == "user:1" }.poster)
        assertEquals("b/b", all.first { it.id == "user:1" }.backdrop)
        assertEquals("p/mine", all.first { it.id == "tmdb:8091" }.poster)
        assertEquals(listOf("x", "y"), all.first { it.id == "tmdb:8091" }.titles.map { it.id })
    }

    @Test fun pinnedCollectionBecomesAHomeRowAfterMyList() {
        val st = UserState(
            favorites = mapOf("e" to com.ronimus.marquee.model.Favorite(true, 1)),
            collections = mapOf("user:1" to cc(listOf("c", "a"), onHome = true), "user:2" to cc(listOf("b")).copy(name = "Other")),
        )
        val rows = Rows.build(lib, st, HomeTab.HOME).map { it.title }
        assertEquals(rows.indexOf("My List") + 1, rows.indexOf("Favorites"))
        org.junit.Assert.assertFalse("Other" in rows)
        assertEquals(listOf("c", "a"), Rows.pinnedCollections(lib, st).single().items.map { it.id })
        org.junit.Assert.assertTrue(Rows.pinnedCollections(lib, UserState(collections = mapOf("user:1" to cc(emptyList(), onHome = true)))).isEmpty())
    }
}

class CollectionOrderTest {
    private fun f(k: String) = VideoFile(k, "s", "h", "Media", "$k.mkv", 1, 0)
    private fun m(id: String, added: Long) = Movie(id, id, 2000, VideoFile(id, "s", "h", "Media", "$id.mkv", 1, added), null)
    private fun c(name: String, vararg t: Movie) = MovieCollection(name, name, null, null, t.toList())
    private val list = listOf(c("Zed", m("a", 5)), c("Alpha", m("b", 1), m("c", 2)), c("The Matrix", m("d", 9), m("e", 3), m("f", 4)))

    @Test fun orders() {
        assertEquals(list, Rows.sortCollections(list, CollectionOrder.YOURS_FIRST))
        assertEquals(listOf("Alpha", "The Matrix", "Zed"), Rows.sortCollections(list, CollectionOrder.TITLE).map { it.name })
        assertEquals(listOf("The Matrix", "Alpha", "Zed"), Rows.sortCollections(list, CollectionOrder.SIZE).map { it.name })
        assertEquals(listOf("The Matrix", "Zed", "Alpha"), Rows.sortCollections(list, CollectionOrder.RECENT).map { it.name })
    }
}

class AlphaIndexTest {
    private fun f(k: String) = VideoFile(k, "s", "h", "Media", "$k.mkv", 1, 0)
    private fun m(name: String) = Movie(name, name, 2000, f(name), null)

    @Test fun lettersIgnoreArticlesAndGroupDigits() {
        assertEquals('M', AlphaIndex.letterOf("The Matrix"))
        assertEquals('Q', AlphaIndex.letterOf("A Quiet Place"))
        assertEquals(AlphaIndex.OTHER, AlphaIndex.letterOf("1917"))
        assertEquals('E', AlphaIndex.letterOf("Ébène"))
    }

    @Test fun startsFollowTheSortedList() {
        val sorted = Rows.filterSort(listOf(m("Zodiac"), m("The Matrix"), m("1917"), m("Alien"), m("Aliens"), m("Mad Max")), null, SortOrder.TITLE, WatchFilter.ALL, UserState(), { null })
        val starts = AlphaIndex.starts(sorted)
        starts.forEach { (letter, i) -> assertEquals(letter, AlphaIndex.letterOf(sorted[i].displayTitle)) }
        assertEquals(starts.map { it.first }.toSet().size, starts.size)
    }
}

class ProbedTagsTest {
    private fun s(mime: String, w: Int = 0, h: Int = 0, ct: Int = -1, ch: Int = 0, label: String? = null, codecs: String? = null) =
        ProbedTags.Stream(mime, codecs, w, h, ct, ch, label)

    @Test fun dolbyVisionRemuxWithAtmos() {
        val tags = ProbedTags.tags(listOf(
            s("video/dolby-vision", 3840, 1600, ct = 6, codecs = "dvhe.08.06"),
            s("audio/true-hd", ch = 8, label = "TrueHD Atmos 7.1"),
            s("audio/ac3", ch = 6),
        ))
        assertEquals(listOf("4K", "Dolby Vision", "Atmos", "TrueHD 7.1"), tags)
    }

    @Test fun hdr10WithDtsHd() {
        assertEquals(listOf("4K", "HDR10", "DTS-HD MA 5.1"), ProbedTags.tags(listOf(s("video/hevc", 3840, 2160, ct = 6), s("audio/vnd.dts.hd", ch = 6))))
    }

    @Test fun plainHdWithStereo() {
        assertEquals(listOf("1080p", "AAC 2.0"), ProbedTags.tags(listOf(s("video/avc", 1920, 1080), s("audio/mp4a-latm", ch = 2))))
        assertEquals(emptyList<String>(), ProbedTags.tags(emptyList()))
    }
}

class GroupedSearchTest {
    private fun f(k: String) = VideoFile(k, "s", "h", "Media", "$k.mkv", 1, 0)
    private val weaver = com.ronimus.marquee.model.CastMember(10205, "Sigourney Weaver", photo = "w.jpg")
    private fun m(id: String, name: String, cast: List<com.ronimus.marquee.model.CastMember> = emptyList()) =
        Movie(id, name, 1986, f(id), Meta(tmdbId = 1, people = cast))

    @Test fun splitsKindsAndFindsPeopleAndCollections() {
        val alien = m("a", "Alien", listOf(weaver)); val aliens = m("b", "Aliens", listOf(weaver)); val avatar = m("c", "Avatar", listOf(weaver))
        val show = Show("s", "Alien Nation", 1989, listOf(Episode(1, 1, f("e"))), null)
        val coll = MovieCollection("tmdb:8091", "Alien Collection", null, null, listOf(alien, aliens))
        val g = LibrarySearch.grouped(listOf(alien, aliens, avatar, show), listOf(coll), "alien")
        assertEquals(setOf("a", "b"), g.movies.map { it.id }.toSet())
        assertEquals(listOf("s"), g.shows.map { it.id })
        assertEquals(listOf("tmdb:8091"), g.collections.map { it.id })
        org.junit.Assert.assertTrue(g.people.isEmpty())
        val p = LibrarySearch.grouped(listOf(alien, aliens, avatar), emptyList(), "weaver")
        assertEquals(listOf(10205), p.people.map { it.id })
        assertEquals(3, p.movies.size)
    }
}

