package com.abrah.nightmare.api.comfy

import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.Executor
import com.abrah.nightmare.Graph
import com.abrah.nightmare.GraphRun
import com.abrah.nightmare.ImageStore
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.Node
import com.abrah.nightmare.NodeCache
import com.abrah.nightmare.Outcome
import com.abrah.nightmare.Source
import com.abrah.nightmare.Value
import com.abrah.nightmare.canvas.badNodeId
import com.abrah.nightmare.canvas.comfyPartsWorkflow
import com.abrah.nightmare.canvas.comfyWorkflow
import com.abrah.nightmare.canvas.connectionError
import com.abrah.nightmare.canvas.PortRef
import com.abrah.nightmare.canvas.Pt
import com.abrah.nightmare.canvas.layout
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** ⭐ ComfyUI's nodes on the app's canvas ([ComfyCanvas]): the real [Executor] and [Planner], with [FakePhone] as the engine. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComfyCanvasTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val images = ImageStore()
    private val fake = FakePhone("krea2_turbo", "z_image_turbo")

    private inner class OnCanvas : ComfyPhone by fake, CanvasPhone {
        override fun picture(id: String): Pix? = images.get(id)?.let { b ->
            Pix(b.width, b.height, IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }, false)
        }
        override fun keep(p: Pix) = Value.Image(images.put(Bitmap.createBitmap(p.argb, p.w, p.h, Bitmap.Config.ARGB_8888)), p.w, p.h)
    }

    @Before fun fakePhone() { ComfyCanvas.standIn = { OnCanvas() } }
    @After fun realPhone() { ComfyCanvas.standIn = null }

    private val executor = Executor(cache = NodeCache(), images = images, types = NODE_TYPES, android = app)
    private val events = ArrayList<String>()

    private fun run(g: Graph): GraphRun = runBlocking {
        events.clear()
        executor.run(
            g, onStart = { id, _ -> events += "start $id" }, onNode = { events += "${it.outcome} ${it.id}" },
            onProgress = { id, s, n -> events += "step $id $s/$n" }, onWarn = { id, t -> events += "warn $id $t" },
        )
    }

    private fun node(id: String, cls: String, params: Map<String, String> = emptyMap(), vararg wires: Pair<String, String>) =
        Node(id, ComfyCanvas.PREFIX + cls, params, wires.associate { (to, from) -> to to Source.parse(from) })

    private fun GraphRun.of(id: String) = runs.single { it.id == id }
    private fun Graph.with(id: String, vararg p: Pair<String, String>) = withParams(id, mapOf(*p))

    // ---- the nodes ----------------------------------------------------------------------------------------------------

    @Test fun everyNodeOfTheApiIsOnTheCanvas() {
        assertEquals(ComfyNodes.ALL.keys - "SaveImageWebsocket", ComfyCanvas.TYPES.map { it.def.cls }.toSet())
        for (t in ComfyCanvas.TYPES) {
            assertEquals(t, NODE_TYPES[t.name])
            assertEquals(t.def.title, t.paletteName)
            assertEquals("${t.name}: one name for each output", t.outputs.size, t.outputs.map { it.name }.toSet().size)
            assertEquals("${t.name}: one name for each input", t.inputs.size, t.inputs.map { it.name }.toSet().size)
            assertFalse(t.name, badNodeId(t.defaultId) || Source.SEP in t.defaultId)
            assertTrue(t.name, t.outputs.none { Source.SEP in it.name } && t.inputs.none { Source.SEP in it.name })
            // ⚠ A widget with no default would fail the run before the plan can say what is missing.
            assertTrue(t.name, t.widgets.all { it.default != null })
        }
    }

    @Test fun theyHaveComfysInputsAndDefaults() {
        val k = ComfyCanvas.of("comfy.KSampler")!!
        val n = Node("k", k.name)
        assertEquals(listOf("model", "positive", "negative", "latent_image"), k.inputsFor(n).map { it.name })
        assertEquals(listOf("seed", "steps", "cfg", "sampler_name", "scheduler", "denoise"), k.settings(n).map { it.key })
        assertEquals("20", k.widgets.first { it.name == "steps" }.default)
        assertEquals("8", k.widgets.first { it.name == "cfg" }.default)
        assertEquals(listOf("MODEL", "CLIP", "VAE"), ComfyCanvas.of("comfy.CheckpointLoaderSimple")!!.outputs.map { it.name })
        assertEquals(listOf("IMAGE", "MASK"), ComfyCanvas.of("comfy.LoadImage")!!.outputs.map { it.name })
    }

    @Test fun portsGrowAndSettingsBecomePorts() {
        val batch = ComfyCanvas.of("comfy.BatchImagesNode")!!
        assertEquals(listOf("images.image0"), batch.inputsFor(Node("b", batch.name)).map { it.name })
        assertEquals(
            listOf("images.image0", "images.image1", "images.image2"),
            batch.inputsFor(Node("b", batch.name, inputs = mapOf("images.image1" to Source("a")))).map { it.name },
        )
        val k = ComfyCanvas.of("comfy.KSampler")!!
        val on = Node("k", k.name, mapOf(ComfyCanvas.AS_PORTS to k.withPort(Node("k", k.name), "steps", true)))
        assertTrue(k.inputsFor(on).any { it.name == "steps" })
        assertEquals("", k.withPort(on, "steps", false))
        assertTrue("a port is no line in the body", k.rows(on).none { it.first == "steps" })
    }

    @Test fun wiresFitAsInComfyUI() {
        fun fits(from: String, to: String) = connectionError(
            PortRef("a", com.abrah.nightmare.Port("x", from), false, Pt(0f, 0f)), PortRef("b", com.abrah.nightmare.Port("y", to), true, Pt(0f, 0f)),
        ) == null
        assertTrue(fits("MODEL", "MODEL") && fits("IMAGE", "IMAGE,MASK") && fits("MASK", "*") && fits("INT", "FLOAT") && fits("STRING", "COMBO") && fits("IMAGE", "MEDIA"))
        assertFalse(fits("MODEL", "CLIP") || fits("LATENT", "IMAGE") || fits("IMAGE", "LATENT") || fits("CLIP", "VAE") || fits("PROMPT", "CONDITIONING"))
    }

    // ---- running ------------------------------------------------------------------------------------------------------

    @Test fun theDefaultWorkflowMakesAPicture() {
        val g = comfyWorkflow().graph.with("Load Checkpoint", "ckpt_name" to "krea2_turbo")
            .with("KSampler", "steps" to "4", "cfg" to "1", "seed" to "7").with("Empty Latent Image", "width" to "1024", "height" to "1024")
        val r = run(g)
        assertNull(r.error)
        assertEquals("every node says how it went, once", g.nodes.map { it.id }.toSet(), r.runs.map { it.id }.toSet())
        assertEquals(g.nodes.size, r.runs.size)
        assertTrue(r.runs.all { it.outcome == Outcome.RAN })
        val v = r.outputs["Save Image"] as Value.Comfy
        assertEquals(1024 to 1024, v.seen!!.w to v.seen!!.h)
        assertTrue(v.seen!!.id in images)
        val job = fake.jobs.single()
        assertEquals("krea2_turbo", job.spec.id)
        assertEquals(4, job.steps)
        assertEquals("a red fox sitting in fresh snow, soft morning light", job.prompt)
        // ⭐ The steps are the sampler's, between its start and its end.
        val steps = events.filter { it.startsWith("step ") }
        assertEquals(listOf("step KSampler 1/4", "step KSampler 2/4", "step KSampler 3/4", "step KSampler 4/4"), steps)
        assertTrue(events.indexOf("start KSampler") < events.indexOf(steps.first()) && events.indexOf(steps.last()) < events.indexOf("RAN KSampler"))
    }

    @Test fun theModelItsClipAndItsVaeComeFromThreeLoaders() {
        val g = comfyPartsWorkflow().graph.with("KSampler", "steps" to "2", "cfg" to "1")
        // ⚠ Lists left empty start on the first there is, as ComfyUI's do.
        val clip = fake.parts(PartKind.CLIP).first { p -> p.files.any { it.sign == ComfyNames.QWEN3_4B } }
        val vae = fake.parts(PartKind.VAE).first { p -> p.files.any { it.sign == ComfyNames.VAE_FLUX1 } }
        val r = run(g.with("Load Diffusion Model", "unet_name" to "z_image_turbo").with("Load CLIP", "clip_name" to clip.name).with("Load VAE", "vae_name" to vae.name))
        assertNull(r.error)
        assertEquals("z_image_turbo", fake.jobs.single().spec.id)
        assertNotNull((r.outputs["Save Image"] as Value.Comfy).seen)
    }

    /** ⭐ Load CLIP and Load VAE with nothing chosen read what the chosen model reads, whatever is first in their lists. */
    @Test fun emptyLoadersStartOnTheModelsOwnFiles() {
        for (model in listOf("krea2_turbo", "z_image_turbo")) {
            fake.jobs.clear()
            val r = run(comfyPartsWorkflow().graph.with("Load Diffusion Model", "unet_name" to model).with("KSampler", "steps" to "1", "cfg" to "1"))
            assertNull(r.runs.joinToString("\n") { it.detail }, r.error)
            assertEquals(model, fake.jobs.single().spec.id)
        }
    }

    /** ⭐ What Load CLIP and Load VAE follow another model with. */
    @Test fun everyModelHasItsOwnClipAndVae() {
        val clip = ComfyCanvas.of("comfy.CLIPLoader")!!.input("clip_name")!!
        val vae = ComfyCanvas.of("comfy.VAELoader")!!.input("vae_name")!!
        val a = listOf(clip, vae).map { ComfyCanvas.ownPart(fake, it, "krea2_turbo") }
        val b = listOf(clip, vae).map { ComfyCanvas.ownPart(fake, it, "z_image_turbo") }
        assertTrue("$a $b", a.none { it == null } && b.none { it == null } && a[0] != b[0] && a[1] != b[1])
        assertNull(ComfyCanvas.ownPart(fake, ComfyCanvas.of("comfy.KSampler")!!.input("scheduler")!!, "krea2_turbo"))
    }

    @Test fun anotherRunOfTheSameFlowDrawsNothing() {
        val g = comfyWorkflow().graph.with("Load Checkpoint", "ckpt_name" to "krea2_turbo").with("KSampler", "steps" to "2", "cfg" to "1", "seed" to "7")
        run(g)
        val again = run(g)
        assertEquals(1, fake.jobs.size)
        assertTrue(again.runs.all { it.outcome == Outcome.CACHED })
        assertEquals(g.nodes.size, again.runs.size)
        run(g.with("KSampler", "seed" to "8"))
        assertEquals("another seed is another picture", 2, fake.jobs.size)
    }

    @Test fun whatIsMissingIsMarkedOnItsNodeAndNothingRuns() {
        val g = comfyWorkflow().graph.with("Load Checkpoint", "ckpt_name" to "krea2_turbo").disconnected("KSampler", "latent_image").disconnected("Negative", "clip")
        val r = run(g)
        assertNotNull(r.error)
        assertEquals(Outcome.FAILED, r.of("KSampler").outcome)
        assertTrue(r.of("KSampler").detail.contains("latent_image"))
        assertEquals("both are told at once", Outcome.FAILED, r.of("Negative").outcome)
        assertEquals(Outcome.BLOCKED, r.of("Save Image").outcome)
        assertTrue(fake.jobs.isEmpty())
    }

    @Test fun aRenderThatFailsIsMarkedOnTheSampler() {
        fake.fail = "the engine ran out of memory"
        val r = run(comfyWorkflow().graph.with("Load Checkpoint", "ckpt_name" to "krea2_turbo").with("KSampler", "steps" to "1", "cfg" to "1"))
        val bad = r.runs.filter { it.outcome == Outcome.FAILED }
        assertEquals(1, bad.size)
        assertTrue(bad.single().detail.contains("ran out of memory"))
        assertEquals(Outcome.BLOCKED, r.of("Save Image").outcome)
    }

    @Test fun theAppsOwnNodesReadAndFeedThem() {
        val id = images.put(Bitmap.createBitmap(64, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF336699.toInt()) })
        val given = object : com.abrah.nightmare.NodeType by com.abrah.nightmare.LoadImageNode {
            override val name = "test.given"
            override suspend fun run(ctx: com.abrah.nightmare.NodeCtx, node: Node, inputs: Map<String, Value>): Value = Value.Image(id, 64, 32)
            override suspend fun runPorts(ctx: com.abrah.nightmare.NodeCtx, node: Node, inputs: Map<String, Value>) = mapOf(outputs.single().name to run(ctx, node, inputs))
            override fun effectiveParams(node: Node) = node.params
        }
        val read = object : com.abrah.nightmare.NodeType by com.abrah.nightmare.LoadImageNode {
            override val name = "test.read"
            override val inputs = listOf(com.abrah.nightmare.Port("image", "IMAGE"))
            override suspend fun run(ctx: com.abrah.nightmare.NodeCtx, node: Node, inputs: Map<String, Value>): Value = inputs.getValue("image") as Value.Image
            override suspend fun runPorts(ctx: com.abrah.nightmare.NodeCtx, node: Node, inputs: Map<String, Value>) = mapOf(outputs.single().name to run(ctx, node, inputs))
            override fun effectiveParams(node: Node) = node.params
        }
        val ex = Executor(cache = NodeCache(), images = images, types = NODE_TYPES + (given.name to given) + (read.name to read), android = app)
        val g = Graph(listOf(
            Node("photo", given.name),
            node("half", "ImageScaleBy", mapOf("scale_by" to "0.5", "upscale_method" to "area"), "image" to "photo:image"),
            Node("end", read.name, inputs = mapOf("image" to Source("half", "IMAGE"))),
        ))
        val r = runBlocking { ex.run(g) }
        assertNull(r.error)
        val v = r.outputs["end"] as Value.Image
        assertEquals(32 to 16, v.w to v.h)
        assertEquals(0xFF336699.toInt(), images.get(v.id)!!.getPixel(3, 3))
    }

    @Test fun aNumberCanBeWiredIntoASetting() {
        val base = comfyWorkflow().graph.with("Load Checkpoint", "ckpt_name" to "krea2_turbo").with("KSampler", "cfg" to "1")
        val g = base.copy(nodes = base.nodes + node("n", "PrimitiveInt", mapOf("value" to "3"))).connected("KSampler", "steps", Source("n", "INT"))
        assertNull(run(g).error)
        assertEquals(3, fake.jobs.single().steps)
    }

    @Test fun aBatchGivesEveryPicture() {
        val r = run(comfyWorkflow().graph.with("Load Checkpoint", "ckpt_name" to "krea2_turbo").with("KSampler", "steps" to "1", "cfg" to "1").with("Empty Latent Image", "batch_size" to "3"))
        assertNull(r.error)
        val v = r.outputs["Save Image"] as Value.Comfy
        assertEquals(3, (listOfNotNull(v.seen) + v.also).map { it.id }.toSet().size)
    }

    @Test fun previewAsTextShowsWhatItWasGiven() {
        val r = run(Graph(listOf(node("a", "PrimitiveInt", mapOf("value" to "41")), node("t", "PreviewAny", emptyMap(), "source" to "a:INT"))))
        assertNull(r.error)
        assertEquals("41", (r.outputs["t"] as Value.Comfy).text)
    }

    // ---- around a run ---------------------------------------------------------------------------------------------------

    @Test fun theSeedChangesAfterARunAsAsked() {
        val g = comfyWorkflow().graph
        fun next(control: String, seed: String) = ComfyCanvas.after(g.with("KSampler", "seed" to seed, ComfyCanvas.CONTROL to control)) { 99 }["KSampler"]?.get("seed")
        assertEquals("6", next("increment", "5"))
        assertEquals("4", next("decrement", "5"))
        assertEquals("0", next("decrement", "0"))
        assertEquals("99", next("randomize", "5"))
        assertNull(next("fixed", "5"))
        repeat(50) { assertTrue(ComfyCanvas.after(g)["KSampler"]!!.getValue("seed").toLong() in 1..Int.MAX_VALUE.toLong()) }
    }

    @Test fun aFlowThatShowsNothingIsRefused() {
        val g = comfyWorkflow().graph
        assertFalse(ComfyCanvas.endsNowhere(g, NODE_TYPES))
        assertTrue(ComfyCanvas.endsNowhere(g.copy(nodes = g.nodes.filterNot { it.id == "Save Image" }), NODE_TYPES))
        assertFalse("an Output of the app's own shows it", ComfyCanvas.endsNowhere(
            g.copy(nodes = g.nodes.filterNot { it.id == "Save Image" } + Node("out", "core.output", inputs = mapOf("media" to Source("VAE Decode", "IMAGE")))), NODE_TYPES))
    }

    @Test fun aPictureIsFiledWithItsSeedModelAndPrompt() {
        val f = ComfyCanvas.facts(comfyWorkflow().graph.with("Load Checkpoint", "ckpt_name" to "krea2_turbo").with("KSampler", "seed" to "12"), "Save Image")!!
        assertEquals("12", f.seed)
        assertEquals(com.abrah.nightmare.ModelCatalog.byId("krea2_turbo")!!.label, f.model)
        assertEquals("a red fox sitting in fresh snow, soft morning light", f.prompt)
    }

    @Test fun theNodesShowTheirSettings() {
        val boxes = layout(comfyWorkflow(), NODE_TYPES).associateBy { it.id }
        val k = boxes.getValue("KSampler")
        assertEquals(listOf("seed", ComfyCanvas.CONTROL, "steps", "cfg", "sampler_name", "scheduler", "denoise"), k.rows.map { it.first })
        assertTrue("under the last port", k.rowsTop > k.inputPort(3).y && k.rowsTop + k.rows.size * com.abrah.nightmare.canvas.Sizes.ROW_HEIGHT <= k.bottom)
        assertEquals(listOf("text"), boxes.getValue("Positive").prose!!.fields.map { it.first })
        // ⚠ The ready-made flows are laid out: no node may lie on another.
        for (w in listOf(comfyWorkflow(), comfyPartsWorkflow())) {
            val all = layout(w, NODE_TYPES)
            for (a in all) for (b in all) if (a.id < b.id) {
                assertTrue("${a.id} over ${b.id}", a.right <= b.topLeft.x || b.right <= a.topLeft.x || a.bottom <= b.topLeft.y || b.bottom <= a.topLeft.y)
            }
        }
    }
}
