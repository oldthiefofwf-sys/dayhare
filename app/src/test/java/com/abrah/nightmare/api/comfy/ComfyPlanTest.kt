package com.abrah.nightmare.api.comfy

import com.abrah.nightmare.Family
import com.abrah.nightmare.LoraLibrary
import com.abrah.nightmare.ModelCatalog
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files

/**
 * ⭐⭐ ComfyUI workflows translated: what one comes to as renders ([FakePhone.jobs]), and what is refused, with which words.
 * ⚠ Robolectric for `org.json`, which is a stub on the plain JVM.
 */
@RunWith(RobolectricTestRunner::class)
class ComfyPlanTest {
    private lateinit var root: File
    private lateinit var files: ComfyFiles

    @Before fun open() { root = Files.createTempDirectory("comfy").toFile(); files = ComfyFiles(root) }
    @After fun close() { root.deleteRecursively() }

    private fun plan(phone: ComfyPhone, prompt: String) = Planner(phone, ComfyNodes.ALL, JSONObject(prompt)).also { it.files = files }.plan()

    /** Plans and runs [prompt]; the notes come back. */
    private fun run(phone: FakePhone, prompt: String): List<String> {
        val p = plan(phone, prompt)
        val x = Exec(phone, object : RenderEvents {}, files, prompt)
        p.nodes.forEach { it.run?.invoke(x) }
        return p.notes.map { it.text }
    }

    private fun refused(phone: ComfyPhone, prompt: String): Refused = try { plan(phone, prompt); throw AssertionError("not refused") } catch (e: Refused) { e }

    private fun put(name: String, bytes: ByteArray) { files.upload(bytes, name, "", "input", true) }

    /** The classic one, with places to change. */
    private fun classic(ckpt: String, latent: String = """{"class_type":"EmptyLatentImage","inputs":{"width":512,"height":512,"batch_size":1}}""", sampler: String = "", more: String = "", model: String = "[\"4\",0]", positive: String = "[\"6\",0]", clip: String = "[\"4\",1]") = """
        {"3":{"class_type":"KSampler","inputs":{"seed":8566257,"steps":20,"cfg":8,"sampler_name":"euler","scheduler":"normal","denoise":1,"model":$model,"positive":$positive,"negative":["7",0],"latent_image":["5",0]$sampler}},
        "4":{"class_type":"CheckpointLoaderSimple","inputs":{"ckpt_name":"$ckpt"}},
        "5":$latent,
        "6":{"class_type":"CLIPTextEncode","inputs":{"text":"masterpiece best quality girl","clip":$clip}},
        "7":{"class_type":"CLIPTextEncode","inputs":{"text":"bad hands","clip":$clip}},
        "8":{"class_type":"VAEDecode","inputs":{"samples":["3",0],"vae":["4",2]}},
        "9":{"class_type":"SaveImage","inputs":{"filename_prefix":"ComfyUI","images":["8",0]}}$more}"""

    @Test fun theClassicTextToImageIsOneRender() {
        val phone = FakePhone("anythingv5")
        val notes = run(phone, classic("anythingv5"))
        val j = phone.jobs.single()
        assertEquals("anythingv5", j.spec.id)
        assertEquals("masterpiece best quality girl", j.prompt)
        assertEquals("bad hands", j.negative)
        assertEquals(listOf(20, 8566257, 512, 512), listOf(j.steps, j.seed, j.width, j.height))
        assertEquals(8.0, j.cfg, 0.0)
        assertEquals("euler", j.scheduler)
        assertEquals(1.0, j.denoise, 0.0)
        assertTrue(j.parts.isEmpty() && j.image == null && j.mask == null)
        assertEquals(emptyList<String>(), notes)
        assertEquals(listOf("ComfyUI_00001_.png"), files.list("output"))
    }

    @Test fun aSizeTheModelHasNotIsTheNearestAndSaid() {
        val phone = FakePhone("sdxl_base")
        val notes = run(phone, classic("sdxl_base", latent = """{"class_type":"EmptyLatentImage","inputs":{"width":832,"height":1216,"batch_size":1}}"""))
        assertNotNull(phone.jobs.single().aspect)
        assertTrue(notes.toString(), notes.any { "832x1216" in it && "rendered at" in it })
    }

