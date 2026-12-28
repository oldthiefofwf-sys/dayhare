package com.abrah.nightmare

import android.graphics.Bitmap
import com.abrah.nightmare.canvas.comfyWorkflow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/** ⭐ The picture coming out of the noise: bare noise first, clearer every step, and the engine's own picture at the last. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FormingTest {
    private val f = Forming(896, 1152, 7)
    private val estimate = Bitmap.createBitmap(56, 72, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF204060.toInt()) }

    /** How far [b] is from the estimate, on average a channel. */
    private fun off(b: Bitmap): Double {
        val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        return px.sumOf { abs((it shr 16 and 0xFF) - 0x20) + abs((it shr 8 and 0xFF) - 0x40) + abs((it and 0xFF) - 0x60) } / (3.0 * px.size)
    }

    @Test
    fun eachStepIsClearerAndTheLastIsTheEnginesOwn() {
        val steps = (0..8).map { off(f.frame(estimate, Forming.sigma(it, 8))) }
        for ((a, b) in steps.zipWithNext()) assertTrue("$steps", b < a)
        assertEquals("nothing of the noise is left", 0.0, steps.last(), 0.5)
        assertTrue("it began as noise: $steps", steps.first() > 40)
    }

    @Test
    fun aFrameHasThePicturesShapeAndTheNoiseIsTheSameAtEveryStep() {
        val a = f.frame(null, 1f)
        assertEquals(384, maxOf(a.width, a.height))
        assertEquals(896.0 / 1152, a.width.toDouble() / a.height, 0.01)
        assertTrue(a.sameAs(Forming(896, 1152, 7).frame(null, 1f)))
        assertTrue("another picture, other noise", !a.sameAs(Forming(896, 1152, 8).frame(null, 1f)))
    }

    @Test
    fun aPassOverAPictureNeverGoesBackToBareNoise() {
        assertEquals(0.45f, Forming.sigma(0, 9, 0.45), 0.001f)
        assertEquals(0f, Forming.sigma(9, 9, 0.45), 0.001f)
        assertEquals("no steps counted yet", 1f, Forming.sigma(0, 0), 0f)
    }

    @Test
    fun aComfySamplerIsAsLargeAsTheLatentItIsGiven() {
        val g = comfyWorkflow().graph
        val sampler = g.nodes.first { it.type.endsWith("KSampler") }
        val latent = g.nodes.first { it.type.endsWith("EmptyLatentImage") }
        assertEquals(latent.params["width"]!!.toInt() to latent.params["height"]!!.toInt(), latentSize(g, sampler.id))
        assertEquals("from nothing", 1.0, redrawn(g, sampler.id), 0.0)
        assertNull(latentSize(g, "nobody"))
    }
}
