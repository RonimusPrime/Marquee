package com.ronimus.marquee.data

import org.junit.Assert.assertEquals
import org.junit.Test

class SubtitleShiftTest {
    @Test fun srtShiftsBothWaysAndClampsAtZero() {
        val srt = "1\n00:00:01,000 --> 00:00:02,500\nAt 10:30 we leave\n\n2\n01:59:59,900 --> 02:00:00,100\nBye"
        assertEquals(
            "1\n00:00:01,750 --> 00:00:03,250\nAt 10:30 we leave\n\n2\n02:00:00,650 --> 02:00:00,850\nBye",
            SubtitleShift.shift(srt, "a.srt", 750),
        )
        assertEquals("1\n00:00:00,000 --> 00:00:00,500\nAt 10:30 we leave\n\n2\n01:59:57,900 --> 01:59:58,100\nBye",
            SubtitleShift.shift(srt, "a.srt", -2000))
    }

    @Test fun vttShortTimesAndAss() {
        assertEquals("WEBVTT\n\n00:01:02.750 --> 00:01:04.000 align:start\nHi",
            SubtitleShift.shift("WEBVTT\n\n01:02.500 --> 01:03.750 align:start\nHi", "a.vtt", 250))
        val ass = "[Events]\nDialogue: 0,0:00:01.50,0:00:03.00,Default,,0,0,0,,Hello 0:00:09.99\nComment: 0,0:00:01.00,0:00:02.00"
        assertEquals("[Events]\nDialogue: 0,0:00:02.00,0:00:03.50,Default,,0,0,0,,Hello 0:00:10.49\nComment: 0,0:00:01.00,0:00:02.00",
            SubtitleShift.shift(ass, "a.ass", 500))
    }
}
