package com.abrah.nightmare.api.comfy

import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.HarnessViewModel
import com.abrah.nightmare.NodeCtx
import com.abrah.nightmare.R
import com.abrah.nightmare.Value
import com.abrah.nightmare.canvas.COMFY
import com.abrah.nightmare.canvas.RECIPES
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

/** ⭐ The app's own Run on a flow of ComfyUI's nodes ([HarnessViewModel.runCanvas]), with [FakePhone] as the engine. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComfyRunButtonTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val fake = FakePhone("krea2_turbo", "z_image_turbo")
    private lateinit var vm: HarnessViewModel
    private var estimate: ByteArray? = null

    /** ⚠ The engine waits at a step until the test has seen its frame: a fixed time was too short in a full run (2026-12-27). */
    private val seen = java.util.concurrent.CountDownLatch(1)

    private inner class OnCanvas(private val ctx: NodeCtx) : ComfyPhone by fake, CanvasPhone {
        override fun picture(id: String): Pix? = null
        override fun keep(p: Pix) = Value.Image(ctx.images.put(Bitmap.createBitmap(p.argb, p.w, p.h, Bitmap.Config.ARGB_8888)), p.w, p.h)
        override fun render(job: RenderJob, on: RenderEvents): Pix = fake.render(job, object : RenderEvents by on {
            override fun progress(step: Int, total: Int) { on.progress(step, total + 1); estimate?.let { on.preview(it); seen.await(10, TimeUnit.SECONDS) } }
        })
    }

    @Before fun start() { ComfyCanvas.standIn = { OnCanvas(it) }; ComfyCanvas.standInLists = fake; vm = HarnessViewModel(app) }
    @After fun stop() { vm.viewModelScope.cancel(); ComfyCanvas.standIn = null; ComfyCanvas.standInLists = null }

    private fun until(what: String, done: () -> Boolean) {
        repeat(400) {
            shadowOf(Looper.getMainLooper()).idleFor(25, TimeUnit.MILLISECONDS)
            if (done()) return
            Thread.sleep(10)
        }
        throw AssertionError("$what: never. ${vm.runError}")
    }

    private fun set(id: String, vararg p: Pair<String, String>) = vm.editCanvas { it.setParams(id, mapOf(*p)) }
    private fun param(id: String, name: String) = vm.canvas.workflow.graph.byId.getValue(id).params[name]

    private fun open() {
        vm.openRecipe(RECIPES.first { it.id == COMFY })
        until("the flow opens") { "KSampler" in vm.canvas.workflow.graph.byId }
        set("Load Checkpoint", "ckpt_name" to "krea2_turbo")
        set("KSampler", "seed" to "5", "steps" to "2", "cfg" to "1")
    }

    /** ⭐ A fresh install opens the page before any model is there: the first one lands in its loaders, with its own numbers (2026-12-28). */
    @Test
    fun theFirstModelFillsTheFlowThatWasOpenWithoutOne() {
        ComfyCanvas.standInLists = FakePhone(emptyList())
        vm.openRecipe(RECIPES.first { it.id == com.abrah.nightmare.canvas.COMFY_START })
        until("the flow opens") { "Load Diffusion Model" in vm.canvas.workflow.graph.byId }
        until("what needs no model is filled") { param("KSampler", "sampler_name") == "euler" }
        // ⚠ Long enough for the lists to be asked, and to have had nothing: that was the state they stayed in.
        // ⚠ The notices are the screen's work in the app; without them nobody had asked yet, and this passed with the fault in.
        repeat(20) { Snapshot.sendApplyNotifications(); shadowOf(Looper.getMainLooper()).idleFor(25, TimeUnit.MILLISECONDS); Thread.sleep(10) }
        assertTrue("no model yet", param("Load Diffusion Model", "unet_name").isNullOrBlank())
        assertEquals("the stand-in's numbers", "20", param("KSampler", "steps"))
        set("Positive", "text" to "my own words")

        ComfyCanvas.standInLists = fake
        val spec = com.abrah.nightmare.ModelCatalog.byId("krea2_turbo")!!
        vm.modelRows = listOf(com.abrah.nightmare.ui.ModelRow(spec, installed = true, selected = true))
        Snapshot.sendApplyNotifications()
        until("the model lands in the loader") { param("Load Diffusion Model", "unet_name") == "krea2_turbo" }
        until("and its own files") { !param("Load CLIP", "clip_name").isNullOrBlank() && !param("Load VAE", "vae_name").isNullOrBlank() }
        assertEquals(spec.steps.toString() to "1", param("KSampler", "steps") to param("KSampler", "cfg"))
        assertEquals(spec.bornAt.width.toString() to spec.bornAt.height.toString(), param("Empty Latent Image", "width") to param("Empty Latent Image", "height"))
        assertEquals("my own words", param("Positive", "text"))
    }

    /** ⭐ The run bar's mode is the loader's model, and follows it to another. */
    @Test
    fun theRunModeIsTheLoadersModel() {
        open()
        assertEquals("krea2_turbo", vm.runOnSpec?.id)
        set("Load Checkpoint", "ckpt_name" to "z_image_turbo")
        assertEquals("z_image_turbo", vm.runOnSpec?.id)
        set("Load Checkpoint", "ckpt_name" to "absolutereality")
        assertNull("SD 1.5 has one route", vm.runOnSpec)
    }

    @Test
    fun runKeepsThePictureAndRollsTheSeed() {
        open()
        until("an empty list starts on its first") { param("KSampler", "sampler_name") == "euler" }
        assertNull("not refused", vm.runCanvas())
        until("the picture is on Save Image") { vm.canvas.rendered["Save Image"] != null && !vm.busy }
        assertNull(vm.runError)
        assertEquals(1, fake.jobs.size)
        val id = vm.canvas.rendered["Save Image"]
        until("Save Image saves without being asked") { vm.kept.any { it.imageId == id } }
        val kept = vm.kept.first { it.imageId == id }
        assertEquals("the seed that made it, not the next one", "5", kept.seed?.toString())
        until("the seed is another one for the next Run") { param("KSampler", "seed") != "5" }
        assertNotEquals("0", param("KSampler", "seed"))
    }

    /** ⭐ As in ComfyUI: the picture forms on the KSampler itself, and on the node that will show it; the sampler's goes with the run. */
    @Test
    fun thePictureFormsOnTheSampler() {
        open()
        until("the list's first") { param("KSampler", "sampler_name") == "euler" }
        estimate = java.io.ByteArrayOutputStream().also {
            Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 90, it)
        }.toByteArray()
        vm.runCanvas()
        until("a frame on both") { vm.canvas.previews["KSampler"] != null && vm.canvas.previews["KSampler"] == vm.canvas.previews["Save Image"] }
        val (w, h) = listOf("width", "height").map { param("Empty Latent Image", it)!!.toFloat() }
        assertEquals("the picture's own shape", w / h, vm.canvas.previews.getValue("KSampler").second, 0.02f)
        seen.countDown()
        until("the end") { vm.canvas.rendered["Save Image"] != null && !vm.busy }
        assertNull("the noise does not stay on the sampler", vm.canvas.previews["KSampler"])
        assertEquals(vm.canvas.rendered["Save Image"], vm.canvas.previews["Save Image"]?.first)
    }

    /** ⭐ ComfyUI's own Krea 2 template, as its page saves it: opened, run, and refused only once the node that is not here is really used. */
    @Test
    fun anOpenedTemplateRunsWithoutTheNodeItDoesNotUse() {
        val uri = android.net.Uri.parse("content://picked/krea2.json")
        val flow = javaClass.getResource("/comfy-templates/web/image_krea2_turbo_t2i.json")!!.readBytes()
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { flow.inputStream() }
        vm.importWorkflow(uri)
        until("the import") { vm.currentWorkflowName != null }
        val g = vm.canvas.workflow.graph
        assertEquals(listOf("TextGenerateV2") to emptyList<String>(), vm.importReport!!.let { it.nodes to it.spare })
        val sampler = g.nodes.first { it.type == "comfy.KSampler" }.id
        val save = g.nodes.first { it.type == "comfy.SaveImage" }.id
        set(sampler, "steps" to "2")
        // As it comes, its prompt writer is on: refused, with the switch to turn off by name.
        vm.runCanvas()
        until("the refusal") { vm.runError != null && !vm.busy }
        val (lever, on) = vm.importReport!!.around!!
        assertEquals(false, on)
        assertEquals(app.getString(R.string.comfy_missing_nodes, "TextGenerateV2") + " " + app.getString(R.string.comfy_switch_off, lever.id), vm.runError)
        assertTrue(fake.jobs.isEmpty())
        set(lever.id, "value" to "false")
        vm.runCanvas()
        until("the picture") { vm.canvas.rendered[save] != null && !vm.busy }
        assertNull(vm.runError)
        assertEquals(1, fake.jobs.size)
        assertEquals("$lever", "comfy.PrimitiveBoolean", lever.type)
        assertTrue("the model it draws with, not the one picked before: ${vm.modelLabel}", "Krea" in vm.modelLabel)
        // The LoRA of the template is not here either: nobody asks for it until its switch is on.
        assertTrue("${vm.importReport!!.files}", vm.importReport!!.files.none { "darkbrush" in it })
        set(g.nodes.first { it.type == "comfy.PrimitiveBoolean" && it.id != lever.id }.id, "value" to "true")
        vm.runCanvas()
        until("the refusal of the LoRA") { vm.runError != null && !vm.busy }
        assertEquals(app.getString(R.string.comfy_missing_files, "krea2_darkbrush.safetensors"), vm.runError)
        assertEquals(1, fake.jobs.size)
        assertTrue("the node stays on the canvas", vm.canvas.workflow.graph.nodes.any { it.type == "comfy.TextGenerateV2" })
    }

    @Test
    fun aFlowWithNothingToShowSaysSo() {
        open()
        vm.editCanvas { s -> s.copy(workflow = s.workflow.copy(graph = s.workflow.graph.let { g -> g.copy(nodes = g.nodes.filterNot { it.id == "Save Image" }) })) }
        vm.runCanvas()
        until("the refusal") { vm.runError != null }
        assertEquals(app.getString(R.string.comfy_needs_sink), vm.runError)
        assertTrue(fake.jobs.isEmpty())
    }

    @Test
    fun aMissingWireIsMarkedOnItsNode() {
        open()
        vm.editCanvas { s -> s.copy(workflow = s.workflow.copy(graph = s.workflow.graph.disconnected("KSampler", "latent_image"))) }
        vm.runCanvas()
        until("the run ends") { vm.runError != null && !vm.busy }
        assertTrue(vm.runError!!, vm.runError!!.contains("latent_image"))
        assertEquals(setOf("KSampler"), vm.canvasStatus.filterValues { it.outcome == com.abrah.nightmare.Outcome.FAILED }.keys)
    }
}