    @Test fun aBatchIsAsManyRendersWithSeedsThatCountUp() {
        val phone = FakePhone("anythingv5")
        run(phone, classic("anythingv5", latent = """{"class_type":"EmptyLatentImage","inputs":{"width":512,"height":512,"batch_size":3}}"""))
        assertEquals(listOf(8566257, 8566258, 8566259), phone.jobs.map { it.seed })
        assertEquals(3, files.list("output").size)
    }

    @Test fun lorasStackAndTheirStrengthsAreTheModels() {
        val phone = FakePhone(listOf(ModelCatalog.byId("z_image_turbo")!!), loraFiles = mapOf("pixel_art_style_z_image_turbo.safetensors" to LoraLibrary.Base.ZIMAGE, "b.safetensors" to LoraLibrary.Base.ZIMAGE))
        val notes = run(phone, classic("z_image_turbo", model = "[\"11\",0]", clip = "[\"10\",1]", more = """,
            "10":{"class_type":"LoraLoader","inputs":{"model":["4",0],"clip":["4",1],"lora_name":"Pixel_Art_Style_Z_Image_Turbo.safetensors","strength_model":0.8,"strength_clip":1}},
            "11":{"class_type":"LoraLoaderModelOnly","inputs":{"model":["10",0],"lora_name":"b.safetensors","strength_model":0.5}}"""))
        assertEquals(listOf(LoraUse("pixel_art_style_z_image_turbo.safetensors", 0.8), LoraUse("b.safetensors", 0.5)), phone.jobs.single().loras)
        assertTrue(notes.toString(), notes.any { "strength_clip" in it })
    }

    @Test fun twoSamplersInARowAreTwoRendersThroughAPicture() {
        val phone = FakePhone("anythingv5")
        run(phone, classic("anythingv5", more = """,
            "20":{"class_type":"LatentUpscaleBy","inputs":{"samples":["3",0],"upscale_method":"nearest-exact","scale_by":1.5}},
            "21":{"class_type":"KSampler","inputs":{"seed":5,"steps":10,"cfg":7,"sampler_name":"dpmpp_2m","scheduler":"karras","denoise":0.5,"model":["4",0],"positive":["6",0],"negative":["7",0],"latent_image":["20",0]}},
            "22":{"class_type":"VAEDecode","inputs":{"samples":["21",0],"vae":["4",2]}},
            "23":{"class_type":"SaveImage","inputs":{"filename_prefix":"hires","images":["22",0]}}"""))
        assertEquals(2, phone.jobs.size)
        val second = phone.jobs[1]
        assertEquals(768 to 768, second.image!!.w to second.image!!.h)
        // ⭐ 10 steps at denoise 0.5 are the last 10 of 20.
        assertEquals(20, second.steps)
        assertEquals(0.5, second.denoise, 1e-9)
        assertEquals("dpm_karras", second.scheduler)
    }

    @Test fun imageToImageStartsFromTheUploadedPicture() {
        put("cat.png", FakePhone.picture(640, 512))
        val phone = FakePhone("anythingv5")
        run(phone, classic("anythingv5", latent = """{"class_type":"VAEEncode","inputs":{"pixels":["10",0],"vae":["4",2]}}""", more = ""","10":{"class_type":"LoadImage","inputs":{"image":"cat.png"}}""").replace("\"denoise\":1", "\"denoise\":0.6"))
        val j = phone.jobs.single()
        assertNotNull(j.image)
        assertEquals(0.6, j.denoise, 1e-9)
        // The picture comes back at its own size, whatever the canvas was.
        val saved = files.find("ComfyUI_00001_.png [output]")!!
        assertEquals(640 to 512, phone.sizeOf(saved))
    }

    @Test fun inpaintingRedrawsWhatTheMaskMarks() {
        put("hole.png", FakePhone.picture(512, 512) { x, y -> if (x in 100..200 && y in 100..200) 0 else 255 })
        val phone = FakePhone("anythingv5")
        run(phone, classic("anythingv5", latent = """{"class_type":"VAEEncodeForInpaint","inputs":{"pixels":["10",0],"vae":["4",2],"mask":["10",1],"grow_mask_by":6}}""", more = ""","10":{"class_type":"LoadImage","inputs":{"image":"hole.png"}}"""))
        val m = phone.jobs.single().mask!!
        assertTrue(m.v[150 * 512 + 150] > 0.99f)
        assertEquals(0f, m.v[10 * 512 + 10], 0f)
    }

