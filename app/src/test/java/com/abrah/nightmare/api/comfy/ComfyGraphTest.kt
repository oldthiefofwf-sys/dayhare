package com.abrah.nightmare.api.comfy

import com.abrah.nightmare.ContextKey
import com.abrah.nightmare.Family
import com.abrah.nightmare.Graph
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.ModelSpec
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.SdSampler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ⭐⭐ The flows [PhoneComfy] makes of the renders, checked against the app's real nodes: every type, port, knob and choice exists. A knob
 * misspelt here would be passed over by the node, and the picture made without it.
 */
class ComfyGraphTest {
    private val picture = Pix(8, 8, IntArray(64) { -1 })
    private val types = NODE_TYPES + (TiledRedraw.name to TiledRedraw)
    /** What the sampler reads though no screen shows it. */
    private val unseen = setOf(SdSampler.PART_FILES, SdSampler.CONTROL_READY, SdSampler.CONTROL_END, "x", "y", "w", "h", "width", "height", "aspect", TiledRedraw.TILE)

    private fun check(g: Graph, what: String): com.abrah.nightmare.Node {
        for (n in g.nodes) {
            val t = types[n.type] ?: throw AssertionError("$what: no node ${n.type}")
            for ((port, from) in n.inputs) {
                val p = t.inputs.firstOrNull { it.name == port } ?: throw AssertionError("$what: ${n.type} has no input $port (${t.inputs.map { it.name }})")
                val out = types.getValue(g.byId.getValue(from.node).type).outputs.first { it.name == from.port }
                assertEquals("$what: $port", p.type, out.type)
            }
            if (t === TiledRedraw) continue
            for ((k, v) in n.params) {
                val w = t.widgets.firstOrNull { it.name == k }
                if (w == null) { assertTrue("$what: ${n.type} has no knob $k", k in unseen || k == "model"); continue }
                v.toDoubleOrNull()?.let { d -> assertTrue("$what: $k = $v is outside ${w.min}..${w.max}", (w.min == null || d >= w.min!!) && (w.max == null || d <= w.max!!)) }
            }
        }
        return g.byId.getValue("render")
    }

    private fun job(s: ModelSpec, build: RenderJob.() -> RenderJob = { this }) = RenderJob(
        spec = s, parts = emptyMap(), loras = emptyList(), shift = null, prompt = "a fox", negative = "bad", steps = 8, cfg = 1.0,
        scheduler = ModelCatalog.schedulersFor(s.family).first(), seed = 7, denoise = 1.0, width = s.native.width, height = s.native.height,
        aspect = null, image = null, mask = null, references = emptyList(), control = null, tiled = false,
    ).build()

    private fun graph(j: RenderJob) = PhoneComfy.graph(j) { id, _ -> "/tmp/$id.png" }
    private fun RenderJob.with(parts: Map<String, String> = this.parts, loras: List<LoraUse> = this.loras, shift: Double? = this.shift, image: Pix? = this.image, mask: Mat? = this.mask,
        references: List<Pix> = this.references, control: ControlJob? = this.control, tiled: Boolean = this.tiled, denoise: Double = this.denoise) =
        RenderJob(spec, parts, loras, shift, prompt, negative, steps, cfg, scheduler, seed, denoise, width, height, aspect, image, mask, references, control, tiled)

    /** One model of each family that can be asked for. */
    private val each = ModelCatalog.all.filter { !it.matte }.groupBy { it.family }.map { it.value.first() }

    @Test fun everyFamilysTextToImageIsAFlowOfItsOwnNode() {
        assertTrue(each.size > 12)
        for (s in each) {
            val n = check(graph(job(s)), s.id)
            assertEquals(s.id, SdSampler.typeFor(s.family, false), n.type)
            assertEquals(listOf("8", "7", s.id), listOf(n.params["steps"], n.params["seed"], n.params["model"]))
        }
    }

