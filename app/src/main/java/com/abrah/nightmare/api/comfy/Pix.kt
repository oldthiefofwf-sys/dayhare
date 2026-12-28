package com.abrah.nightmare.api.comfy

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * ⭐ A picture as the ComfyUI layer works on it: plain ARGB pixels and no Android type, so every node that only moves
 * pixels runs, and is tested, on the JVM. [alpha] says whether the alpha byte means anything (an RGBA picture).
 */
class Pix(val w: Int, val h: Int, val argb: IntArray, val alpha: Boolean = false) {
    init { require(argb.size == w * h) { "$w x $h pixels, ${argb.size} given" } }
}

/** ⭐ A mask: 0 = keep, 1 = the marked area, one float a pixel. */
class Mat(val w: Int, val h: Int, val v: FloatArray) {
    init { require(v.size == w * h) { "$w x $h values, ${v.size} given" } }
}

/** The resampling methods the scaling nodes name. "ravu" and "bislerp" are answered with the nearest one here ([of]). */
enum class Scale(val id: String) {
    NEAREST("nearest-exact"), BILINEAR("bilinear"), AREA("area"), BICUBIC("bicubic"), LANCZOS("lanczos");

    companion object {
        val IDS = entries.map { it.id }
        fun of(id: String): Scale? = entries.firstOrNull { it.id == id }
    }
}

/** ⭐ The pixel work of the image and mask nodes. ⚠ Pure: nothing here knows about Android or the engine. */
internal object Pixels {

    // ---- resampling ------------------------------------------------------------------------------------------------

    /** For each of [m] outputs over [n] inputs: the first input read and the weights from there on. */
    private class Taps(val start: IntArray, val weights: Array<FloatArray>)

    private fun taps(n: Int, m: Int, how: Scale): Taps {
        val ratio = n.toDouble() / m
        val start = IntArray(m)
        val weights = Array(m) { i ->
            when (how) {
                Scale.NEAREST -> { start[i] = floor((i + 0.5) * ratio).toInt().coerceIn(0, n - 1); floatArrayOf(1f) }
                Scale.AREA -> {
                    val lo = i * ratio
                    val hi = (i + 1) * ratio
                    val a = floor(lo).toInt().coerceIn(0, n - 1)
                    val b = (ceil(hi).toInt() - 1).coerceIn(a, n - 1)
                    start[i] = a
                    normal(FloatArray(b - a + 1) { k -> (min(hi, a + k + 1.0) - max(lo, (a + k).toDouble())).toFloat().coerceAtLeast(0f) })
                }
                else -> {
                    val radius = when (how) { Scale.BILINEAR -> 1.0; Scale.BICUBIC -> 2.0; else -> 3.0 }
                    val stretch = max(1.0, ratio)
                    val centre = (i + 0.5) * ratio - 0.5
                    val a = ceil(centre - radius * stretch).toInt()
                    val b = floor(centre + radius * stretch).toInt()
                    val lo = a.coerceIn(0, n - 1)
                    val hi = b.coerceIn(lo, n - 1)
                    val out = FloatArray(hi - lo + 1)
                    // A tap past the edge counts on the edge pixel, so an edge is not darkened.
                    for (k in a..b) out[k.coerceIn(lo, hi) - lo] += kernel(how, (k - centre) / stretch).toFloat()
                    start[i] = lo
                    normal(out)
                }
            }
        }
        return Taps(start, weights)
    }

    private fun normal(w: FloatArray): FloatArray {
        val s = w.sum()
        if (abs(s) < 1e-8f) { w[w.size / 2] = 1f; return w }
        for (i in w.indices) w[i] /= s
        return w
    }

    private fun kernel(how: Scale, x0: Double): Double {
        val x = abs(x0)
        return when (how) {
            Scale.BILINEAR -> if (x < 1) 1 - x else 0.0
            Scale.BICUBIC -> { // Catmull-Rom family, a = -0.75
                val a = -0.75
                when {
                    x < 1 -> (a + 2) * x * x * x - (a + 3) * x * x + 1
                    x < 2 -> a * x * x * x - 5 * a * x * x + 8 * a * x - 4 * a
                    else -> 0.0
                }
            }
            else -> if (x < 1e-9) 1.0 else if (x >= 3) 0.0 else 3 * sin(PI * x) * sin(PI * x / 3) / (PI * PI * x * x)
        }
    }

