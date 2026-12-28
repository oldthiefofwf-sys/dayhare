package com.abrah.nightmare

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐⭐ [LoraJoin]: what a render adds to a layer has to be the same number for number with the joined file as with the
 * LoRAs one by one. The engine's rule is written out here ([change]): `strength * alpha / rank * up * (down * x)`.
 */
@RunWith(RobolectricTestRunner::class)  // for the real org.json: the SDK jar only has a stub of it
class LoraJoinTest {

    private val dir = File.createTempFile("join", "").apply { delete(); mkdirs() }
    private val cache = File(dir, "cache")

    @After
    fun clean() { dir.deleteRecursively() }

    private class T(val name: String, val dtype: String, val shape: List<Int>, val v: FloatArray)

    private fun le(n: Int) = ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN)

    private fun bytes(t: T): ByteArray = when (t.dtype) {
        "F32" -> le(t.v.size * 4).apply { t.v.forEach { putFloat(it) } }
        "F16" -> le(t.v.size * 2).apply { t.v.forEach { putShort(LoraJoin.half(it)) } }
        else -> le(t.v.size * 2).apply { t.v.forEach { putShort((it.toRawBits() ushr 16).toShort()) } }
    }.array()

    private fun file(name: String, tensors: List<T>): File {
        val f = File(dir, "$name.safetensors")
        val h = JSONObject().put("__metadata__", JSONObject().put("format", "pt"))
        var at = 0L
        val data = tensors.map { bytes(it) }
        tensors.zip(data).forEach { (t, b) ->
            h.put(t.name, JSONObject().put("dtype", t.dtype).put("shape", JSONArray(t.shape)).put("data_offsets", JSONArray().put(at).put(at + b.size)))
            at += b.size
        }
        val json = h.toString().toByteArray()
        f.outputStream().use { o -> o.write(le(8).putLong(json.size.toLong()).array()); o.write(json); data.forEach { o.write(it) } }
        return f
    }

    private fun noise(r: Random, n: Int, size: Float) = FloatArray(n) { (r.nextGaussian() * size).toFloat() }

    /** One LoRA over [layers] (name, in, out). */
    private fun lora(
        name: String, seed: Long, rank: Int, alpha: Float?, layers: List<Triple<String, Int, Int>> = LAYERS,
        dtype: String = "F16", down: String = "lora_down.weight", up: String = "lora_up.weight", scale: Float? = null,
    ): File {
        val r = Random(seed)
        return file(name, layers.flatMap { (l, i, o) ->
            listOfNotNull(
                T("$l.$down", dtype, listOf(rank, i), noise(r, rank * i, 0.02f)),
                T("$l.$up", dtype, listOf(o, rank), noise(r, o * rank, 0.005f)),
                alpha?.let { T("$l.alpha", "F32", emptyList(), floatArrayOf(it)) },
                scale?.let { T("$l.scale", "F32", listOf(1), floatArrayOf(it)) },
            )
        })
    }

    /** What the engine adds to layer [name] for input [x] with [f] at [strength], read from the file as it stands. */
    private fun change(f: File, strength: Double, name: String, x: DoubleArray): DoubleArray? {
        val (len, h) = LoraClean.readHeader(f)!!
        fun read(key: String): Pair<List<Int>, DoubleArray>? {
            val t = h.optJSONObject(key) ?: return null
            val at = t.getJSONArray("data_offsets")
            val raw = ByteArray((at.getLong(1) - at.getLong(0)).toInt())
            RandomAccessFile(f, "r").use { it.seek(8 + len + at.getLong(0)); it.readFully(raw) }
            val b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
            val v = when (t.getString("dtype")) {
                "F32" -> DoubleArray(raw.size / 4) { b.getFloat(it * 4).toDouble() }
                "F16" -> DoubleArray(raw.size / 2) { TemplateLora.halfToFloat(b.getShort(it * 2)).toDouble() }
                else -> DoubleArray(raw.size / 2) { Float.fromBits((b.getShort(it * 2).toInt() and 0xFFFF) shl 16).toDouble() }
            }
            val s = t.getJSONArray("shape")
            return (0 until s.length()).map { s.getInt(it) } to v
        }
        val (ds, d) = read("$name.lora_down.weight") ?: read("$name.lora_A.weight") ?: return null
        val (us, u) = read("$name.lora_up.weight") ?: read("$name.lora_B.weight")!!
        val rank = ds[0]
        assertEquals(rank, us[1])
        val factor = strength * (read("$name.scale")?.second?.get(0) ?: read("$name.alpha")?.let { it.second[0] / rank } ?: 1.0)
        val mid = DoubleArray(rank) { r -> x.indices.sumOf { d[r * ds[1] + it] * x[it] } * factor }
        return DoubleArray(us[0]) { o -> mid.indices.sumOf { u[o * rank + it] * mid[it] } }
    }

    private fun total(loras: List<Pair<String, Double>>, name: String, x: DoubleArray): DoubleArray {
        val all = loras.mapNotNull { (f, w) -> change(File(f), w, name, x) }
        return DoubleArray(all[0].size) { i -> all.sumOf { it[i] } }
    }

    /** The largest difference on any layer, as a share of the change's own size. */
    private fun off(before: List<Pair<String, Double>>, after: List<Pair<String, Double>>, layers: List<Triple<String, Int, Int>> = LAYERS): Double {
        val r = Random(9)
        return layers.maxOf { (l, i, _) ->
            val x = DoubleArray(i) { r.nextGaussian() }
            val a = total(before, l, x)
            val b = total(after, l, x)
            kotlin.math.sqrt(a.indices.sumOf { (a[it] - b[it]) * (a[it] - b[it]) } / a.sumOf { it * it })
        }
    }

    private fun joined(loras: List<Pair<File, Double>>, slots: Int = LoraJoin.FAST) =
        LoraJoin.join(loras.map { it.first.absolutePath to it.second }, slots, cache)

    @Test
    fun fourLorasBecomeThreeAndAddTheSame() {
        val four = listOf(
            lora("style", 1, 16, 16f) to 0.8,
            // ⚠ Another rank, an alpha that is not the rank, a strength below zero, no alpha at all, another way to store it.
            lora("ink", 2, 8, 4f) to -0.35,
            lora("glow", 3, 32, 1f, dtype = "BF16") to 1.3,
            lora("skin", 4, 4, null, dtype = "F32") to 0.05,
        )
        val before = four.map { it.first.absolutePath to it.second }
        val j = joined(four)
        assertNull(j.why)
        assertTrue(j.made)
        assertEquals("two of four, the smallest files", setOf("ink", "skin"), j.of.toSet())
        assertEquals(3, j.loras.size)
        assertEquals("the joined file carries its strengths", 1.0, j.loras[0].second, 0.0)
        assertEquals("the others keep theirs", before.filter { "ink" !in it.first && "skin" !in it.first }, j.loras.drop(1))
        assertTrue("off by ${off(before, j.loras)}", off(before, j.loras) < 2e-3)
        // All four in one, as a model with a LoRA of its own on an fp8 file asks.
        val one = joined(four, slots = 1)
        assertEquals(1, one.loras.size)
        assertTrue("off by ${off(before, one.loras)}", off(before, one.loras) < 2e-3)
    }

    /** ⭐ Where the numbers cannot differ at all: F16 in, factors that are powers of two, ranks added up. */
    @Test
    fun equalFactorsAreCopiedBitForBit() {
        val a = lora("a", 5, 4, 4f)
        val b = lora("b", 6, 12, 12f)
        val out = LoraJoin.join(listOf(a.absolutePath to 1.0, b.absolutePath to 1.0), 1, cache)
        assertTrue(off(listOf(a.absolutePath to 1.0, b.absolutePath to 1.0), out.loras) < 1e-12)
        val (_, h) = LoraClean.readHeader(File(out.loras[0].first))!!
        assertEquals("[16,24]", h.getJSONObject("${LAYERS[0].first}.lora_down.weight").getJSONArray("shape").toString())
        assertEquals("[40,16]", h.getJSONObject("${LAYERS[0].first}.lora_up.weight").getJSONArray("shape").toString())
        assertEquals("F16", h.getJSONObject("${LAYERS[0].first}.lora_up.weight").getString("dtype"))
    }

    @Test
    fun aLayerOnlyOneOfThemHasKeepsItsOwnNumbers() {
        val more = LAYERS + Triple("diffusion_model.final_layer.linear", 24, 8)
        val a = lora("a", 7, 8, 8f, layers = more)
        val b = lora("b", 8, 8, 2f, layers = LAYERS.take(2))
        val before = listOf(a.absolutePath to 0.6, b.absolutePath to 0.9)
        val out = LoraJoin.join(before, 1, cache)
        assertEquals(1, out.loras.size)
        assertTrue(off(before, out.loras, more) < 2e-3)
    }

    @Test
    fun theOtherSuffixesAndAScaleTensorAreRead() {
        val a = lora("a", 10, 8, null, down = "lora_A.weight", up = "lora_B.weight")
        // ⚠ `.scale` is the factor itself, not over the rank, and wins over an alpha.
        val b = lora("b", 11, 8, 3f, scale = 0.25f)
        val before = listOf(a.absolutePath to 1.1, b.absolutePath to 0.7)
        val out = LoraJoin.join(before, 1, cache)
        assertEquals(1, out.loras.size)
        assertTrue(off(before, out.loras) < 2e-3)
    }

    @Test
    fun strengthZeroIsJoinedAsNothing() {
        val a = lora("a", 12, 8, 8f)
        val b = lora("b", 13, 8, 8f)
        val one = listOf(a.absolutePath to 0.0, b.absolutePath to 1.0)
        assertTrue(off(one, LoraJoin.join(one, 1, cache).loras) < 1e-6)
        val none = listOf(a.absolutePath to 0.0, b.absolutePath to 0.0)
        val out = LoraJoin.join(none, 1, cache).loras
        assertTrue(total(out, LAYERS[0].first, DoubleArray(24) { 1.0 }).all { it == 0.0 })
    }

    @Test
    fun otherKindsAreLeftAsTheirOwnFiles() {
        val l = LAYERS[0].first
        val v = FloatArray(16) { 0.1f }
        fun kind(name: String, vararg t: T) = file(name, t.toList())
        val pair = arrayOf(T("$l.lora_down.weight", "F16", listOf(2, 8), v), T("$l.lora_up.weight", "F16", listOf(8, 2), v))
        assertNotNull(LoraJoin.plain(kind("plain", *pair)))
        assertNull("a LoKr", LoraJoin.plain(kind("lokr", T("$l.lokr_w1", "F16", listOf(4, 4), v), T("$l.lokr_w2", "F16", listOf(4, 4), v))))
        assertNull("a LoHa beside a pair", LoraJoin.plain(kind("loha", *pair, T("$l.hada_w1_a", "F16", listOf(4, 4), v))))
        assertNull("a middle matrix", LoraJoin.plain(kind("mid", *pair, T("$l.lora_mid.weight", "F16", listOf(4, 4), v))))
        assertNull("a DoRA", LoraJoin.plain(kind("dora", *pair, T("$l.dora_scale", "F16", listOf(16), v))))
        assertNull("a bias of its own", LoraJoin.plain(kind("diff", *pair, T("$l.diff_b", "F16", listOf(16), v))))
        assertNull("a convolution", LoraJoin.plain(kind("conv", T("$l.lora_down.weight", "F16", listOf(2, 2, 2, 2), v), T("$l.lora_up.weight", "F16", listOf(8, 2), v))))
        assertNull("half a pair", LoraJoin.plain(kind("half", pair[0])))
        assertNull("integers", LoraJoin.plain(file("bad", listOf(pair[0], pair[1])).also { f ->
            f.writeBytes(String(f.readBytes(), Charsets.ISO_8859_1).replaceFirst("\"F16\"", "\"I16\"").toByteArray(Charsets.ISO_8859_1))
        }))
        assertNull("no file", LoraJoin.plain(File(dir, "gone.safetensors")))
    }

    @Test
    fun aLokrStaysAndTheOthersAreJoined() {
        val l = LAYERS[0].first
        val lokr = file("lokr", listOf(T("$l.lokr_w1", "F16", listOf(2, 2), FloatArray(4)), T("$l.lokr_w2", "F16", listOf(2, 2), FloatArray(4))))
        val out = joined(listOf(lora("a", 14, 4, 4f) to 1.0, lokr to 0.5, lora("b", 15, 4, 4f) to 1.0, lora("c", 16, 32, 4f) to 1.0))
        assertEquals(listOf("a", "b"), out.of)
        assertEquals(listOf(1.0, 0.5, 1.0), out.loras.map { it.second })
        assertEquals("lokr", File(out.loras[1].first).nameWithoutExtension)
    }

    /** ⚠⚠ One layer under two names in one file: the engine would translate both to the same one and keep the last. */
    @Test
    fun twoSpellingsOfTheSameLayersAreNeverJoined() {
        val flux = lora("flux", 17, 4, 4f, layers = listOf(Triple("diffusion_model.double_blocks.0.img_attn.qkv", 24, 72)))
        val diffusers = lora("diffusers", 18, 4, 4f, layers = listOf(Triple("transformer.transformer_blocks.0.attn.to_q", 24, 24)))
        val out = LoraJoin.join(listOf(flux.absolutePath to 1.0, diffusers.absolutePath to 1.0), 1, cache)
        assertEquals(2, out.loras.size)
        assertNotNull(out.why)
        assertFalse(cache.exists())
    }

    /** ⭐ Two trainers, one adapting the feed forward and one the modulation: joinable, once the model says that both are its layers. */
    @Test
    fun filesThatCoverDifferentLayersAreJoinedByTheModelsOwnNames() {
        val q = Triple("diffusion_model.layers.0.attention.to_q", 24, 40)
        val a = lora("a", 40, 4, 4f, layers = listOf(q, Triple("diffusion_model.layers.0.feed_forward.w1", 24, 96)))
        val b = lora("b", 41, 4, 2f, layers = listOf(q, Triple("diffusion_model.layers.0.adaLN_modulation.1", 8, 24)))
        val two = listOf(a.absolutePath to 0.7, b.absolutePath to 0.4)
        assertEquals("nothing says that these are not one layer twice", 2, LoraJoin.join(two, 1, cache).loras.size)
        val model = setOf("layers.0.attention.to_q", "layers.0.feed_forward.w1", "layers.0.adaLN_modulation.1")
        val out = LoraJoin.join(two, 1, cache, model).loras
        assertEquals(1, out.size)
        assertTrue(off(two, out, listOf(q, Triple("diffusion_model.layers.0.feed_forward.w1", 24, 96), Triple("diffusion_model.layers.0.adaLN_modulation.1", 8, 24))) < 2e-3)
        // The engine reads `transformer.` as `diffusion_model.`.
        val c = lora("c", 42, 4, 4f, layers = listOf(Triple("transformer.layers.0.attention.to_q", 24, 40)))
        val far = LoraJoin.join(listOf(a.absolutePath to 1.0, c.absolutePath to 1.0), 1, cache, model).loras
        val (_, h) = LoraClean.readHeader(File(far.single().first))!!
        assertEquals("[8,24]", h.getJSONObject("${q.first}.lora_down.weight").getJSONArray("shape").toString())
        assertFalse(h.keys().asSequence().any { it.startsWith("transformer.") })
    }

    /** ⚠ A fused `qkv` stands for its `q` in the model's names too ([LoraKohya.modulesFromTensors]). */
    @Test
    fun aFusedLayerAndItsPartsAreNotTwoLayers() {
        val model = LoraKohya.modulesFromTensors(listOf("layers.0.proj.qkv.weight", "layers.0.mlp.weight"))
        val whole = lora("whole", 43, 4, 4f, layers = listOf(Triple("diffusion_model.layers.0.proj.qkv", 24, 72)))
        val apart = lora("apart", 44, 4, 4f, layers = listOf("q", "k", "v").map { Triple("diffusion_model.layers.0.proj.$it", 24, 24) })
        val mlp = lora("mlp", 45, 4, 4f, layers = listOf(Triple("diffusion_model.layers.0.mlp", 24, 24)))
        fun n(vararg f: File) = LoraJoin.join(f.map { it.absolutePath to 1.0 }, 1, cache, model).loras.size
        assertEquals(2, n(whole, apart))
        assertEquals(1, n(whole, mlp))
        assertEquals(1, n(apart, mlp))
    }

    @Test
    fun anotherModelsLayerSizesAndTooHighARankAreRefused() {
        val a = LoraJoin.plain(lora("a", 19, 4, 4f))!!
        val wide = LoraJoin.plain(lora("wide", 20, 4, 4f, layers = LAYERS.map { Triple(it.first, it.second * 2, it.third) }))!!
        assertFalse(LoraJoin.fit(listOf(a, wide)))
        val big = LoraJoin.plain(lora("big", 21, 1000, 4f, layers = LAYERS.take(1)))!!
        val more = LoraJoin.plain(lora("more", 22, 25, 4f, layers = LAYERS.take(1)))!!
        assertFalse("rank 1025", LoraJoin.fit(listOf(big, more)))
        assertTrue(LoraJoin.fit(listOf(big, a)))
    }

    @Test
    fun theFileIsKeptForTheSameStrengthsAndOldOnesGo() {
        val (a, b) = lora("night ink (v2)", 23, 4, 4f) to lora("glow", 24, 4, 4f)
        fun at(w: Double) = LoraJoin.join(listOf(a.absolutePath to w, b.absolutePath to 1.0), 1, cache)
        val first = at(0.5)
        val name = File(first.loras[0].first).name
        assertFalse("the engine's log is read up to a blank", name.any { it.isWhitespace() })
        assertEquals("night_ink_v2_+glow", LoraJoin.label(name.removeSuffix(".safetensors")))
        assertEquals("any other name is its own label", "glow", LoraJoin.label("glow"))
        val again = at(0.5)
        assertFalse(again.made)
        assertEquals(first.loras, again.loras)
        File(first.loras[0].first).setLastModified(1000)
        assertTrue(at(0.6).made)
        assertTrue(at(0.7).made)
        assertEquals("this one and the one before", 2, cache.listFiles()!!.size)
        assertTrue("the cache was cleared", at(0.5).made)
    }

    @Test
    fun aValueF16CannotHoldStopsIt() {
        val l = LAYERS[0].first
        val a = file("huge", listOf(T("$l.lora_down.weight", "F32", listOf(1, 2), floatArrayOf(1f, 70000f)), T("$l.lora_up.weight", "F32", listOf(2, 1), floatArrayOf(1f, 1f))))
        val b = file("small", listOf(T("$l.lora_down.weight", "F32", listOf(1, 2), floatArrayOf(1f, 1f)), T("$l.lora_up.weight", "F32", listOf(2, 1), floatArrayOf(1f, 1f))))
        val out = LoraJoin.join(listOf(a.absolutePath to 1.0, b.absolutePath to 1.0), 1, cache)
        assertEquals(2, out.loras.size)
        assertTrue(out.why!!.contains("F16"))
        assertEquals("nothing is left behind", 0, cache.listFiles()!!.size)
    }

    @Test
    fun halvesRoundToTheNearest() {
        for (i in 0 until (1 shl 16)) {
            val v = TemplateLora.halfToFloat(i.toShort())
            if (v.isNaN() || v.isInfinite()) continue
            assertEquals(i.toShort(), LoraJoin.half(v))
        }
        // Between two neighbours: the even one; a hair past the middle: the nearer one.
        assertEquals(LoraJoin.half(1f), LoraJoin.half(1f + 1f / 2048))
        assertEquals(TemplateLora.halfToFloat(LoraJoin.half(1f + 1f / 2048 + 1e-6f)), 1f + 1f / 1024, 0f)
        assertEquals(0.toShort(), LoraJoin.half(Math.scalb(1f, -25)))
        assertEquals(1.toShort(), LoraJoin.half(Math.scalb(1.5f, -25)))
        assertEquals(0x400.toShort(), LoraJoin.half(Math.scalb(0.99999f, -14)))
    }

    @Test
    fun thePlanJoinsAsFewAsItCan() {
        val p = (0 until 5).map { LoraJoin.plain(lora("l$it", 30L + it, 4 + 4 * it, 4f)) }
        assertNull("three fit as they are", LoraJoin.plan(p.take(3), 3))
        assertEquals(listOf(0, 1), LoraJoin.plan(p.take(4), 3))
        assertEquals(listOf(0, 1, 2), LoraJoin.plan(p, 3))
        assertEquals("a model with a LoRA of its own", listOf(0, 1, 2), LoraJoin.plan(p.take(4), 2))
        assertEquals("one of another kind is stepped over", listOf(0, 2), LoraJoin.plan(listOf(p[0], null, p[2], p[3]), 3))
        assertNull(LoraJoin.plan(listOf(p[0], null, null, null), 3))
    }

    private companion object {
        val LAYERS = listOf(
            Triple("diffusion_model.layers.0.attention.to_q", 24, 40),
            Triple("diffusion_model.layers.0.feed_forward.w1", 24, 96),
            Triple("diffusion_model.layers.1.attention.to_q", 24, 40),
        )
    }
}
