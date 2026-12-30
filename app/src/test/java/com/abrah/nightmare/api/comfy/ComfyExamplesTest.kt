package com.abrah.nightmare.api.comfy

import com.abrah.nightmare.LoraLibrary
import com.abrah.nightmare.ModelCatalog
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files

/**
 * ⭐⭐ Whole workflows, planned and run on [FakePhone]: the ones shipped in `examples/comfyui` against their `expected.json`, and eleven of
 * ComfyUI's official templates (`resources/comfy-templates`), each a render of the model it was made for.
 */
@RunWith(RobolectricTestRunner::class)
class ComfyExamplesTest {
    private val examples = File("../examples/comfyui")
    private lateinit var root: File
    private lateinit var files: ComfyFiles

    @Before fun open() { root = Files.createTempDirectory("comfy").toFile(); files = ComfyFiles(root) }
    @After fun close() { root.deleteRecursively() }

    private class Ran(val notes: List<Note>, val phone: FakePhone)

    private fun run(text: String, phone: FakePhone = FakePhone.full()): Ran {
        val plan = Planner(phone, ComfyNodes.ALL, JSONObject(text)).also { it.files = files }.plan()
        val x = Exec(phone, object : RenderEvents {}, files, text)
        plan.nodes.forEach { it.run?.invoke(x) }
        return Ran(plan.notes, phone)
    }

    private fun JSONObject.strings(k: String) = optJSONArray(k)?.let { a -> List(a.length()) { a.getString(it) } }.orEmpty()

    @Test fun everyShippedExampleDoesWhatItsEntrySays() {
        val expected = JSONObject(File(examples, "expected.json").readText())
        val there = examples.listFiles()!!.filter { it.extension == "json" && it.name != "expected.json" }.map { it.nameWithoutExtension }.toSet()
        assertEquals(there, expected.keys().asSequence().toSet())
        for (name in there.sorted()) {
            val want = expected.getJSONObject(name)
            want.strings("inputs").forEach { files.upload(File(examples, "input/$it").readBytes(), it, "", "input", true) }
            val before = files.list("output").toSet()
            val text = File(examples, "$name.json").readText()
            if (want.getString("expect") == "refused") {
                val e = try { run(text); null } catch (e: Refused) { e } ?: throw AssertionError("$name was not refused")
                for (s in want.strings("says")) assertTrue("$name: ${e.message}", s in e.message!!)
                continue
            }
            val r = try { run(text) } catch (e: Refused) { throw AssertionError("$name: ${e.message}") }
            for (s in want.strings("notes")) assertTrue("$name: ${r.notes.map { it.text }}", r.notes.any { s in it.text })
            val made = files.list("output").toSet() - before
            val video = want.optJSONArray("video")
            if (video != null) {
                assertEquals(name, List(3) { video.getInt(it) }, r.phone.clips.single().let { listOf(it.width, it.height, it.frames) })
                assertTrue("$name: $made", made.single().endsWith(".mp4"))
                continue
            }
            if (want.has("audio")) {
                assertEquals(name, want.getInt("audio"), r.phone.sung.single().seconds)
                assertTrue("$name: $made", made.single().endsWith(".mp3"))
                continue
            }
            val size = want.getJSONArray("size").let { it.getInt(0) to it.getInt(1) }
            assertEquals(name, listOf(size), made.map { r.phone.sizeOf(files.find("$it [output]")!!) })
        }
    }

    /** ⭐ The two that name nothing yet, with the names put in: the LoRA is used and both files are really swapped. */
    @Test fun theOnesToFillInRunOnceFilledIn() {
        val z = listOf(ModelCatalog.byId("z_image_turbo")!!)
        val lora = File(examples, "08_z_image_turbo_lora.json").readText().replace("CHANGE_ME", "ink")
        assertEquals(listOf(LoraUse("ink.safetensors", 0.8)), run(lora, FakePhone(z, loraFiles = mapOf("ink.safetensors" to LoraLibrary.Base.ZIMAGE))).phone.jobs.single().loras)
        val own = File(examples, "23_own_clip_and_vae.json").readText().replace("CHANGE_ME.gguf", "mine.gguf").replace("CHANGE_ME.safetensors", "mine.safetensors")
        val phone = FakePhone(
            z, looseClips = listOf(ComfyPart("mine.gguf", PartKind.CLIP, listOf(PartFile("llm.gguf", "/a/mine.gguf", ComfyNames.QWEN3_4B)))),
            looseVaes = listOf(ComfyPart("mine.safetensors", PartKind.VAE, listOf(PartFile("vae.safetensors", "/b/mine.safetensors", ComfyNames.VAE_FLUX1)))),
        )
        assertEquals(mapOf("llm.gguf" to "/a/mine.gguf", "vae.safetensors" to "/b/mine.safetensors"), run(own, phone).phone.jobs.single().parts)
    }

    private fun template(name: String): RenderJob {
        val text = javaClass.getResource("/comfy-templates/$name.json")!!.readText()
        val flow = JSONObject(text)
        for (id in flow.keys()) flow.getJSONObject(id).takeIf { it.getString("class_type") == "LoadImage" }?.getJSONObject("inputs")?.getString("image")
            ?.let { files.upload(FakePhone.picture(1024, 1024) { x, y -> if (x in 300..600 && y in 300..600) 0 else 255 }, it, "", "input", true) }
        return try { run(text).phone.jobs.single() } catch (e: Refused) { throw AssertionError("$name: ${e.message}") }
    }

    /** ⭐ …and the one of ACE-Music V1 Flash as ComfyUI has it, the score written by a node of its own. */
    @Test fun theOfficialFlashTemplateIsASong() {
        val r = run(javaClass.getResource("/comfy-templates/audio_ace_music_flash.json")!!.readText())
        val j = r.phone.sung.single()
        assertEquals(listOf("flash", 60, 15, 42, "ab3"), listOf(j.song.id, j.seconds, j.steps, j.seed, j.sampler))
        assertEquals("what its Save Audio says", listOf("mp3"), r.phone.sounds.map { it.ext })
        assertTrue("$j", j.score && j.lyrics.startsWith("[Verse"))
        assertEquals("${r.notes.map { it.text }}", 1, r.notes.size)
    }

    @Test fun theOfficialTemplatesAreRendersOfTheirModels() {
        val made = mapOf(
            "flux_dev_checkpoint_example" to "flux1_dev", "flux_dev_full_text_to_image" to "flux1_dev", "flux_fill_outpaint_example" to "flux1_fill",
            "image_flux2_klein_image_edit_4b_distilled" to "flux2_klein_4b", "image_z_image_turbo" to "z_image_turbo", "image_sdxl_simple" to "sdxl_base",
            "image_qwen_image_2_1_image_edit" to "qwen_image_2_1", "image_krea2_turbo_t2i" to "krea2_turbo", "image_fibo2_edit_turbo_pe" to "fibo2_edit_turbo",
            "image_moss_image_t2i" to "moss_image",
        ).mapValues { (name, model) -> template(name).also { assertEquals(name, model, it.spec.id); assertTrue(name, it.parts.isEmpty() && it.prompt.length > 5) } }
        assertEquals(4, made.getValue("image_flux2_klein_image_edit_4b_distilled").steps)
        // The picture to edit goes in as the render's own input, a second one as its reference.
        made.getValue("image_qwen_image_2_1_image_edit").let { assertEquals(2, it.references.size + (if (it.image == null) 0 else 1)) }
        // Outpainting widens the canvas and marks the new part.
        made.getValue("flux_fill_outpaint_example").let { assertTrue(it.mask != null && it.image != null) }
    }
}