    @Test fun anEmptyMaskIsRefusedBeforeAnythingRuns() {
        put("whole.png", FakePhone.picture(512, 512))
        val e = refused(FakePhone("anythingv5"), classic("anythingv5", latent = """{"class_type":"VAEEncodeForInpaint","inputs":{"pixels":["10",0],"vae":["4",2],"mask":["10",1],"grow_mask_by":6}}""", more = ""","10":{"class_type":"LoadImage","inputs":{"image":"whole.png"}}"""))
        assertTrue(e.message!!, "the mask is empty" in e.message!!)
    }

    @Test fun aControlNetNeedsASwapModel() {
        put("pose.png", FakePhone.picture(512, 512))
        val more = """,
            "10":{"class_type":"LoadImage","inputs":{"image":"pose.png"}},
            "11":{"class_type":"ControlNetLoader","inputs":{"control_net_name":"control_v11p_sd15_openpose.pth"}},
            "12":{"class_type":"ControlNetApplyAdvanced","inputs":{"positive":["6",0],"negative":["7",0],"control_net":["11",0],"image":["10",0],"strength":0.9,"start_percent":0,"end_percent":1}}"""
        val phone = FakePhone("absolutereality_swap")
        run(phone, classic("absolutereality_swap", positive = "[\"12\",0]", more = more))
        assertEquals("openpose" to 0.9, phone.jobs.single().control!!.let { it.type to it.strength })
        val e = refused(FakePhone("anythingv5", "absolutereality_swap"), classic("anythingv5", positive = "[\"12\",0]", more = more))
        assertTrue(e.message!!, "cannot take a ControlNet" in e.message!! && "absolutereality_swap" in e.message!!)
    }

    /** ⭐ Not Anima 2.9B: the engine refused the file there, after a download of 568 MB (Xiaomi 15, 2026-12-30). */
    @Test fun anima29TakesNoControlNetAndSaysWhy() {
        put("room.png", FakePhone.picture(512, 512))
        val more = """,
            "10":{"class_type":"LoadImage","inputs":{"image":"room.png"}},
            "11":{"class_type":"ControlNetLoader","inputs":{"control_net_name":"anima-vace-depth.safetensors"}},
            "12":{"class_type":"ControlNetApplyAdvanced","inputs":{"positive":["6",0],"negative":["7",0],"control_net":["11",0],"image":["10",0],"strength":0.8,"start_percent":0,"end_percent":0.5}}"""
        val e = refused(FakePhone("anima_29b_preview", "anima_turbo_1_1"), classic("anima_29b_preview", positive = "[\"12\",0]", more = more))
        assertTrue(e.message!!, "is Anima 2.9B" in e.message!! && "made for Anima 2B" in e.message!! && "a model that can" in e.message!! && "anima_turbo_1_1" in e.message!!)
        assertFalse("nothing to download", "download it" in e.message!!)
    }

