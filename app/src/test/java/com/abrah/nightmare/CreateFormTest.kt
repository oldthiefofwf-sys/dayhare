package com.abrah.nightmare

import com.abrah.nightmare.api.comfy.ComfyCanvas
import com.abrah.nightmare.create.CreateForm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ⭐ The text-to-image page's fields: what each model takes, and the ComfyUI graph they become. */
@RunWith(RobolectricTestRunner::class) // org.json
class CreateFormTest {
    private val krea = ModelCatalog.byId("krea2_turbo")!!
    private val sd15 = ModelCatalog.all.first { it.family == Family.SD15 && !it.isInpaint }
    private val dits = ModelCatalog.all.filter { it.isDit && com.abrah.nightmare.create.CreateSession.draws(it) }

    private fun node(f: CreateForm, spec: ModelSpec, id: String, loras: List<String> = emptyList()) =
        f.workflow(5, spec, loras).workflow.graph.byId[id]

    @Test
    fun everyModelStartsOnSettingsItsEngineHasAsTheyAre() {
        for (spec in ModelCatalog.all.filter { com.abrah.nightmare.create.CreateSession.draws(it) }) {
            val f = CreateForm.start(spec)
            assertEquals(spec.id, f.model)
            assertTrue("${spec.id}: ${f.sampler}", f.sampler in CreateForm.samplers(spec))
            assertTrue("${spec.id}: ${f.schedule}", f.schedule in CreateForm.schedules(spec, f.sampler))
            assertEquals(spec.id, spec.cfg, f.cfg, 0.0)
            val kept = CreateForm.sizeOn(spec, f.width, f.height)
            assertEquals("${spec.id}: its own size", kept.width to kept.height, f.width to f.height)
            for ((name, r) in CreateForm.shapes(spec)) if (CreateForm.anySize(spec)) assertEquals("${spec.id} $name", r, ModelCatalog.keptSize(spec, r.width, r.height))
        }
    }

    @Test
    fun aLoraTagLoadsTheFileAndIsNotReadAsWords() {
        val f = CreateForm.start(krea).copy(prompt = "a fox, <lora:soft_light:0.8>, <lora:gone:1>")
        val built = f.workflow(5, krea, listOf("soft_light.safetensors"))
        assertEquals(listOf("gone"), built.missing)
        val g = built.workflow.graph
        assertEquals("soft_light.safetensors", g.byId["Load LoRA"]!!.params["lora_name"])
        assertEquals("0.8", g.byId["Load LoRA"]!!.params["strength_model"])
        assertEquals("a fox", g.byId["Positive"]!!.params["text"])
        assertEquals("the prompts and the sampler are behind the LoRA", "Load LoRA", g.byId["Positive"]!!.inputs["clip"]!!.node)
        assertEquals("Load LoRA", g.byId[CreateForm.FIRST_PASS]!!.inputs["model"]!!.node)
    }

    @Test
    fun aLoraIsAddedChangedAndTakenOutOfThePrompt() {
        val f = CreateForm(prompt = "a fox")
        val added = f.withLora("soft_light.safetensors", 0.8)
        assertEquals("a fox, <lora:soft_light:0.8>", added.prompt)
        val twice = added.withLora("b.c.safetensors", 1.0)
        assertEquals(listOf("soft_light", "b.c"), twice.loras.map { it.name })
        assertEquals("a fox, <lora:soft_light:0.5>, <lora:b.c:1>", twice.withLora("soft_light.safetensors", 0.5).prompt)
        assertEquals("a fox, <lora:b.c:1>", twice.withLora("soft_light.safetensors", null).prompt)
        assertEquals("a fox", added.withLora("soft_light.safetensors", null).prompt)
    }

