package com.abrah.nightmare.music

/**
 * ⭐ ONE count for a song by ACE-Music V1 Flash, from 0 to its length in seconds. The engine counts what it is at: the notes (4500 for three
 * minutes), then the 15 steps of the sound, over again for each stretch of about 20 s. Told on as they came, a song of three minutes
 * filled its bar ten times (2026-12-31).
 *
 * ⚠ No Android in it, and it never goes back: a song begun again with its planner on the CPU ([MusicNode]) stands still until it is past where it was.
 */
class FlashProgress(/** The song's seconds, which are what is counted. */ val total: Int, private val steps: Int) {
    private val notes = total * NOTES
    /** ⚠ The engine's own cut (audio.cpp, `ace_music/session.cpp`): 768 notes at a time, 256 of them heard before. */
    private val parts = 1 + maxOf(0, notes - PART + FRESH - 1) / FRESH
    private val work = notes + (0 until parts).sumOf(::weight)

    private var written = 0
    private var part = 0
    private var step = 0.0
    private var heard = false

    /** Seconds of the song's work done. ⚠ Under [total] until the engine is through. */
    @Volatile var done = 0
        private set

    /** What the sound of part [i] costs, in notes: a step over a full part takes as long as 35 of them, its decode as 420 (Xiaomi 15, 2026-12-30). */
    private fun weight(i: Int): Double = (minOf(notes, i * FRESH + PART) - i * FRESH) / PART.toDouble() * (steps * STEP + DECODE)

    /** One line of the engine's log. */
    @Synchronized
    fun on(line: String) {
        val t = line.trim()
        val stage = MusicAudio.stageOf(t)
        when {
            t.startsWith("[ace_music.memory] prepared") -> { written = 0; part = 0; step = 0.0; heard = false }
            stage is MusicAudio.Stage.Melody -> written = stage.token
            stage is MusicAudio.Stage.Composing -> {
                val at = stage.step.toDouble() / stage.total.coerceAtLeast(1)
                if (heard || at <= step) { part++; heard = false }
                step = at
            }
            t.startsWith("[ace_music.memory] window decoded") -> { step = 1.0; heard = true }
            else -> return
        }
        val sound = (0 until minOf(part, parts)).sumOf(::weight) + if (part >= parts) 0.0 else
            weight(part) * (step * steps * STEP + if (heard) DECODE else 0.0) / (steps * STEP + DECODE)
        done = maxOf(done, ((written + sound) / work * total).toInt().coerceIn(0, total - 1))
    }

    private companion object {
        const val NOTES = 25
        const val PART = 768
        const val FRESH = 512
        const val STEP = 35.0
        const val DECODE = 420.0
    }
}
