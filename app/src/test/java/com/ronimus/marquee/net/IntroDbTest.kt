package com.ronimus.marquee.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

// Lives outside data/ because it needs kotlinx-serialization, which the local test shim doesn't have; CI runs it.

class IntroDbTest {
    @Test fun parsesSegmentsAndDropsUntimedOnes() {
        val s = IntroDb.parse("""{"imdb_id":"tt0944947","season":1,"episode":1,
            "intro":{"start_sec":2.5,"end_sec":58.0,"start_ms":2500,"end_ms":58000,"confidence":0.9,"submission_count":5},
            "recap":null,"outro":{"start_ms":3300000,"end_ms":3420000},"no_recap":true,"extra":[1,2]}""")
        assertEquals(IntroDb.Range(2500, 58000), s.intro)
        assertNull(s.recap)
        assertEquals(IntroDb.Range(3300000, 3420000), s.outro)
    }

    @Test fun secondsOnlyAndMissingStart() {
        val s = IntroDb.parse("""{"intro":{"start_sec":null,"end_sec":90},"recap":{"start_ms":5000,"end_ms":1000}}""")
        assertEquals(IntroDb.Range(0, 90000), s.intro)
        assertNull(s.recap)
        org.junit.Assert.assertTrue(IntroDb.parse("{}").isEmpty)
    }
}