    /** ⭐ Anima's reads depth, and a pose through depth: strength and end_percent both reach it, an edge ControlNet does not. */
    @Test fun animaTakesADepthControlNet() {
        put("room.png", FakePhone.picture(512, 512))
        fun more(file: String, end: Double = 0.5, start: Double = 0.0) = """,
            "10":{"class_type":"LoadImage","inputs":{"image":"room.png"}},
            "11":{"class_type":"ControlNetLoader","inputs":{"control_net_name":"$file"}},
            "12":{"class_type":"ControlNetApplyAdvanced","inputs":{"positive":["6",0],"negative":["7",0],"control_net":["11",0],"image":["10",0],"strength":0.8,"start_percent":$start,"end_percent":$end}}"""
        val anima = ModelCatalog.all.first { it.family == Family.ANIMA_DIT }.id
        val phone = FakePhone(anima)
        run(phone, classic(anima, positive = "[\"12\",0]", more = more("anima-vace-depth.safetensors")))
        assertEquals(Triple("depth", 0.8, 0.5), phone.jobs.single().control!!.let { Triple(it.type, it.strength, it.end) })
        // Switched off by its own settings, as in ComfyUI.
        phone.jobs.clear()
        run(phone, classic(anima, positive = "[\"12\",0]", more = more("depth", end = 0.0)))
        assertNull(phone.jobs.single().control)
        // The plain node has no end: the author's own.
        phone.jobs.clear()
        val plain = more("openpose").replace("ControlNetApplyAdvanced", "ControlNetApply").replace("\"positive\":[\"6\",0],\"negative\":[\"7\",0]", "\"conditioning\":[\"6\",0]").replace(Regex(",\"start_percent.*?\\}"), "}")
        run(phone, classic(anima, positive = "[\"12\",0]", more = plain))
        assertEquals("openpose" to null, phone.jobs.single().control!!.let { it.type to it.end })
        val edges = refused(phone, classic(anima, positive = "[\"12\",0]", more = more("canny")))
        assertTrue(edges.message!!, "takes no canny ControlNet" in edges.message!! && "depth or openpose" in edges.message!!)
        phone.animaControl = false
        val e = refused(phone, classic(anima, positive = "[\"12\",0]", more = more("depth")))
        assertEquals(com.abrah.nightmare.AnimaControl.ID, e.problems.single { it.type == ComfySample.NEEDS_CONTROL }.extra["download"])
    }

    // ---- separate CLIP and VAE ---------------------------------------------------------------------------------------

    private fun zimage(clip: String, vae: String, unet: String = "z_image_turbo_bf16.safetensors") = """
        {"1":{"class_type":"UNETLoader","inputs":{"unet_name":"$unet","weight_dtype":"default"}},
        "2":{"class_type":"CLIPLoader","inputs":{"clip_name":"$clip","type":"lumina2","device":"default"}},
        "3":{"class_type":"VAELoader","inputs":{"vae_name":"$vae"}},
        "4":{"class_type":"CLIPTextEncode","inputs":{"text":"a fox","clip":["2",0]}},
        "5":{"class_type":"ConditioningZeroOut","inputs":{"conditioning":["4",0]}},
        "6":{"class_type":"EmptySD3LatentImage","inputs":{"width":1024,"height":1024,"batch_size":1}},
        "7":{"class_type":"KSampler","inputs":{"seed":1,"steps":8,"cfg":1,"sampler_name":"res_multistep","scheduler":"simple","denoise":1,"model":["1",0],"positive":["4",0],"negative":["5",0],"latent_image":["6",0]}},
        "8":{"class_type":"VAEDecode","inputs":{"samples":["7",0],"vae":["3",0]}},
        "9":{"class_type":"SaveImage","inputs":{"filename_prefix":"z","images":["8",0]}}}"""

    @Test fun theOfficialFileNamesFindTheModelsOwnParts() {
        val phone = FakePhone("z_image_turbo")
        val notes = run(phone, zimage("qwen_3_4b.safetensors", "ae.safetensors"))
        assertEquals(emptyMap<String, String>(), phone.jobs.single().parts)
        assertEquals("res_multistep_simple", phone.jobs.single().scheduler)
        assertTrue(notes.toString(), notes.any { "z_image_turbo" in it })
    }

    @Test fun anotherEncoderAndVaeAreReallyPutIn() {
        val phone = FakePhone(
            listOf(ModelCatalog.byId("z_image_turbo")!!),
            looseClips = listOf(ComfyPart("qwen3-4b-uncensored-Q8_0.gguf", PartKind.CLIP, listOf(PartFile("llm.gguf", "/models/_text_encoders/u.gguf", ComfyNames.QWEN3_4B)))),
            looseVaes = listOf(ComfyPart("ultraflux_vae.safetensors", PartKind.VAE, listOf(PartFile("vae.safetensors", "/models/_vae/uf.safetensors", ComfyNames.VAE_FLUX1)))),
        )
        run(phone, zimage("qwen3-4b-uncensored-Q8_0.gguf", "ultraflux_vae.safetensors"))
        assertEquals(mapOf("llm.gguf" to "/models/_text_encoders/u.gguf", "vae.safetensors" to "/models/_vae/uf.safetensors"), phone.jobs.single().parts)
    }

