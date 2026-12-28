package com.abrah.nightmare.api.comfy

import com.abrah.nightmare.SharedFiles
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** ⭐ What a text encoder or VAE file is, read from its own header, and the folder a model with other parts is launched from. */
@RunWith(RobolectricTestRunner::class)
class ComfyPartsTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun le(n: Int, f: ByteBuffer.() -> Unit) = ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN).apply(f).array()
    private fun word(s: String) = le(8) { putLong(s.length.toLong()) } + s.toByteArray()

    /** A GGUF's head: a string, an array to be stepped over, and the numbers. */
    private fun gguf(name: String, arch: String, blocks: Int, width: Int) = File(tmp.root, name).apply {
        writeBytes(ByteArrayOutputStream().apply {
            write("GGUF".toByteArray()); write(le(4 + 8 + 8) { putInt(3); putLong(0); putLong(5) })
            write(word("general.architecture")); write(le(4) { putInt(8) }); write(word(arch))
            write(word("general.tags")); write(le(4 + 4 + 8) { putInt(9); putInt(8); putLong(2) }); write(word("a")); write(word("bc"))
            write(word("general.name")); write(le(4) { putInt(8) }); write(word("x"))
            write(word("$arch.block_count")); write(le(8) { putInt(4); putInt(blocks) })
            write(word("$arch.embedding_length")); write(le(8) { putInt(4); putInt(width) })
        }.toByteArray())
    }

    private fun safetensors(name: String, vararg shapes: Pair<String, List<Int>>) = File(tmp.root, name).apply {
        val head = JSONObject().apply { for ((k, s) in shapes) put(k, JSONObject().put("dtype", "F16").put("shape", org.json.JSONArray(s)).put("data_offsets", org.json.JSONArray(listOf(0, 2)))) }.toString().toByteArray()
        writeBytes(le(8) { putLong(head.size.toLong()) } + head + ByteArray(2))
    }

    @Test fun anEncoderIsItsArchitectureBlocksAndWidth() {
        assertEquals(ComfyNames.QWEN3_4B, ComfyParts.read(gguf("a.gguf", "qwen3", 36, 2560)))
        assertEquals(ComfyNames.QWEN3VL_8B, ComfyParts.read(gguf("b.gguf", "qwen3vl", 36, 4096)))
        assertEquals(ComfyNames.T5_XXL, ComfyParts.read(gguf("c.gguf", "t5encoder", 24, 4096)))
        assertEquals(ComfyNames.CLIP_L, ComfyParts.read(safetensors("clip_l.safetensors", "text_model.embeddings.token_embedding.weight" to listOf(49408, 768))))
    }

    /** ⚠ By the latents it reads, never by its name: a FLUX.1 VAE called flux2-vae is still a FLUX.1 VAE. */
    @Test fun aVaeIsItsLatentChannels() {
        assertEquals(ComfyNames.VAE_FLUX1, ComfyParts.read(safetensors("flux2-vae.safetensors", "decoder.conv_in.weight" to listOf(512, 16, 3, 3), "encoder.conv_in.weight" to listOf(128, 3, 3, 3))))
        assertEquals(ComfyNames.VAE_FLUX2, ComfyParts.read(safetensors("x.safetensors", "first_stage_model.decoder.conv_in.weight" to listOf(512, 32, 3, 3))))
        assertEquals(ComfyNames.VAE_WAN, ComfyParts.read(safetensors("y.safetensors", "decoder.conv1.weight" to listOf(384, 16, 3, 3, 3))))
        assertEquals("ldm 4", ComfyParts.read(safetensors("sdxl_vae.safetensors", "decoder.conv_in.weight" to listOf(512, 4, 3, 3))))
    }

    @Test fun whatIsNeitherIsSaidToBeUnknown() {
        assertEquals("an unknown file", ComfyParts.read(File(tmp.root, "z.gguf").apply { writeText("GGUF but then nothing") }))
        assertEquals("an unknown file", ComfyParts.read(File(tmp.root, "z.safetensors").apply { writeText("<html>not found</html>") }))
        assertEquals("an unknown file", ComfyParts.read(File(tmp.root, "empty").apply { writeText("") }))
    }

    @Test fun twoCopiesAreOneFileAndAFinetuneIsAnother() {
        val a = File(tmp.root, "a").apply { writeBytes(ByteArray(3_000_000) { (it * 31).toByte() }) }
        val b = File(tmp.root, "b").apply { writeBytes(a.readBytes()) }
        val c = File(tmp.root, "c").apply { writeBytes(ByteArray(3_000_000) { (it * 31 + it / 4096).toByte() }) }
        assertTrue(ComfyParts.same(a, b))
        assertFalse(ComfyParts.same(a, c))
    }

    @Test fun aSwapIsOneStringAndComesBack() {
        val s = ComfyParts.write(mapOf("vae.safetensors" to "/m/_vae/b=2.safetensors", "llm.gguf" to "/m/_text_encoders/a b.gguf"))
        assertEquals("llm.gguf=/m/_text_encoders/a b.gguf\nvae.safetensors=/m/_vae/b=2.safetensors", s)
        assertEquals(mapOf("llm.gguf" to File("/m/_text_encoders/a b.gguf"), "vae.safetensors" to File("/m/_vae/b=2.safetensors")), ComfyParts.parse(s))
        assertNull(ComfyParts.write(emptyMap()))
        assertTrue(ComfyParts.parse(null).isEmpty())
    }

    /** ⭐⭐ The engine opens fixed names in its model folder: the swapped one leads to the other file, all others to the model's own. */
    @Test fun theLaunchFolderHasTheOtherPartUnderTheModelsName() {
        val dir = File(tmp.root, "models/z_image_turbo").apply { mkdirs() }
        for (n in listOf("dit.gguf", "llm.gguf", "vae.safetensors")) File(dir, n).writeText("own $n")
        val mine = File(tmp.root, "models/_text_encoders/mine.gguf").apply { parentFile!!.mkdirs(); writeText("mine") }
        val views = File(tmp.root, "launch/parts")
        fun launch(swap: Map<String, File>) = SharedFiles.launchDir(views, dir, always = true, swap = swap) { target, at -> check(!at.exists()); if (target.isFile) target.copyTo(at) }
        val one = launch(mapOf("llm.gguf" to mine))
        assertEquals("mine", File(one, "llm.gguf").readText())
        assertEquals("own vae.safetensors", File(one, "vae.safetensors").readText())
        assertEquals("own dit.gguf", File(one, "dit.gguf").readText())
        assertEquals("the model's folder is as it was", "own llm.gguf", File(dir, "llm.gguf").readText())
        // ⚠ The cache of prompts belongs to the encoder: another set of parts has another folder, the same set the same one.
        File(one, "cache").apply { mkdirs() }.resolve("p").writeText("x")
        assertEquals(one, launch(mapOf("llm.gguf" to mine)))
        assertTrue(File(one, "cache/p").exists())
        assertNotEquals(one, launch(mapOf("vae.safetensors" to mine)))
        // Another file under the same name: what was cached with the old one goes.
        mine.writeText("mine, but another")
        launch(mapOf("llm.gguf" to mine))
        assertFalse(File(one, "cache/p").exists())
    }

    @Test fun onlyTheLastFewLaunchFoldersAreKept() {
        val dir = File(tmp.root, "models/m").apply { mkdirs() }
        File(dir, "llm.gguf").writeText("own")
        val views = File(tmp.root, "launch/parts")
        for (i in 1..7) {
            val f = File(tmp.root, "p$i.gguf").apply { writeText("$i") }
            SharedFiles.launchDir(views, dir, always = true, swap = mapOf("llm.gguf" to f)) { target, at -> if (target.isFile) target.copyTo(at) }
        }
        assertEquals(4, views.listFiles()!!.count { it.isDirectory && '-' in it.name })
    }
}
