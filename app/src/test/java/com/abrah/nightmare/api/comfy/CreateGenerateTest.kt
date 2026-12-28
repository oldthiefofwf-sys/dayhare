package com.abrah.nightmare.api.comfy

import android.graphics.Bitmap
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.DitEngine
import com.abrah.nightmare.HarnessViewModel
import com.abrah.nightmare.MainView
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.NodeCtx
import com.abrah.nightmare.Value
import com.abrah.nightmare.create.CreateForm
import com.abrah.nightmare.sparseFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

/** ⭐ The text-to-image page's Generate from the button to the kept picture, with [FakePhone] as the engine. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CreateGenerateTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val spec = ModelCatalog.byId("krea2_turbo")!!
    private val fake = FakePhone(spec.id)
    private lateinit var vm: HarnessViewModel
    private var stepMs = 20L

    /** ⚠ The engine's estimate comes with every step, as a DiT model's does. */
    private inner class OnCanvas(private val ctx: NodeCtx) : ComfyPhone by fake, CanvasPhone {
        override fun picture(id: String): Pix? = null
        override fun keep(p: Pix) = Value.Image(ctx.images.put(Bitmap.createBitmap(p.argb, p.w, p.h, Bitmap.Config.ARGB_8888)), p.w, p.h)
        override fun render(job: RenderJob, on: RenderEvents): Pix = fake.render(job, object : RenderEvents by on {
            override fun progress(step: Int, total: Int) { on.progress(step, total + 1); on.preview(estimate); Thread.sleep(stepMs) }
        })
    }

    private val estimate = ByteArrayOutputStream().also {
        Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF204060.toInt()) }.compress(Bitmap.CompressFormat.JPEG, 90, it)
    }.toByteArray()

    @Before fun start() {
        for (f in spec.files) sparseFile(File(spec.dir(app).apply { mkdirs() }, f.name), f.bytes)
        sparseFile(DitEngine.file(app).also { it.parentFile?.mkdirs() }, DitEngine.FILE_BYTES)
        File(DitEngine.dir(app), ".dit-engine").writeText(DitEngine.URL)
        assertTrue(spec.installed(app))
        ComfyCanvas.standIn = { OnCanvas(it) }
        vm = HarnessViewModel(app)
        vm.create.open()
        vm.create.choose(spec)
        vm.create.edit { it.copy(prompt = "a fox", width = 512, height = 768, steps = 4, seed = 5) }
    }

    @After fun stop() {
        vm.viewModelScope.cancel()
        ComfyCanvas.standIn = null
        spec.dir(app).deleteRecursively()
        DitEngine.dir(app).deleteRecursively()
    }

    private fun until(what: String, done: () -> Boolean) {
        repeat(600) {
            shadowOf(Looper.getMainLooper()).idleFor(25, TimeUnit.MILLISECONDS)
            if (done()) return
            Thread.sleep(10)
        }
        throw AssertionError("$what: never. ${vm.create.error}")
    }

    @Test
    fun generateShowsThePictureComingOutOfTheNoiseAndKeepsIt() {
        val nodes = vm.canvas.workflow
        stepMs = 200
        assertEquals("the app opens here", MainView.CREATE, vm.mainView)
        vm.create.generate()
        val frames = LinkedHashSet<Bitmap>()
        until("the picture") { vm.create.frame?.let { frames += it }; vm.create.shots.isNotEmpty() && !vm.create.generating }
        assertNull(vm.create.error)
        assertTrue("it was seen forming: ${frames.size} frames", frames.size >= 3)
        // ⭐ The first is bare noise, the last nearly the engine's own flat colour.
        val rough = frames.map { b -> IntArray(b.width) { x -> b.getPixel(x, b.height / 2) and 0xFF }.let { row -> row.sumOf { kotlin.math.abs(it - 0x60) } / row.size } }
        assertTrue("clearer and clearer: $rough", rough.zipWithNext().all { (a, b) -> b < a })
        assertNull("the finished one is not covered", vm.create.frame)
        val job = fake.jobs.single()
        assertEquals(listOf(512, 768, 4, 5), listOf(job.width, job.height, job.steps, job.seed))
        assertEquals("a fox", job.prompt)
        val shot = vm.create.shots.single()
        assertEquals(512 to 768, shot.width to shot.height)
        until("it is in Results") { vm.kept.any { it.imageId == shot.imageId } }
        val kept = vm.kept.first { it.imageId == shot.imageId }
        assertEquals("5", kept.seed?.toString())
        assertNotNull("how long it took", com.abrah.nightmare.ui.ResultFilter.secondsOf(kept))
        assertEquals("the flow on the nodes page is not touched", nodes, vm.canvas.workflow)
        assertFalse(vm.busy)
    }

    @Test
    fun aBatchCountsItsSeedsUpAndHiresDrawsEachOver() {
        vm.create.edit { it.copy(count = 2, hires = true, hiresScale = 1.5, hiresDenoise = 0.5) }
        stepMs = 40
        assertNull("nothing measured yet", vm.create.estimateMs())
        vm.create.generate()
        until("both pictures") { vm.create.shots.size == 2 && !vm.create.generating }
        assertTrue("how long the next takes: ${vm.create.estimateMs()}", vm.create.estimateMs()!! > 0)
        assertNull(vm.create.error)
        assertEquals(listOf(5L, 6L), vm.create.shots.map { it.seed })
        assertEquals("two passes each", 4, fake.jobs.size)
        // ⚠ The engine is given a schedule and how much of it to run: of 4, the last 2, which is what WebUI runs.
        assertEquals(listOf(4 to 1.0, 4 to 0.375, 4 to 1.0, 4 to 0.375), fake.jobs.map { it.steps to it.denoise })
        assertEquals(768 to 1152, vm.create.shots.last().let { it.width to it.height })
        until("both kept") { vm.create.shots.all { s -> vm.kept.any { it.imageId == s.imageId } } }
        assertEquals("one batch", 1, vm.create.shots.map { s -> vm.kept.first { it.imageId == s.imageId }.batchId }.toSet().size)
    }

    @Test
    fun cancelStopsItAndKeepsWhatIsDone() {
        vm.create.edit { it.copy(steps = 40, count = 2) }
        vm.create.generate()
        until("it draws") { vm.create.progress.step != null }
        vm.cancelRun()
        until("it stops") { !vm.create.generating && !vm.busy }
        assertTrue(vm.create.shots.isEmpty())
        assertNull("a cancel is not an error: ${vm.create.error}", vm.create.error)
        assertNull(vm.create.frame)
    }

    @Test
    fun whatTheEngineRefusesIsSaidOnThePage() {
        fake.fail = "out of memory"
        vm.create.generate()
        until("the reason") { vm.create.error != null && !vm.create.generating }
        assertTrue(vm.create.error!!, "out of memory" in vm.create.error!!)
        assertNull("not on the nodes page", vm.runError)
    }

    @Test
    fun theSameSettingsOpenAsNodes() {
        vm.openCreateInNodes()
        until("the nodes") { vm.mainView == MainView.GRAPH && CreateForm.FIRST_PASS in vm.canvas.workflow.graph.byId }
        val sampler = vm.canvas.workflow.graph.byId.getValue(CreateForm.FIRST_PASS)
        assertEquals("4", sampler.params["steps"])
        assertEquals("5", sampler.params["seed"])
    }
}
