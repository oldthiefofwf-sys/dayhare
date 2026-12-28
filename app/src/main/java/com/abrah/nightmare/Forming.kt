package com.abrah.nightmare

import android.graphics.Bitmap
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * ⭐⭐ A picture coming out of the noise, step by step, as ComfyUI's sampler shows it.
 *
 * The engine sends, for every step of a DiT, its estimate of the FINISHED picture ([Backend], a cheap projection of the latent):
 * blurry at first, sharper each step, and never noisy, because the noise is what the estimate leaves out. What the sampler
 * really holds at that moment is that estimate with noise still over it: `(1 - s) x estimate + s x noise`, s running from 1 to
 * 0. This puts the noise back, the same grain all the way through, so the picture is seen to clear.
 *
 * ⚠ Only for the eye: nothing here reaches a render, a result or a file, and the last frame is the engine's own.
 * ⚠ Pure but for [Bitmap]; not on the main thread (about 5 ms a frame).
 */
internal class Forming(width: Int, height: Int, seed: Long) {
    private val k = LONG_SIDE.toDouble() / max(width, height).coerceAtLeast(1)
    val w = (width * k).roundToInt().coerceAtLeast(1)
    val h = (height * k).roundToInt().coerceAtLeast(1)
    private val grain = grain(w, h, seed)

    /** What there is at [sigma] (1 = nothing but noise) of [estimate]; null while the engine has sent none. */
    fun frame(estimate: Bitmap?, sigma: Float): Bitmap {
        val px = IntArray(w * h)
        val base = estimate?.let {
            // ⚠ Smoothly: the projection is an eighth of the picture's size, and its own pixels would show as squares.
            val big = if (it.width == w && it.height == h) it else Bitmap.createScaledBitmap(it, w, h, true)
            big.getPixels(px, 0, w, 0, 0, w, h)
            if (big !== it) big.recycle()
            true
        } ?: false
        mix(px, grain, if (base) sigma.coerceIn(0f, 1f) else 1f)
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    companion object {
        /** Large enough for its grain to read as noise on a phone, small enough to cost nothing. */
        const val LONG_SIDE = 384

        /**
         * ⭐ How much noise is left after [step] of [steps], in a pass that redraws [denoise] of a picture (1 for a new one): a
         * second pass starts from a picture, so it never goes back to bare noise.
         */
        fun sigma(step: Int, steps: Int, denoise: Double = 1.0): Float =
            if (steps <= 0) denoise.toFloat() else (denoise * (1.0 - step.coerceIn(0, steps).toDouble() / steps)).toFloat()

        /** Three signed bytes a pixel, bell-shaped round 0. */
        private fun grain(w: Int, h: Int, seed: Long): IntArray {
            var s = seed * 0x5DEECE66DL + 0x2545F4914F6CDD1DL
            if (s == 0L) s = 1L
            fun next(): Int { s = s xor (s shl 13); s = s xor (s ushr 7); s = s xor (s shl 17); return (s ushr 24).toInt() }
            // ⚠ The sum of four even throws: near enough to a bell curve, and no logarithm for half a million values.
            fun bell(): Int { val r = next(); return ((r and 0xFF) + (r ushr 8 and 0xFF) + (r ushr 16 and 0xFF) + (r ushr 24 and 0xFF) - 510) * 2 / 5 }
            return IntArray(w * h) {
                val r = bell().coerceIn(-127, 127); val g = bell().coerceIn(-127, 127); val b = bell().coerceIn(-127, 127)
                ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
            }
        }

        /** ⚠ Pure: [px] with [sigma] of [grain] over it, in place. */
        internal fun mix(px: IntArray, grain: IntArray, sigma: Float) {
            val s = (sigma * 256).roundToInt().coerceIn(0, 256)
            if (s == 0) { for (i in px.indices) px[i] = px[i] or OPAQUE; return }
            val keep = 256 - s
            for (i in px.indices) {
                val p = px[i]
                val n = grain[i]
                val r = ((p ushr 16 and 0xFF) * keep + (128 + (n shr 16).toByte()) * s) shr 8
                val g = ((p ushr 8 and 0xFF) * keep + (128 + (n shr 8).toByte()) * s) shr 8
                val b = ((p and 0xFF) * keep + (128 + n.toByte()) * s) shr 8
                px[i] = OPAQUE or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)
            }
        }
        private const val OPAQUE = 0xFF shl 24

        /** ⭐ A test from the shell only ([HarnessViewModel.runOp]): the frames of the next runs, as they were shown. */
        @Volatile private var framesIn: java.io.File? = null
        private var kept = 0
        internal fun keepFrames(context: android.content.Context) {
            framesIn = context.getExternalFilesDir("frames")?.also { d -> d.listFiles()?.forEach { it.delete() } }
            kept = 0
        }

        internal suspend fun keep(b: Bitmap) {
            val dir = framesIn ?: return
            val n = kept++
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { java.io.File(dir, "%03d_%d.jpg".format(java.util.Locale.ROOT, n, android.os.SystemClock.elapsedRealtime())).outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) } }
            }
        }

        /** ⭐ Whether [spec]'s engine sends its estimates now. ⚠ Without them there is nothing to clear up to, so no noise is drawn. */
        fun shows(spec: ModelSpec?): Boolean = spec?.isDit == true && Prefs.ditLivePreview && !Prefs.contentFilter
    }
}

