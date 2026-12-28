package com.abrah.nightmare.api.comfy

import org.junit.Assert.assertEquals
import org.junit.Test

/** ⭐ The list of installed models is looked up once for the questions of one request, and again after a moment ([Lately]). */
class LatelyTest {
    @Test
    fun oneLookServesTheQuestionsThatFollowItAndNoLonger() {
        var now = 0L
        var looks = 0
        // ⚠ The look itself takes time: what it found is as old as its end, or a slow look would be over the moment it is done.
        val l = Lately(2_000, { now }) { looks++; now += 3_000; "look $looks" }
        assertEquals("look 1", l.get())
        now += 1_999
        assertEquals("look 1", l.get())
        assertEquals(1, looks)
        now += 1
        assertEquals("look 2", l.get())
    }
}