    private inline fun plane(w: Int, h: Int, tw: Int, th: Int, tx: Taps, ty: Taps, read: (Int) -> Float, write: (Int, Float) -> Unit) {
        val mid = FloatArray(tw * h)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until tw) {
                val ws = tx.weights[x]
                var s = 0f
                val at = row + tx.start[x]
                for (k in ws.indices) s += ws[k] * read(at + k)
                mid[y * tw + x] = s
            }
        }
        for (y in 0 until th) {
            val ws = ty.weights[y]
            val at = ty.start[y]
            for (x in 0 until tw) {
                var s = 0f
                for (k in ws.indices) s += ws[k] * mid[(at + k) * tw + x]
                write(y * tw + x, s)
            }
        }
    }

    fun resize(p: Pix, tw: Int, th: Int, how: Scale = Scale.AREA): Pix {
        if (tw == p.w && th == p.h) return p
        val tx = taps(p.w, tw, how)
        val ty = taps(p.h, th, how)
        val out = IntArray(tw * th) { if (p.alpha) 0 else OPAQUE }
        for (shift in if (p.alpha) intArrayOf(0, 8, 16, 24) else intArrayOf(0, 8, 16)) {
            plane(p.w, p.h, tw, th, tx, ty, { ((p.argb[it] ushr shift) and 0xFF).toFloat() }, { i, v ->
                out[i] = out[i] or (v.roundToInt().coerceIn(0, 255) shl shift)
            })
        }
        return Pix(tw, th, out, p.alpha)
    }

    fun resize(m: Mat, tw: Int, th: Int, how: Scale = Scale.BILINEAR): Mat {
        if (tw == m.w && th == m.h) return m
        val out = FloatArray(tw * th)
        plane(m.w, m.h, tw, th, taps(m.w, tw, how), taps(m.h, th, how), { m.v[it] }, { i, v -> out[i] = v.coerceIn(0f, 1f) })
        return Mat(tw, th, out)
    }

    /** What "center" cuts away before a resize to [tw] x [th]: the part of [w] x [h] that has the target's shape. */
    fun centre(w: Int, h: Int, tw: Int, th: Int): IntArray {
        val have = w.toDouble() / h
        val want = tw.toDouble() / th
        val x = if (have > want) ((w - w * (want / have)) / 2).roundToInt() else 0
        val y = if (have < want) ((h - h * (have / want)) / 2).roundToInt() else 0
        return intArrayOf(x, y, max(1, w - 2 * x), max(1, h - 2 * y))
    }

    fun fit(p: Pix, tw: Int, th: Int, how: Scale, crop: Boolean): Pix =
        if (!crop) resize(p, tw, th, how) else centre(p.w, p.h, tw, th).let { (x, y, w, h) -> resize(crop(p, x, y, w, h), tw, th, how) }

    fun fit(m: Mat, tw: Int, th: Int, how: Scale, crop: Boolean): Mat =
        if (!crop) resize(m, tw, th, how) else centre(m.w, m.h, tw, th).let { (x, y, w, h) -> resize(crop(m, x, y, w, h), tw, th, how) }

    // ---- pictures --------------------------------------------------------------------------------------------------

    const val OPAQUE = 0xFF shl 24

    fun solid(w: Int, h: Int, rgb: Int) = Pix(w, h, IntArray(w * h) { OPAQUE or (rgb and 0xFFFFFF) })

    fun crop(p: Pix, x: Int, y: Int, w: Int, h: Int): Pix {
        if (x == 0 && y == 0 && w == p.w && h == p.h) return p
        val out = IntArray(w * h)
        for (r in 0 until h) System.arraycopy(p.argb, (y + r) * p.w + x, out, r * w, w)
        return Pix(w, h, out, p.alpha)
    }

    fun crop(m: Mat, x: Int, y: Int, w: Int, h: Int): Mat {
        if (x == 0 && y == 0 && w == m.w && h == m.h) return m
        val out = FloatArray(w * h)
        for (r in 0 until h) System.arraycopy(m.v, (y + r) * m.w + x, out, r * w, w)
        return Mat(w, h, out)
    }

    /** [p] on a [w] x [h] canvas at ([x], [y]); what it does not cover is [rgb], or its own nearest edge pixel when that is null. */
    fun pad(p: Pix, w: Int, h: Int, x: Int, y: Int, rgb: Int? = null): Pix {
        val out = IntArray(w * h)
        for (r in 0 until h) for (c in 0 until w) {
            val sx = c - x
            val sy = r - y
            out[r * w + c] = if (sx in 0 until p.w && sy in 0 until p.h) p.argb[sy * p.w + sx]
                else if (rgb != null) OPAQUE or (rgb and 0xFFFFFF)
                else p.argb[sy.coerceIn(0, p.h - 1) * p.w + sx.coerceIn(0, p.w - 1)]
        }
        return Pix(w, h, out, p.alpha)
    }

    fun pad(m: Mat, w: Int, h: Int, x: Int, y: Int, value: Float = 0f): Mat {
        val out = FloatArray(w * h) { value }
        for (r in 0 until m.h) for (c in 0 until m.w) {
            val dx = c + x
            val dy = r + y
            if (dx in 0 until w && dy in 0 until h) out[dy * w + dx] = m.v[r * m.w + c]
        }
        return Mat(w, h, out)
    }

    inline fun map(p: Pix, alpha: Boolean = p.alpha, f: (Int) -> Int) = Pix(p.w, p.h, IntArray(p.argb.size) { f(p.argb[it]) }, alpha)

    fun invert(p: Pix) = map(p) { it xor 0x00FFFFFF }

    fun opaque(p: Pix) = if (!p.alpha) p else map(p, alpha = false) { it or OPAQUE }

    fun grey(m: Mat) = Pix(m.w, m.h, IntArray(m.v.size) { i ->
        val g = (m.v[i] * 255f).roundToInt().coerceIn(0, 255)
        OPAQUE or (g shl 16) or (g shl 8) or g
    })

    /** One channel as a mask; [shift] is its place in ARGB. A picture with no alpha reads as fully opaque. */
    fun channel(p: Pix, shift: Int) = Mat(p.w, p.h, FloatArray(p.argb.size) { i ->
        if (shift == 24 && !p.alpha) 1f else ((p.argb[i] ushr shift) and 0xFF) / 255f
    })

    fun withAlpha(p: Pix, alpha: Mat): Pix {
        val a = resize(alpha, p.w, p.h)
        return Pix(p.w, p.h, IntArray(p.argb.size) { i ->
            (p.argb[i] and 0xFFFFFF) or ((a.v[i] * 255f).roundToInt().coerceIn(0, 255) shl 24)
        }, alpha = true)
    }

    private inline fun mix(a: Int, b: Int, f: (Int, Int) -> Float): Int {
        var out = 0
        for (s in intArrayOf(0, 8, 16)) out = out or (f((a ushr s) and 0xFF, (b ushr s) and 0xFF).roundToInt().coerceIn(0, 255) shl s)
        return out
    }

    /** [src] over [dst] at ([x], [y]), by [mask] (the source's size) when there is one. */
    fun over(dst: Pix, src: Pix, x: Int, y: Int, mask: Mat?): Pix {
        val m = mask?.let { resize(it, src.w, src.h) }
        val out = dst.argb.copyOf()
        for (r in 0 until src.h) {
            val dy = r + y
            if (dy !in 0 until dst.h) continue
            for (c in 0 until src.w) {
                val dx = c + x
                if (dx !in 0 until dst.w) continue
                val i = dy * dst.w + dx
                val s = src.argb[r * src.w + c]
                val k = m?.v?.get(r * src.w + c) ?: 1f
                out[i] = (out[i] and OPAQUE) or if (k >= 1f) s and 0xFFFFFF else if (k <= 0f) out[i] and 0xFFFFFF
                    else mix(out[i], s) { a, b -> a + (b - a) * k }
            }
        }
        return Pix(dst.w, dst.h, out, dst.alpha)
    }

    fun flip(p: Pix, vertical: Boolean) = Pix(p.w, p.h, IntArray(p.argb.size) { i ->
        val x = i % p.w
        val y = i / p.w
        if (vertical) p.argb[(p.h - 1 - y) * p.w + x] else p.argb[y * p.w + p.w - 1 - x]
    }, p.alpha)

    /** Quarter turns clockwise. */
    fun turn(p: Pix, quarters: Int): Pix {
        var out = p
        repeat(((quarters % 4) + 4) % 4) {
            val s = out
            out = Pix(s.h, s.w, IntArray(s.argb.size) { i ->
                val x = i % s.h
                val y = i / s.h
                s.argb[(s.h - 1 - x) * s.w + y]
            }, s.alpha)
        }
        return out
    }

    private fun gauss(radius: Int, sigma: Double): FloatArray {
        val k = FloatArray(2 * radius + 1) { i -> kotlin.math.exp(-0.5 * ((i - radius) / sigma).let { it * it }).toFloat() }
        val s = k.sum()
        for (i in k.indices) k[i] /= s
        return k
    }

    private inline fun blurPlane(w: Int, h: Int, k: FloatArray, read: (Int) -> Float): FloatArray {
        val r = k.size / 2
        val mid = FloatArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var s = 0f
            for (i in k.indices) s += k[i] * read(y * w + (x + i - r).coerceIn(0, w - 1))
            mid[y * w + x] = s
        }
        val out = FloatArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var s = 0f
            for (i in k.indices) s += k[i] * mid[(y + i - r).coerceIn(0, h - 1) * w + x]
            out[y * w + x] = s
        }
        return out
    }

    fun blur(m: Mat, radius: Int, sigma: Double) = Mat(m.w, m.h, blurPlane(m.w, m.h, gauss(radius, sigma)) { m.v[it] })

    /** Gaussian blur; with [sharpen] above 0 the picture pushed away from its blur instead. */
    fun blur(p: Pix, radius: Int, sigma: Double, sharpen: Double = 0.0): Pix {
        val k = gauss(radius, sigma)
        val out = IntArray(p.argb.size) { p.argb[it] and OPAQUE }
        for (shift in intArrayOf(0, 8, 16)) {
            val b = blurPlane(p.w, p.h, k) { ((p.argb[it] ushr shift) and 0xFF).toFloat() }
            for (i in b.indices) {
                val own = (p.argb[i] ushr shift) and 0xFF
                val v = if (sharpen > 0) own + (own - b[i]) * sharpen.toFloat() else b[i]
                out[i] = out[i] or (v.roundToInt().coerceIn(0, 255) shl shift)
            }
        }
        return Pix(p.w, p.h, out, p.alpha)
    }

    /** The blend modes of `ImageBlend`, on 0..1 values. */
    fun blend(a: Pix, b0: Pix, factor: Double, mode: String): Pix {
        val b = if (b0.w == a.w && b0.h == a.h) b0 else fit(b0, a.w, a.h, Scale.BICUBIC, crop = true)
        val k = factor.toFloat()
        return Pix(a.w, a.h, IntArray(a.argb.size) { i ->
            (a.argb[i] and OPAQUE) or mix(a.argb[i], b.argb[i]) { x, y ->
                val p = x / 255f
                val q = y / 255f
                val r = when (mode) {
                    "multiply" -> p * q
                    "screen" -> 1 - (1 - p) * (1 - q)
                    "overlay" -> if (p <= 0.5f) 2 * p * q else 1 - 2 * (1 - p) * (1 - q)
                    "soft_light" -> if (q <= 0.5f) p - (1 - 2 * q) * p * (1 - p)
                        else p + (2 * q - 1) * ((if (p <= 0.25f) ((16 * p - 12) * p + 4) * p else sqrt(p)) - p)
                    "difference" -> p - q
                    else -> q
                }
                (p * (1 - k) + r * k) * 255f
            }
        }, a.alpha)
    }

    /** The picture's edges, white on black. [low] and [high] are 0..1. */
    fun edges(p: Pix, low: Double, high: Double): Pix {
        val e = com.abrah.nightmare.Canny.edges(com.abrah.nightmare.Canny.gray(p.argb), p.w, p.h, (low * 255).toFloat(), (high * 255).toFloat())
        return Pix(p.w, p.h, IntArray(e.size) { if (e[it].toInt() != 0) -1 else OPAQUE })
    }

    /**
     * Does [p] already look like an edge map (black, with little that is white and almost nothing between)? A photo wired straight
     * into a canny ControlNet does not.
     */
    fun looksLikeEdges(p: Pix): Boolean {
        val step = max(1, p.argb.size / 40_000)
        var ends = 0
        var bright = 0
        var n = 0
        for (i in p.argb.indices step step) {
            val c = p.argb[i]
            val l = (((c shr 16) and 0xFF) * 299 + ((c shr 8) and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
            n++
            if (l < 40 || l > 215) ends++
            if (l > 127) bright++
        }
        return ends >= n * 0.9 && bright < n * 0.45
    }

    // ---- masks -----------------------------------------------------------------------------------------------------

    fun full(w: Int, h: Int, v: Float) = Mat(w, h, FloatArray(w * h) { v })

    inline fun map(m: Mat, f: (Float) -> Float) = Mat(m.w, m.h, FloatArray(m.v.size) { f(m.v[it]) })

    fun invert(m: Mat) = map(m) { 1f - it }

    /** [m] grown by [by] pixels (shrunk when negative): a square a step, or a cross when [tapered]. */
    fun grow(m: Mat, by: Int, tapered: Boolean): Mat {
        if (by == 0) return m
        val up = by > 0
        val w = m.w
        val h = m.h
        var a = m.v
        var b = FloatArray(a.size)
        fun better(x: Float, y: Float) = if (up) max(x, y) else min(x, y)
        for (step in 0 until abs(by)) {
            var changed = false
            for (y in 0 until h) for (x in 0 until w) {
                val i = y * w + x
                var v = a[i]
                if (x > 0) v = better(v, a[i - 1])
                if (x < w - 1) v = better(v, a[i + 1])
                if (y > 0) v = better(v, a[i - w])
                if (y < h - 1) v = better(v, a[i + w])
                if (!tapered) {
                    if (x > 0 && y > 0) v = better(v, a[i - w - 1])
                    if (x < w - 1 && y > 0) v = better(v, a[i - w + 1])
                    if (x > 0 && y < h - 1) v = better(v, a[i + w - 1])
                    if (x < w - 1 && y < h - 1) v = better(v, a[i + w + 1])
                }
                b[i] = v
                if (v != a[i]) changed = true
            }
            val t = if (a === m.v) FloatArray(a.size) else a
            a = b
            b = t
            if (!changed) break
        }
        return Mat(w, h, a)
    }

    /** Fades the four edges of [m] to 0 over the pixels named. */
    fun feather(m: Mat, left: Int, top: Int, right: Int, bottom: Int): Mat {
        val out = m.v.copyOf()
        for (y in 0 until m.h) for (x in 0 until m.w) {
            var k = 1f
            if (x < left) k *= (x + 1f) / left
            if (m.w - 1 - x < right) k *= (m.w - x).toFloat() / right
            if (y < top) k *= (y + 1f) / top
            if (m.h - 1 - y < bottom) k *= (m.h - y).toFloat() / bottom
            out[y * m.w + x] *= k
        }
        return Mat(m.w, m.h, out)
    }

    fun combine(dst: Mat, src: Mat, x: Int, y: Int, how: String): Mat {
        val out = dst.v.copyOf()
        for (r in 0 until src.h) for (c in 0 until src.w) {
            val dx = c + x
            val dy = r + y
            if (dx !in 0 until dst.w || dy !in 0 until dst.h) continue
            val i = dy * dst.w + dx
            val a = out[i]
            val b = src.v[r * src.w + c]
            val p = a >= 0.5f
            val q = b >= 0.5f
            out[i] = when (how) {
                "multiply" -> a * b
                "add" -> a + b
                "subtract" -> a - b
                "and" -> if (p && q) 1f else 0f
                "or" -> if (p || q) 1f else 0f
                "xor" -> if (p != q) 1f else 0f
                else -> b
            }.coerceIn(0f, 1f)
        }
        return Mat(dst.w, dst.h, out)
    }

    /**
     * The mask of a picture widened for an outpaint: 1 in the new area, falling to 0 over [feather] pixels into the old one, on the
     * sides that grew. As the node does, no fade when it would meet itself in the middle.
     */
    fun outpaintMask(w: Int, h: Int, left: Int, top: Int, right: Int, bottom: Int, feather: Int): Mat {
        val m = full(w + left + right, h + top + bottom, 1f)
        val fade = feather > 0 && feather * 2 < h && feather * 2 < w
        for (y in 0 until h) for (x in 0 until w) {
            val v = if (!fade) 0f else {
                val d = min(
                    min(if (left > 0) x else w, if (right > 0) w - x else w),
                    min(if (top > 0) y else h, if (bottom > 0) h - y else h),
                )
                if (d >= feather) 0f else ((feather - d).toFloat() / feather).let { it * it }
            }
            m.v[(y + top) * m.w + x + left] = v
        }
        return m
    }

    fun isEmpty(m: Mat, above: Float = 0.02f) = m.v.none { it > above }

    /**
     * ⭐ [made] where [mask] marks anything at all, [original] elsewhere, one fading into the other over the [soft] pixels OUTSIDE the
     * mask. There the two all but agree, as the render kept that part; what it cannot keep is the sharpness, when it was made smaller.
     */
    fun keepOutside(original: Pix, made: Pix, mask: Mat, soft: Int): Pix {
        val hard = map(mask) { if (it > 0.02f) 1f else 0f }
        val faded = blur(grow(hard, soft, false), soft, soft / 2.0)
        return over(original, made, 0, 0, Mat(mask.w, mask.h, FloatArray(mask.v.size) { max(hard.v[it], faded.v[it]) }))
    }
}