    @Test fun apartThatDoesNotFitIsRefusedWithTheOnesThatDo() {
        val phone = FakePhone("z_image_turbo", "krea2_turbo")
        val e = refused(phone, zimage("qwen3vl_4b_fp8_scaled.safetensors", "wan_2.1_vae.safetensors"))
        assertTrue(e.message!!, "does not fit Z-Image Turbo" in e.message!! && "qwen_3_4b.gguf" in e.message!!)
    }

    // ---- refusals ----------------------------------------------------------------------------------------------------

    @Test fun everythingWrongIsSaidAtOnce() {
        val e = refused(FakePhone("anythingv5"), classic("dreamshaper_8.safetensors").replace("\"euler\"", "\"uni_pc\"").replace("\"steps\":20", "\"steps\":0"))
        assertEquals("prompt_outputs_failed_validation", e.type)
        assertEquals(setOf("ckpt_name", "sampler_name", "steps"), e.problems.map { it.input }.toSet())
        assertTrue(e.message!!, "\"anythingv5\"" in e.message!!)
    }

    @Test fun anUnknownNodeIsNamedWithWhatToUse() {
        val e = refused(FakePhone("anythingv5"), classic("anythingv5", more = ""","30":{"class_type":"UnetLoaderGGUF","inputs":{"unet_name":"x.gguf"}},"31":{"class_type":"KSampelr","inputs":{}}"""))
        assertEquals("missing_node_type", e.type)
        assertTrue(e.message!!, "UnetLoaderGGUF" in e.message!! && "UNETLoader" in e.message!! && "KSampler, if that is what was meant" in e.message!!)
    }

    @Test fun theEditorsOwnFormatIsRefusedByName() {
        val e = refused(FakePhone("anythingv5"), """{"last_node_id":9,"nodes":[],"links":[],"version":0.4}""")
        assertTrue(e.message!!, "Export (API)" in e.message!!)
    }

    @Test fun splitSamplingIsRefusedWithTheWayThatWorks() {
        val two = classic("sdxl_base").replace("\"KSampler\"", "\"KSamplerAdvanced\"").replace("\"seed\":8566257", "\"noise_seed\":1,\"add_noise\":\"enable\",\"start_at_step\":0,\"end_at_step\":15,\"return_with_leftover_noise\":\"enable\"").replace(",\"denoise\":1", "")
        val e = refused(FakePhone("sdxl_base"), two)
        assertTrue(e.message!!, "second KSampler" in e.message!!)
    }

    @Test fun aCycleAWrongTypeAndAMissingInputAreFound() {
        val phone = FakePhone("anythingv5")
        assertTrue(refused(phone, classic("anythingv5", clip = "[\"4\",0]")).problems.any { it.type == "return_type_mismatch" })
        assertTrue(refused(phone, classic("anythingv5").replace("\"samples\":[\"3\",0],", "")).problems.any { it.type == "required_input_missing" && it.input == "samples" })
        assertTrue(refused(phone, classic("anythingv5", latent = """{"class_type":"LatentUpscaleBy","inputs":{"samples":["3",0],"upscale_method":"bilinear","scale_by":2}}""")).problems.any { it.type == "dependency_cycle" })
    }

    // ---- numbers -----------------------------------------------------------------------------------------------------

    /** ⚠ By each engine's own rounding; a DiT one also starts from the noise ComfyUI starts from: step `n - steps` of `n = int(steps / denoise)`. */
    @Test fun stepsAtADenoiseRunAsManyAsWereAsked() {
        for (dit in listOf(true, false)) for (steps in 1..30) for (d in listOf(0.2, 0.35, 0.45, 0.5, 0.6, 0.75, 0.9, 0.97)) {
            val pass = ComfySample.passFor(dit, steps, d)
            val n = pass.steps
            if (n == ComfySample.STEPS_MAX) continue
            val part = pass.denoise.toFloat()
            val runs = if (dit) ((n * part).toInt() + 1).coerceIn(1, n) else n - (n * (1.0f - part)).toInt()
            assertEquals("dit=$dit steps=$steps denoise=$d", steps, runs)
            if (dit) assertEquals("start of steps=$steps denoise=$d", maxOf(steps, (steps / d + 1e-9).toInt()) - steps, n - runs)
        }
        // The phone, 2026-12-27: Hires. fix's 4 steps at 0.45 ran as 5.
        assertEquals(8, ComfySample.passFor(true, 4, 0.45).steps)
        // A schedule longer than the engine takes is its longest, with as much of it as the node asks for.
        val long = ComfySample.passFor(true, ComfySample.STEPS_MAX, 0.5)
        assertEquals(ComfySample.STEPS_MAX, long.steps)
        assertEquals(ComfySample.STEPS_MAX / 2, (long.steps * long.denoise.toFloat()).toInt() + 1)
    }

