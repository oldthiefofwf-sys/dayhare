package com.abrah.nightmare

import com.abrah.nightmare.create.CreateForm
import com.abrah.nightmare.create.Pace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ⭐ How long a Generate is said to take. The times are the phone's own (Xiaomi 15, 2026-12-27). */
class PaceTest {
    private val anima = ModelCatalog.all.first { it.family == Family.ANIMA && it.cfg > 1.0 || it.isDit && it.cfg > 1.0 }
    private val small = CreateForm.start(anima).copy(width = 896, height = 1152, steps = 8, cfg = 1.0, hires = false)

    /** Steps 1 to [steps] landing [each] ms apart, the first after [before], the picture [after] the last. */
    private fun pass(steps: Int, before: Long, each: Long, after: Long, from: Long = 1000L) = Pace.Pass(from).apply {
        // ⚠ The same step comes several times, and the decode's slot after the last.
        for (i in 1..steps) repeat(3) { step(i, steps, from + before + (i - 1) * each + it) }
        step(steps + 1, steps, from + before + (steps - 1) * each + after / 2)
        end(from + before + (steps - 1) * each + after)
    }

    private fun seconds(p: Pace, f: CreateForm) = (p.first(f, anima)!! + p.second(f, anima)) / 1000

    @Test
    fun aPlainPictureIsToldFromAPlainOneWhateverHiresTook() {
        val hires = small.copy(hires = true, hiresScale = 1.5, hiresDenoise = 0.45)
        val seen = Pace().with(hires, anima, pass(8, 8_000, 3_100, 2_500), pass(4, 20_000, 13_500, 6_500))
        // The page said 6 minutes for this one, out of the same Hires. fix run. It takes 3.
        val long = CreateForm.start(anima).copy(width = 1024, height = 1024, steps = 28, cfg = 4.0, hires = false)
        assertEquals(180.0, seconds(seen, long), 25.0)
        assertEquals(32.0, seconds(seen, small), 2.0)
        assertEquals(99.0, seconds(seen, hires), 3.0)
    }

    @Test
    fun aSecondPassNeverRunIsToldFromTheFirst() {
        val seen = Pace().with(small, anima, pass(8, 8_000, 3_100, 2_500), null)
        assertEquals(32.0, seconds(seen, small), 2.0)
        // 102 seconds on the phone.
        assertEquals(95.0, seconds(seen, small.copy(hires = true, hiresScale = 1.5, hiresDenoise = 0.45)), 20.0)
    }

    @Test
    fun whatWasNotMeasuredTeachesNothing() {
        assertNull(Pace().first(small, anima))
        val seen = Pace().with(small, anima, pass(8, 8_000, 3_100, 2_500), null)
        assertEquals("out of the cache", seen, seen.with(small, anima, Pace.Pass(5).end(90), null))
        assertEquals("one step", seen, seen.with(small.copy(steps = 1), anima, pass(1, 8_000, 0, 2_500), null))
        assertEquals("kept as it was", seen, Pace.parse(seen.toString()))
        for (bad in listOf(null, "", "1,2,3", "a,b,c,d", "1,2,3,-4", "NaN,1,1,1")) assertNull(bad, Pace.parse(bad))
    }

    @Test
    fun aSlowFirstRunIsForgottenInAFew() {
        var p = Pace().with(small, anima, pass(8, 40_000, 3_100, 2_500), null)
        repeat(4) { p = p.with(small, anima, pass(8, 5_000, 3_100, 2_500), null) }
        assertTrue("${seconds(p, small)}", seconds(p, small) < 33)
    }
}
