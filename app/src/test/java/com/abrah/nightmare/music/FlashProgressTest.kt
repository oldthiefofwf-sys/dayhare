package com.abrah.nightmare.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** ⭐ One bar for a song, whatever order the engine works in. */
class FlashProgressTest {
    private fun notes(from: Int, to: Int, of: Int) = (from + 25..to step 25).map { "[ace_music.progress] music $it/$of" }
    private fun part(steps: Int) = (1..steps).map { "[ace_music.progress] dit $it/$steps" } + "[ace_music.placement] decoder (128 frames): 76 nodes, 75 on HTP0" + "[ace_music.memory] window decoded: VmRSS 270 MB"

    private fun run(seconds: Int, lines: List<String>, steps: Int = 15) = FlashProgress(seconds, steps).let { p -> lines.map { p.on(it); p.done } }

    /** What the phone's log of a 90 s song shows: 2250 notes, then four times the 15 steps. */
    @Test fun ninetySecondsFillOneBar() {
        val said = run(90, notes(0, 2250, 2250) + List(4) { part(15) }.flatten())
        assertEquals("never back", said.sorted(), said)
        assertEquals("not full before the engine is through", 89, said.last())
        // The notes were 100 s of it and the sound 172 s.
        assertTrue("${said[89]}", said[89] in 28..40)
        assertTrue("no jump: $said", said.zipWithNext().all { (a, b) -> b - a <= 11 })
    }

    @Test fun threeMinutesAreNineParts() {
        val said = run(180, notes(0, 4500, 4500) + List(9) { part(15) }.flatten())
        assertEquals(said.sorted(), said)
        assertEquals(179, said.last())
        assertTrue("the last part still moves it", said[said.size - 18] in 165..178)
    }

    /** The engine can also make a part as soon as its notes are there. */
    @Test fun notesAndSoundInTurns() {
        val said = run(60, notes(0, 768, 1500) + part(15) + notes(768, 1280, 1500) + part(15) + notes(1280, 1500, 1500) + part(15))
        assertEquals(said.sorted(), said)
        assertTrue("$said", said.last() >= 58)
    }

    @Test fun aShortSongAndOneStep() {
        assertEquals(9, run(10, notes(0, 250, 250) + part(15)).last())
        assertEquals("a step like the last one is the next part's", 59, run(60, notes(0, 1500, 1500) + List(3) { part(1) }.flatten(), steps = 1).last())
        assertTrue("more than was thought is no crash", run(10, notes(0, 250, 250) + part(15) + part(15)).last() == 9)
    }

    /** ⚠ Its planner stopped on the NPU and begins again on the CPU: the bar waits, and then goes on. */
    @Test fun aSecondTryDoesNotGoBack() {
        val said = run(30, notes(0, 500, 750) + "[ace_music.memory] prepared: VmRSS 191 MB" + notes(0, 750, 750) + part(15))
        assertEquals(said.sorted(), said)
        assertEquals(29, said.last())
    }
}