    @Test fun anySeedIsOneTheEngineTakes() {
        assertEquals(42, ComfySample.seed(42))
        for (s in listOf(0L, -1L, Long.MIN_VALUE, 735915477938686, 1L shl 31, 1L shl 62)) assertTrue(ComfySample.seed(s) > 0)
        assertFalse(ComfySample.seed(735915477938686) == ComfySample.seed(735915477938687))
    }

    @Test fun aShiftIsAFactorOrAnExponent() {
        assertEquals(3.0, ComfySample.shift(Family.ZIMAGE, factor = 3.0), 1e-9)
        assertEquals(1.15, ComfySample.shift(Family.FLUX1, exponent = 1.15), 1e-9)
        assertEquals(kotlin.math.exp(1.15), ComfySample.shift(Family.ZIMAGE, exponent = 1.15), 1e-9)
    }

    /** ⭐ What `list_models` tells for KSampler is what KSampler takes. */
    @Test fun everyModelsOwnSamplerHasComfysNames() {
        for (s in com.abrah.nightmare.ModelCatalog.all.filter { !it.matte && it.family != Family.WAN }) {
            val (sampler, schedule) = ComfySamplers.ofModel(s)
            assertTrue("${s.id}: $sampler", sampler in ComfySamplers.samplers(s.family))
            assertTrue("${s.id}: $schedule", schedule in ComfySamplers.SCHEDULERS)
        }
        assertEquals("euler" to "simple", ComfySamplers.ofModel(com.abrah.nightmare.ModelCatalog.byId("krea2_turbo")!!))
    }

    @Test fun aScheduleIsTheEnginesOrItsNormalOneAndSaid() {
        fun c(f: Family, sampler: String, schedule: String) = ComfySamplers.choose(f, sampler, schedule)
        assertEquals("euler_beta57", c(Family.ZIMAGE, "euler", "beta57")!!.scheduler)
        assertEquals(null, c(Family.ZIMAGE, "euler", "beta57")!!.note)
        assertEquals("dpm_karras", c(Family.SD15, "dpmpp_2m", "karras")!!.scheduler)
        c(Family.SD15, "dpmpp_2m", "beta")!!.let { assertEquals("dpm", it.scheduler); assertTrue(it.note!!, "no \"beta\" schedule" in it.note!!) }
        assertEquals(null, c(Family.SD15, "uni_pc", "normal"))
        // Every sampler and schedule that is listed comes to something its engine lists.
        for (f in Family.entries.filter { it != Family.WAN }) for (s in ComfySamplers.samplers(f)) for (k in ComfySamplers.SCHEDULERS) {
            val got = c(f, s, k) ?: throw AssertionError("$f $s $k")
            assertTrue("$f $s $k: ${got.scheduler}", got.scheduler in ModelCatalog.schedulersFor(f))
        }
    }

    @Test fun namesAreMatchedWithoutGuessing() {
        val phone = FakePhone()
        fun m(s: String) = ComfyNames.model(phone, s)?.value?.id
        assertEquals("z_image_turbo", m("z_image_turbo_bf16.safetensors"))
        assertEquals("flux2_klein_4b", m("flux-2-klein-4b-fp8.safetensors"))
        assertEquals("flux2_klein_9b", m("FLUX2/flux-2-klein-9b.safetensors"))
        assertEquals("krea2_turbo", m("krea2_turbo_fp8_scaled.safetensors"))
        assertEquals("flux1_dev", m("flux1-dev.safetensors"))
        assertEquals("qwen_image_2_1", m("qwen_image_2.1_fp8.safetensors"))
        assertEquals("qwen_image_2_1_turbo", m("qwen_image_2.1_turbo_bf16.safetensors"))
        assertEquals(null, m("flux-2-klein-base-4b.safetensors"))
        assertEquals(null, m("v1-5-pruned-emaonly.safetensors"))
    }
}