    @Test fun picturesMasksAndReferencesAreWired() {
        for (s in each) {
            val fromPicture = check(graph(job(s) { with(image = picture, denoise = 0.6) }), s.id)
            assertNotNull(s.id, fromPicture.inputs["image"])
            if (SdSampler.canInpaint(s.family)) {
                val n = check(graph(job(s) { with(image = picture, mask = Pixels.full(8, 8, 1f)) }), "${s.id} with a mask")
                assertEquals(SdSampler.typeFor(s.family, true), n.type)
                assertNotNull(n.inputs[SdSampler.MASK_PORT])
            }
            if (s.family.edit) {
                val n = check(graph(job(s) { with(image = picture, references = List(3) { picture }) }), "${s.id} with references")
                assertEquals(s.id, 5, n.inputs.size)
            }
        }
    }

    @Test fun aControlNetLorasAndAShiftReachTheirKnobs() {
        val s = ModelCatalog.all.first { it.family == Family.SD15_SWAP }
        val c = check(graph(job(s) { with(control = ControlJob("canny", 0.9, picture, ready = true)) }), "control")
        assertEquals("canny" to "0.9", c.params[SdSampler.CONTROLNET] to c.params[SdSampler.CONTROL_STRENGTH])
        val z = check(graph(job(ModelCatalog.byId("z_image_turbo")!!) { with(loras = listOf(LoraUse("a b.safetensors", 0.8), LoraUse("c.safetensors", -0.25)), shift = 3.0) }), "loras")
        assertEquals("a b.safetensors@0.8, c.safetensors@-0.25", z.params[SdSampler.LORAS])
        assertEquals(3.0, z.params[SdSampler.SHIFT]!!.toDouble(), 0.0)
        val t = check(graph(job(ModelCatalog.byId("anythingv5")!!) { with(image = picture, tiled = true, denoise = 0.4) }), "tiled")
        assertEquals(TiledRedraw.name, t.type)
        // ⭐ Anima's: the engine is started with the weights for it, and a workflow's end_percent goes along.
        val a = check(graph(job(ModelCatalog.all.first { it.family == Family.ANIMA_DIT }) { with(control = ControlJob("depth", 0.8, picture, ready = false, end = 0.4)) }), "anima")
        assertEquals("0.4", a.params[SdSampler.CONTROL_END])
        assertTrue(types.getValue(a.type).contextKey(a)!!.control)
    }

    /** ⭐ The quick remover is a node of its own, on no engine; RMBG 3.0 is a model on the edit sampler. */
    @Test fun eachRemoverRunsAsItsOwnFlow() {
        val quick = PhoneComfy.matte("/tmp/p.png", 640, 480, ComfyRemover.QUICK).byId.getValue("cut")
        assertEquals(com.abrah.nightmare.segment.CutoutNode.name, quick.type)
        assertNull(types.getValue(quick.type).contextKey(quick))
        val rmbg = ModelCatalog.byId(ModelCatalog.RMBG3)!!
        assertEquals(rmbg.id, PhoneComfy.matte("/tmp/p.png", 640, 480, ComfyRemover(rmbg.id, rmbg.label, rmbg)).byId.getValue("cut").params["model"])
    }

    /** ⭐⭐ Swapped parts are part of what the engine is started with, or the next render would run on the last one's. */
    @Test fun swappedPartsMakeAnotherStart() {
        fun key(j: RenderJob): ContextKey = graph(j).byId.getValue("render").let { types.getValue(it.type).contextKey(it)!! }
        for (id in listOf("z_image_turbo", "sdxl_base", "anythingv5")) {
            val plain = key(job(ModelCatalog.byId(id)!!))
            val other = key(job(ModelCatalog.byId(id)!!) { with(parts = mapOf("vae.safetensors" to "/m/_vae/x.safetensors")) })
            assertNull(id, plain.parts)
            assertEquals(id, "vae.safetensors=/m/_vae/x.safetensors", other.parts)
            assertTrue(id, plain != other)
        }
    }
}