    @Test
    fun hiresFixIsASecondSamplerOnTheEnlargedLatent() {
        val f = CreateForm.start(krea).copy(width = 896, height = 1152, hires = true, hiresScale = 1.5, steps = 20, hiresDenoise = 0.45)
        assertEquals(Res(1344, 1728), CreateForm.hiresSize(f, krea))
        val g = f.workflow(5, krea, emptyList()).workflow.graph
        val second = g.byId[CreateForm.SECOND_PASS]!!
        assertEquals("steps x denoise, as WebUI counts them", "9", second.params["steps"])
        assertEquals("0.45", second.params["denoise"])
        assertEquals(CreateForm.FIRST_PASS, g.byId[second.inputs["latent_image"]!!.node]!!.inputs["samples"]!!.node)
        assertEquals(CreateForm.SECOND_PASS, g.byId["VAE Decode"]!!.inputs["samples"]!!.node)
        assertNull("off: one sampler", node(f.copy(hires = false), krea, CreateForm.SECOND_PASS))
        assertNull("larger than the model draws", CreateForm.hiresSize(f.copy(width = 1536, height = 1536, hiresScale = 2.0), krea))
    }

    @Test
    fun theGraphIsMadeOfRealComfyNodesWiredToRealPorts() {
        for (spec in listOf(krea, sd15)) for (hires in listOf(false, true)) for (apart in listOf(false, true)) {
            val g = CreateForm.start(spec).copy(hires = hires, prompt = "a fox <lora:a:1>").workflow(5, spec, listOf("a.safetensors"), apart).workflow.graph
            assertEquals("the nodes page gets the three loaders", apart, g.nodes.any { it.type == "comfy.UNETLoader" && it.params["unet_name"] == spec.id })
            for (n in g.nodes) {
                val type = ComfyCanvas.of(n.type)
                assertNotNull(n.type, type)
                for ((port, from) in n.inputs) {
                    assertTrue("${n.id}.$port", type!!.inputs.any { it.name == port })
                    val source = ComfyCanvas.of(g.byId[from.node]!!.type)!!
                    assertTrue("${from.node}.${from.port}", source.outputs.any { it.name == from.port })
                }
                for (p in n.params.keys) assertTrue("${n.id}.$p", type!!.widgets.any { it.name == p })
            }
        }
    }

    @Test
    fun anotherModelTakesItsOwnRecommendationsAndLeavesThePersonsWords() {
        val f = CreateForm.start(krea).copy(prompt = "a fox", width = 896, height = 1152)
        val on = f.on(sd15, krea)
        assertEquals("a fox", on.prompt)
        assertEquals(sd15.steps, on.steps)
        assertEquals(sd15.cfg, on.cfg, 0.0)
        assertTrue("a size it has", sd15.resolutions.any { it.width == on.width && it.height == on.height })
        assertEquals("an opening prompt nobody wrote follows the model", sd15.starterPrompt, CreateForm.start(krea).on(sd15, krea).prompt)
        assertEquals("and back", krea.steps, on.on(krea, sd15).steps)
    }

    @Test
    fun whatWasWrittenDownIsReadBackAndNonsenseIsNot() {
        val f = CreateForm.start(krea).copy(prompt = "狐狸 \"a\"\n<lora:a:0.5>", seed = 42, count = 3, hires = true, hiresSteps = 7)
        assertEquals(f, CreateForm.fromJson(f.toJson()))
        assertNull(CreateForm.fromJson(null))
        assertNull(CreateForm.fromJson("{"))
        val odd = CreateForm.fromJson("""{"steps": 9999, "cfg": "x", "seed": 99999999999, "count": 0, "width": -3}""")!!
        assertEquals(CreateForm.STEPS_TOP, odd.steps)
        assertEquals(1, odd.count)
        assertTrue(odd.width > 0 && odd.seed <= CreateForm.SEED_TOP && odd.cfg == CreateForm().cfg)
    }

    @Test
    fun aDitWithFreeSizesOffersThemAndAListedOneOnlyItsOwn() {
        assertTrue(dits.any { CreateForm.anySize(it) })
        assertFalse(CreateForm.anySize(sd15))
        assertEquals(sd15.resolutions.size, CreateForm.shapes(sd15).size)
    }
}
