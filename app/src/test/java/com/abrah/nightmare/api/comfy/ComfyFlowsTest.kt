package com.abrah.nightmare.api.comfy

import android.graphics.Bitmap
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.Executor
import com.abrah.nightmare.Family
import com.abrah.nightmare.Graph
import com.abrah.nightmare.GraphRun
import com.abrah.nightmare.ImageStore
import com.abrah.nightmare.LoraLibrary
import com.abrah.nightmare.MaskOp
import com.abrah.nightmare.MaskState
import com.abrah.nightmare.MaskStrokeData
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.NodeCache
import com.abrah.nightmare.SelectedModel
import com.abrah.nightmare.V1_MODEL
import com.abrah.nightmare.Value
import com.abrah.nightmare.canvas.COMFY_CHARACTER
import com.abrah.nightmare.canvas.COMFY_CONTROL
import com.abrah.nightmare.canvas.COMFY_CUTOUT
import com.abrah.nightmare.canvas.COMFY_EDIT
import com.abrah.nightmare.canvas.COMFY_I2I
import com.abrah.nightmare.canvas.COMFY_INPAINT
import com.abrah.nightmare.canvas.COMFY_LORA
import com.abrah.nightmare.canvas.COMFY_PARTS
import com.abrah.nightmare.canvas.COMFY_UPSCALE
import com.abrah.nightmare.canvas.OFFERED_RECIPES
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.comfyMusicWorkflow
import com.abrah.nightmare.canvas.comfyPictureToVideoWorkflow
import com.abrah.nightmare.canvas.comfyPointedAt
import com.abrah.nightmare.canvas.comfyPromptKey
import com.abrah.nightmare.canvas.comfyPrompts
import com.abrah.nightmare.canvas.comfyReferenceVideoWorkflow
import com.abrah.nightmare.canvas.comfyVideoFor
import com.abrah.nightmare.canvas.comfyVideoWorkflow
import com.abrah.nightmare.canvas.layout
import com.abrah.nightmare.canvas.runsOn
import com.abrah.nightmare.music.MusicModel
import com.abrah.nightmare.music.MusicNode
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