/**
 * ⭐ One run's [Forming], fed from the run's own events in any order: the first step draws the bare noise, each estimate the
 * picture under what noise is left. [shown] gets the frames on the caller's thread of choice, the newest only.
 */
internal class FormingRun(
    /** The picture's size or shape; null takes the first estimate's. */
    private val size: Pair<Int, Int>?, private val seed: Long, private val scope: kotlinx.coroutines.CoroutineScope,
    private val shown: (Bitmap) -> Unit,
) {
    private var made: Forming? = null
    private var estimate: Bitmap? = null
    private var job: kotlinx.coroutines.Job? = null
    private var waiting: (() -> Bitmap)? = null
    private var over = false

    /** Before the first estimate: what the sampler starts from, bare noise, or for a second pass the picture it was handed. */
    fun begin(denoise: Double = 1.0) { if (size != null) draw(null, denoise.toFloat()) }

    fun estimate(bytes: ByteArray, step: Int, steps: Int, denoise: Double = 1.0) = draw(bytes, Forming.sigma(step, steps, denoise))

    /** ⚠ Main thread. A frame still being drawn when a newer one is asked for is shown; those between are not drawn at all. */
    private fun draw(bytes: ByteArray?, sigma: Float) {
        if (over) return
        waiting = {
            bytes?.let { b -> android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size) }?.let { estimate = it }
            val (w, h) = size ?: estimate!!.let { it.width to it.height }
            (made ?: Forming(w, h, seed).also { made = it }).frame(estimate, sigma)
        }
        if (job?.isActive == true) return
        job = scope.launchDrawing()
    }

    private fun kotlinx.coroutines.CoroutineScope.launchDrawing() = launch(kotlinx.coroutines.Dispatchers.Main) {
        while (!over) {
            val next = waiting ?: break
            waiting = null
            val b = runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { next() } }.getOrNull() ?: continue
            if (!over) { shown(b); Forming.keep(b) }
        }
    }

    /** The run is over: what is still being drawn is not shown over its picture. */
    fun end() { over = true; waiting = null; job?.cancel() }
}

/**
 * ⭐ The size of the picture the sampler [nodeId] makes, or one of its shape: its own knobs, or those of the latent it is given.
 * Null when they are wired in from somewhere or a photo decides.
 */
internal fun latentSize(graph: Graph, nodeId: String): Pair<Int, Int>? {
    var at = graph.byId[nodeId]
    repeat(8) {
        val n = at ?: return null
        val w = n.params["width"]?.toIntOrNull()
        val h = n.params["height"]?.toIntOrNull()
        if (w != null && h != null && w > 0 && h > 0) return w to h
        at = listOf("latent_image", "samples", "latent").firstNotNullOfOrNull { n.inputs[it] }?.let { graph.byId[it.node] }
    }
    return null
}

/** ⭐ How much of a picture the sampler [nodeId] draws over: 1 when it starts from nothing. */
internal fun redrawn(graph: Graph, nodeId: String): Double {
    val n = graph.byId[nodeId] ?: return 1.0
    val from = listOf("latent_image", "image").firstNotNullOfOrNull { n.inputs[it] }?.let { graph.byId[it.node] } ?: return 1.0
    if (from.type.contains("Empty") && from.type.contains("Latent")) return 1.0
    return n.params["denoise"]?.toDoubleOrNull()?.coerceIn(0.01, 1.0) ?: 1.0
}
