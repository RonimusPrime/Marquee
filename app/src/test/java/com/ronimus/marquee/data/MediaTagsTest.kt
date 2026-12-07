package com.ronimus.marquee.data

import org.junit.Assert.assertEquals
import org.junit.Test

class MediaTagsTest {
    @Test fun ytsStyleName() {
        assertEquals(listOf("1080p", "H.264", "AAC", "5.1", "WEB"), MediaTags.parse("The.Running.Man.2025.1080p.WEBRip.x264.AAC5.1-[YTS.LT].mp4"))
    }

    @Test fun uhdRemux() {
        assertEquals(listOf("4K", "Dolby Vision", "HEVC", "Atmos", "7.1", "Remux"), MediaTags.parse("Dune.2021.2160p.UHD.BluRay.REMUX.DV.HEVC.TrueHD.Atmos.7.1-GRP.mkv"))
    }

    @Test fun plainNameHasNoTags() {
        assertEquals(emptyList<String>(), MediaTags.parse("Heat (1995).mkv"))
    }

    @Test fun yearIsNotAChannelLayout() {
        assertEquals(listOf("720p"), MediaTags.parse("Movie 2005.1 720p.mkv"))
    }

    @Test fun posterBadgesKeepOnlyTheHeadlineTags() {
        assertEquals(listOf("4K", "DV", "ATMOS"), MediaTags.posterBadges("Dune.2021.2160p.DV.HEVC.TrueHD.Atmos.7.1-GRP.mkv"))
        assertEquals(listOf("HDR"), MediaTags.posterBadges("Heat.1995.1080p.HDR10.x265.mkv"))
        assertEquals(emptyList<String>(), MediaTags.posterBadges("Heat (1995).mkv"))
    }
}