/**
 * ⭐⭐ The recommended flows of ComfyUI's nodes (`ComfyFlows.kt`), each run as it is opened: a picture picked, a mask painted where one is
 * asked for, nothing else set. [FakePhone] is the engine, and its jobs are what is looked at.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComfyFlowsTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val images = ImageStore()
    private var fake = FakePhone(ModelCatalog.all.filter { !it.matte }, loraFiles = mapOf("a.safetensors" to LoraLibrary.Base.OTHER, "z.safetensors" to LoraLibrary.Base.ZIMAGE))
    private val photo = Uri.parse("content://picked/photo.png")

    private inner class OnCanvas : ComfyPhone by fake, CanvasPhone {
        override fun picture(id: String): Pix? = images.get(id)?.let { b ->
            Pix(b.width, b.height, IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }, false)
        }
        override fun keep(p: Pix) = Value.Image(images.put(Bitmap.createBitmap(p.argb, p.w, p.h, Bitmap.Config.ARGB_8888)), p.w, p.h)
        override fun shown(c: ClipFile) = Value.Video(c.path, c.frames, c.w, c.h, images.put(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)))
    }

    @After fun reset() { ComfyCanvas.standIn = null; SelectedModel.set(app, V1_MODEL) }

    private fun pick(w: Int, h: Int) = shadowOf(app.contentResolver).registerInputStreamSupplier(photo) { FakePhone.picture(w, h).inputStream() }

    private fun flow(id: String, model: String): Graph {
        SelectedModel.set(app, model)
        val g = RECIPES.first { it.id == id }.build().graph
        return if ("Load Image" in g.byId) g.withParams("Load Image", mapOf(ComfyCanvas.URI to photo.toString())) else g
    }

    private fun run(g: Graph): GraphRun {
        ComfyCanvas.standIn = { OnCanvas() }
        return runBlocking { Executor(cache = NodeCache(), images = images, types = NODE_TYPES, android = app).run(g) }
    }

    private fun GraphRun.fine(): Value.Image {
        assertNull(runs.joinToString("\n") { "${it.id}: ${it.outcome} ${it.detail}" }, error)
        return (outputs["Save Image"] as Value.Comfy).seen!!
    }

    private val hole = MaskState(listOf(MaskOp.Stroke(MaskStrokeData(listOf(0.4f to 0.5f, 0.6f to 0.5f), 0.2f))), 0f, 0f).encode()

    // ---- the list ---------------------------------------------------------------------------------------------------------

    /** ⭐ The user, 2026-12-27: ComfyUI's flows are what the app recommends; the app's own nodes are kept for what was made with them. */
    @Test fun thePageHoldsComfysFlowsAndTheFacesAlone() {
        assertEquals(COMFY_PARTS, OFFERED_RECIPES.first().id)
        assertEquals("no id twice", RECIPES.size, RECIPES.map { it.id }.toSet().size)
        for (r in OFFERED_RECIPES.filter { it.comfy }) {
            val g = r.build().graph
            assertTrue("${r.id} has one of the app's own nodes", g.nodes.all { ComfyCanvas.has(it.type) })
            assertFalse("${r.id}: the model, its CLIP and its VAE come from three loaders", g.nodes.any { it.type == "comfy.CheckpointLoaderSimple" })
        }
        for (id in listOf("txt2img", "img2img", "inpaint", "swap_t2i", "swap_i2i", "upscale", "flux_edit", "remove_bg", "comfy")) {
            assertTrue("$id is still known", RECIPES.single { it.id == id }.legacy)
        }
    }

    /** ⭐ For every model: what is offered builds, lies without one node on another, and names a model it can run on. */
    @Test fun everyFlowIsLaidOutForEveryKindOfModel() {
        for (spec in ModelCatalog.builtIn.distinctBy { Triple(it.family, it.fill, it.matte) }) {
            SelectedModel.set(app, spec.id)
            for (r in RECIPES.filter { it.comfy }) {
                val w = r.build()
                val all = layout(w, NODE_TYPES)
                for (a in all) for (b in all) if (a.id < b.id) assertTrue(
                    "${r.id} on ${spec.id}: ${a.id} over ${b.id}",
                    a.right <= b.topLeft.x || b.right <= a.topLeft.x || a.bottom <= b.topLeft.y || b.bottom <= a.topLeft.y,
                )
                for (n in w.graph.nodes) for ((port, src) in n.inputs) {
                    val from = NODE_TYPES.getValue(w.graph.byId.getValue(src.node).type)
                    assertTrue("${r.id}: ${n.id}.$port is no port", NODE_TYPES.getValue(n.type).inputsFor(n).any { it.name == port })
                    assertTrue("${r.id}: ${src.node} gives no ${src.port}", from.outputs.any { it.name == src.port })
                }
                val named = w.graph.byId["Load Diffusion Model"]?.params?.get("unet_name")?.ifBlank { null }
                if (named != null && named != MusicModel.ID) assertNotNull("${r.id} on ${spec.id}: $named", ModelCatalog.byId(named))
            }
        }
    }

    @Test fun useOffersAModelTheFlowsItRuns() {
        fun offered(id: String) = OFFERED_RECIPES.filter { it.comfy && it.runsOn(ModelCatalog.byId(id)!!) }.map { it.id }.toSet()
        assertEquals(setOf(COMFY_PARTS, COMFY_LORA, COMFY_I2I, COMFY_INPAINT), offered("z_image_turbo"))
        assertEquals("a Fill model fills holes and nothing else", setOf(COMFY_INPAINT), offered(ModelCatalog.FLUX1_FILL))
        assertTrue(COMFY_INPAINT in offered("flux2_klein_4b") && COMFY_EDIT in offered("flux2_klein_4b"))
        assertTrue(COMFY_CONTROL in offered("absolutereality_swap") && COMFY_CONTROL !in offered("anythingv5"))
        assertEquals(setOf(COMFY_CUTOUT), offered(ModelCatalog.RMBG3))
    }

    // ---- clips and songs ----------------------------------------------------------------------------------------------------

    private fun GraphRun.clip(node: String = "Save Video"): Value.Video {
        assertNull(runs.joinToString("\n") { "${it.id}: ${it.outcome} ${it.detail}" }, error)
        return outputs[node] as Value.Video
    }

    /** ⭐ For every video model: each flow it can be laid out for makes one clip of its own size and length, and nothing is said about it. */
    @Test fun everyVideoModelHasItsFlow() {
        pick(1500, 1000)
        fake = FakePhone(ModelCatalog.video + ModelCatalog.byId("krea2_turbo")!!)
        SelectedModel.set(app, "krea2_turbo")
        val flows = listOf(ModelCatalog.WAN22, ModelCatalog.WAN21_NSFW13, ModelCatalog.MINIMAX_H3).map { it to comfyVideoWorkflow(false, it) } +
            listOf(ModelCatalog.WAN22, ModelCatalog.WAN22_A14B_I2V, ModelCatalog.MINIMAX_H3).map { it to comfyVideoWorkflow(true, it) } +
            (ModelCatalog.MINIMAX_H3_REF to comfyReferenceVideoWorkflow()) + (ModelCatalog.WAN22_A14B_I2V to comfyPictureToVideoWorkflow())
        for ((spec, w) in flows) {
            fake.clips.clear(); fake.jobs.clear()
            val photoIn = "Load Image" in w.graph.byId
            val g = if (photoIn) w.graph.withParams("Load Image", mapOf(ComfyCanvas.URI to photo.toString())) else w.graph
            val v = run(g).clip()
            val j = fake.clips.single()
            assertEquals(spec.id, j.spec.id)
            assertEquals(ComfyClips.opening(spec), j.frames)
            assertEquals(j.width to j.height, v.w to v.h)
            assertTrue(j.prompt.isNotBlank())
            if (photoIn && spec.id != ModelCatalog.MINIMAX_H3_REF.id) assertEquals("${spec.id}: the photo's shape", 1.5, j.width.toDouble() / j.height, 0.12)
            assertEquals("${spec.id}: nothing to say", emptyList<String>(), notes(g))
        }
        assertEquals("one prompt for the picture and the clip", fake.jobs.last().prompt, fake.clips.last().prompt)
        assertNotNull(fake.clips.last().start)
    }

    /** What the plan of [g] says about it. */
    private fun notes(g: Graph): List<String> {
        val said = ArrayList<String>()
        ComfyCanvas.standIn = { OnCanvas() }
        runBlocking { Executor(cache = NodeCache(), images = images, types = NODE_TYPES, android = app).run(g, onLog = { id, text -> said += "$id: $text" }) }
        return said
    }

    @Test fun aSongFromTheMusicFlow() {
        fake = FakePhone(ModelCatalog.byId("krea2_turbo")!!.let(::listOf)).apply { songs = listOf(ComfySong(MusicNode.TURBO, "acestep15_turbo", "ACE-Step 1.5", true)) }
        run(comfyMusicWorkflow().graph).clip("Save Audio (Advanced)")
        val j = fake.sung.single()
        assertEquals(MusicNode.DEFAULT_SECONDS.toInt(), j.seconds)
        assertTrue(j.style.isNotBlank() && j.lyrics.isNotBlank() && j.mp3)
    }

    @Test fun aModelThatIsNotThereIsSaidByItsName() {
        fake = FakePhone("krea2_turbo")
        SelectedModel.set(app, "krea2_turbo")
        val r = run(comfyVideoWorkflow(false, ModelCatalog.WAN22).graph)
        assertTrue(r.runs.joinToString("\n") { it.detail }, r.runs.any { it.id == "Load Diffusion Model" && ModelCatalog.WAN22.label in it.detail })
        val s = run(comfyMusicWorkflow().graph)
        assertTrue(s.runs.joinToString("\n") { it.detail }, s.runs.any { "ACE-Step" in it.detail })
        assertTrue(fake.clips.isEmpty() && fake.jobs.isEmpty())
    }

    /** ⭐ Use on another video model lays the flow out for it, and keeps what was written. */
    @Test fun useLaysTheFlowOutForAnotherModel() {
        val w = comfyVideoWorkflow(false, ModelCatalog.WAN22)
        assertNull(comfyVideoFor(w, false, ModelCatalog.WAN22))
        val h3 = comfyVideoFor(w, false, ModelCatalog.MINIMAX_H3)!!
        assertTrue("its own opening prompt", comfyPrompts(h3.graph).first!!.params.getValue("prompt") == comfyPrompts(comfyVideoWorkflow(false, ModelCatalog.MINIMAX_H3).graph).first!!.params["prompt"])
        val mine = w.copy(graph = w.graph.withParam("Positive", "text", "my own words"))
        val a = comfyVideoFor(mine, false, ModelCatalog.MINIMAX_H3)!!
        assertEquals("my own words", comfyPrompts(a.graph).first!!.let { it.params[comfyPromptKey(it)] })
        // ⭐ A picture model chosen for the flow with two changes the picture's part alone.
        SelectedModel.set(app, "krea2_turbo")
        val two = comfyPictureToVideoWorkflow().graph
        assertEquals("Prompt", comfyPrompts(two).first!!.id)
        val set = comfyPointedAt(two, ModelCatalog.byId("z_image_turbo")!!)
        assertTrue("${set.keys}", "Load Diffusion Model" in set && "KSampler" in set && "KSampler 2" !in set && "Load CLIP 2" !in set && "Load VAE 2" !in set)
        assertTrue("a picture model is nothing to a video flow", comfyPointedAt(w.graph, ModelCatalog.byId("z_image_turbo")!!).isEmpty())
    }

    /** ⭐ The numbers of a flow laid out before any model was there: the first model's, but never one somebody set. */
    @Test fun theFirstModelBringsItsNumbers() {
        val was = ModelCatalog.byId(com.abrah.nightmare.V1_MODEL)!!
        val krea = ModelCatalog.byId("krea2_turbo")!!
        SelectedModel.set(app, was.id)
        val g = com.abrah.nightmare.canvas.comfyPartsWorkflow().graph
        val set = com.abrah.nightmare.canvas.comfyFirstModel(g, was, krea)
        assertEquals(mapOf("steps" to krea.steps.toString(), "cfg" to "1"), set["KSampler"])
        assertEquals(mapOf("width" to krea.bornAt.width.toString(), "height" to krea.bornAt.height.toString()), set["Empty Latent Image"])
        val mine = g.withParam("KSampler", "steps", "12").withParam("Empty Latent Image", "width", "640")
        assertEquals(emptyMap<String, Any>(), com.abrah.nightmare.canvas.comfyFirstModel(mine, was, krea))
        assertEquals("the stand-in itself", emptyMap<String, Any>(), com.abrah.nightmare.canvas.comfyFirstModel(g, was, was))
    }

    // ---- each of them, run --------------------------------------------------------------------------------------------------

    @Test fun textToImageAndWithALora() {
        val a = run(flow(COMFY_PARTS, "z_image_turbo")).fine()
        assertEquals(1024 to 1024, a.w to a.h)
        assertEquals(emptyList<LoraUse>(), fake.jobs.single().loras)
        run(flow(COMFY_LORA, "z_image_turbo")).fine()
        // ⚠ Not the first of the folder, which is another network's.
        assertEquals(listOf(LoraUse("z.safetensors", 1.0)), fake.jobs.last().loras)
    }

    @Test fun imageToImageStartsFromThePhotoAtTheModelsSize() {
        pick(3000, 2000)
        run(flow(COMFY_I2I, "krea2_turbo")).fine()
        val j = fake.jobs.single()
        assertEquals("krea2_turbo", j.spec.id)
        // ⚠ By whole steps: 8 of them at 0.65 start at five eighths ([ComfySample.passFor]).
        assertEquals(0.65, j.denoise, 0.05)
        val px = j.image!!.w.toLong() * j.image!!.h
        assertTrue("${j.image!!.w}x${j.image!!.h}", px in 900_000..1_200_000 && kotlin.math.abs(j.image!!.w * 2 - j.image!!.h * 3) < 40)
    }

    @Test fun aPaintedMaskIsWhatIsRedrawn() {
        pick(640, 480)
        for (model in listOf("anythingv5", "flux2_klein_4b", ModelCatalog.FLUX1_FILL)) {
            fake.jobs.clear()
            val g = flow(COMFY_INPAINT, model)
            val none = run(g)
            assertNotNull("$model: nothing painted", none.error)
            assertTrue(fake.jobs.isEmpty())
            val out = run(g.withParams("Load Image", mapOf(ComfyCanvas.MASK to hole))).fine()
            assertEquals("$model: the photo's own size", 640 to 480, out.w to out.h)
            val m = fake.jobs.single().mask!!
            assertTrue("$model: the middle", m.v[m.h / 2 * m.w + m.w / 2] > 0.9f)
            assertEquals("$model: the corner", 0f, m.v[0], 0.01f)
        }
    }

    @Test fun theControlNetReadsThePhotosEdges() {
        pick(512, 512)
        run(flow(COMFY_CONTROL, "absolutereality_swap")).fine()
        assertEquals("canny" to 0.9, fake.jobs.single().control!!.let { it.type to it.strength })
        fake.jobs.clear()
        run(flow(COMFY_CONTROL, "krea2_turbo")).fine()
        assertEquals("a model that takes none gives way to one that does", Family.SD15_SWAP, fake.jobs.single().spec.family)
    }

    @Test fun upscaling() {
        pick(500, 400)
        val v = run(flow(COMFY_UPSCALE, "krea2_turbo")).fine()
        assertEquals(2000 to 1600, v.w to v.h)
        // ⭐ A phone's own photo: refused before, now as large as the phone makes one.
        pick(4000, 3000)
        val big = run(flow(COMFY_UPSCALE, "krea2_turbo"))
        assertEquals(4096 to 3072, big.fine().let { it.w to it.h })
        assertEquals(2048 to 1536, fake.upscaled.last().first.let { it.w to it.h })
    }

    @Test fun anEditReadsThePhotoAndKeepsItsShape() {
        pick(1536, 1024)
        for (model in listOf("flux2_klein_4b", "qwen_image_21", "z_image_turbo").filter { ModelCatalog.byId(it) != null }) {
            fake.jobs.clear()
            val v = run(flow(COMFY_EDIT, model)).fine()
            val j = fake.jobs.single()
            assertTrue("$model: ${j.spec.id}", j.spec.family.edit)
            assertTrue("$model: no picture was read", j.image != null || j.references.isNotEmpty())
            assertEquals("$model: made anew", 1.0, j.denoise, 1e-9)
            assertTrue("$model: ${v.w}x${v.h}", v.w > v.h)
        }
    }

    @Test fun theSubjectIsCutOut() {
        pick(400, 300)
        val v = run(flow(COMFY_CUTOUT, "krea2_turbo")).fine()
        val b = images.get(v.id)!!
        assertEquals(400 to 300, b.width to b.height)
        assertEquals("the subject stays", 255, b.getPixel(200, 150) ushr 24)
        assertEquals("the rest is clear", 0, b.getPixel(5, 5) ushr 24)
        assertTrue(fake.jobs.isEmpty())
    }

    @Test fun aCharacterIsDrawnByAnima() {
        pick(512, 768)
        run(flow(COMFY_CHARACTER, "krea2_turbo")).fine()
        val j = fake.jobs.single()
        assertEquals(Family.ANIMA_DIT, j.spec.family)
        assertNull("it is no picture to start from", j.image)
        assertEquals(1, j.references.size)
        fake.snapRef = false
        fake.jobs.clear()
        assertNotNull("SnapRef is not installed", run(flow(COMFY_CHARACTER, "krea2_turbo").withParams("KSampler", mapOf("seed" to "9"))).error)
        assertTrue(fake.jobs.isEmpty())
    }

    // ---- once it is open --------------------------------------------------------------------------------------------------

    @Test fun useOnAModelSetsTheLoaderAndTheNumbersThatGoWithIt() {
        val g = flow(COMFY_I2I, "krea2_turbo").withParams("KSampler", mapOf("steps" to "11"))
        assertEquals("already on it", emptyMap<String, Any>(), comfyPointedAt(g, ModelCatalog.byId("krea2_turbo")!!))
        val sd = ModelCatalog.byId("anythingv5")!!
        val set = comfyPointedAt(g, sd)
        assertEquals("anythingv5", set["Load Diffusion Model"]!!["unet_name"])
        assertEquals(sd.steps.toString(), set["KSampler"]!!["steps"])
        assertEquals("0.25", set["Scale Image to Total Pixels"]!!["megapixels"])
        assertFalse("the photo's size stays wired", "Empty Latent Image" in comfyPointedAt(flow(COMFY_EDIT, "flux2_klein_4b"), ModelCatalog.byId("flux2_klein_9b") ?: sd))
    }

    @Test fun theTwoTextsAreFoundThroughWhatStandsBetween() {
        for (id in listOf(COMFY_PARTS, COMFY_CONTROL, COMFY_CHARACTER, COMFY_INPAINT)) {
            val (p, n) = comfyPrompts(flow(id, "anythingv5"))
            assertEquals(id, "Positive" to "Negative", p?.id to n?.id)
        }
        val (p, n) = comfyPrompts(flow(COMFY_EDIT, "flux2_klein_4b"))
        assertEquals("a prompt zeroed out is no negative", "Positive" to null, p?.id to n?.id)
        assertEquals(null to null, comfyPrompts(flow(COMFY_UPSCALE, "krea2_turbo")).let { it.first?.id to it.second?.id })
    }
}
