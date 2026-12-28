package com.abrah.nightmare.create

import com.abrah.nightmare.ModelSpec

/**
 * ⭐ What a model's pictures took on this phone, taken apart so that another form's time can be told from them: a step's, by its
 * megapixels and guidance passes, and what lies around the steps (reading the prompt, the decode).
 *
 * ⚠ Hires. fix's second pass is kept by itself: a step there costs far more a megapixel. One number for both told a plain picture
 * of 3 minutes as 6 (the phone, 2026-12-27).
 */
internal data class Pace(
    /** Ms a step, megapixel and guidance pass; 0 when not measured. */
    val step: Double = 0.0,
    /** Ms of a pass that are not its steps. */
    val around: Double = 0.0,
    val secondStep: Double = 0.0,
    val secondAround: Double = 0.0,
) {
    /** Ms the form's first pass takes; null when nothing was measured. */
    fun first(f: CreateForm, s: ModelSpec): Double? = if (step <= 0) null else f.steps * step * load(f.width, f.height, f, s) + around

    /** Ms its second pass takes, 0 without one. A second pass never run is told from the first, by the pixels' power of 1.5. */
    fun second(f: CreateForm, s: ModelSpec): Double {
        val size = (if (f.hires) CreateForm.hiresSize(f, s) else null) ?: return 0.0
        val grown = Math.sqrt(size.width.toDouble() * size.height / (f.width.toDouble() * f.height)).coerceAtLeast(1.0)
        val each = if (secondStep > 0) secondStep else step * grown
        return f.passSteps * each * load(size.width, size.height, f, s) + if (secondStep > 0) secondAround else around * grown * grown
    }

    /** With a picture's own times in it, half and half with the ones before it: the first after a model is loaded takes longer. */
    fun with(f: CreateForm, s: ModelSpec, first: Pass?, second: Pass?): Pace {
        var p = this
        first?.of(load(f.width, f.height, f, s), f.steps)?.let { (each, rest) -> p = p.copy(step = half(p.step, each), around = if (p.step > 0) half(p.around, rest) else rest) }
        CreateForm.hiresSize(f, s)?.let { size -> second?.of(load(size.width, size.height, f, s), f.passSteps) }
            ?.let { (each, rest) -> p = p.copy(secondStep = half(p.secondStep, each), secondAround = if (p.secondStep > 0) half(p.secondAround, rest) else rest) }
        return p
    }

    override fun toString() = listOf(step, around, secondStep, secondAround).joinToString(",")

    /** One pass, its steps timed as they land. ⚠ The time to the first is not a step's: the prompt is read in it. */
    class Pass(private val from: Long) {
        private var first: Pair<Int, Long>? = null
        private var last: Pair<Int, Long>? = null
        private var end = 0L

        /** [step] of [asked] is done. The same one comes several times, and a DiT's count has one more, for its decode. */
        fun step(step: Int, asked: Int, clock: Long) {
            if (step !in 1..asked) return
            if (first == null) first = step to clock
            if (step > (last?.first ?: 0)) last = step to clock
        }

        fun end(clock: Long): Pass { if (end == 0L) end = clock; return this }

        /** Ms a step at [load], and the rest; null when fewer than two steps were seen. */
        internal fun of(load: Double, steps: Int): Pair<Double, Double>? {
            val (a, at) = first ?: return null
            val (b, bt) = last ?: return null
            if (b <= a || end <= 0L || load <= 0) return null
            val each = (bt - at).toDouble() / (b - a)
            return each / load to (end - from - each * steps).coerceAtLeast(0.0)
        }
    }

    companion object {
        private fun half(old: Double, new: Double) = if (old > 0) (old + new) / 2 else new

        private fun load(w: Int, h: Int, f: CreateForm, s: ModelSpec) = w.toDouble() * h / 1e6 * if (s.cfg > 1.0 && f.cfg > 1.0) 2 else 1

        fun parse(v: String?): Pace? = v?.split(',')?.mapNotNull { it.toDoubleOrNull()?.takeIf { d -> d.isFinite() && d >= 0 } }
            ?.takeIf { it.size == 4 }?.let { Pace(it[0], it[1], it[2], it[3]) }
    }
}
