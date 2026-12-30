package com.abrah.nightmare.api.comfy

import com.abrah.nightmare.Graph
import com.abrah.nightmare.LoraLibrary
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.ModelSpec
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.SdSampler
import com.abrah.nightmare.music.MusicNode
import org.json.JSONObject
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
import java.io.File
import java.nio.file.Files

/** ⭐⭐ ComfyUI's workflows for clips and songs over `POST /prompt`, written as its templates are, down to the file names; what the engine is asked for. */
@RunWith(RobolectricTestRunner::class)
class ComfyClipsTest {
    private lateinit var root: File
    private lateinit var files: ComfyFiles
    private val phone = FakePhone(
        ModelCatalog.video + ModelCatalog.byId("krea2_turbo")!! + ModelCatalog.byId("z_image_turbo")!!,
        loraFiles = mapOf("wan.safetensors" to LoraLibrary.Base.WAN, "song.safetensors" to LoraLibrary.Base.ACE),
    ).apply { songs = listOf(ComfySong(MusicNode.TURBO, "acestep15_turbo", "ACE-Step 1.5", true), FakePhone.FLASH) }

    @Before fun open() { root = Files.createTempDirectory("comfy").toFile(); files = ComfyFiles(root) }
    @After fun close() { root.deleteRecursively() }

    private fun plan(prompt: String) = Planner(phone, ComfyNodes.ALL, JSONObject(prompt)).also { it.files = files }.plan()
    private val shown = LinkedHashMap<String, JSONObject>()
    private fun run(prompt: String): List<String> {
        val p = plan(prompt)
        val x = Exec(phone, object : RenderEvents {}, files, prompt)
        for (n in p.nodes) n.run?.invoke(x)?.let { shown[n.id] = it.ui }
        return p.notes.map { it.text }
    }
    private fun refused(prompt: String): Problem = try { plan(prompt); throw AssertionError("not refused") } catch (e: Refused) { e.problems.first() }

    private fun n(cls: String, vararg inputs: Pair<String, Any>) = JSONObject().put("class_type", cls).put("inputs", JSONObject().apply { inputs.forEach { (k, v) -> put(k, if (v is List<*>) org.json.JSONArray(v) else v) } })
    private fun flow(vararg nodes: Pair<String, JSONObject>) = JSONObject().apply { nodes.forEach { (k, v) -> put(k, v) } }.toString()
    private fun at(id: String, slot: Int = 0) = listOf(id, slot)

    private fun sampler(model: String = "u", positive: List<Any> = at("p"), negative: List<Any> = at("q"), latent: List<Any> = at("l"), vararg more: Pair<String, Any>) =
        n("KSampler", "seed" to 7, "steps" to 4, "cfg" to 1, "sampler_name" to "euler", "scheduler" to "simple", "denoise" to 1, "model" to at(model), "positive" to positive, "negative" to negative, "latent_image" to latent, *more)
    private fun ending(fps: Int, latent: String = "k", vararg audio: Pair<String, Any>) = arrayOf(
        "d" to n("VAEDecode", "samples" to at(latent), "vae" to at("v")), "c" to n("CreateVideo", "images" to at("d"), "fps" to fps, *audio),
        "s" to n("SaveVideo", "video" to at("c"), "filename_prefix" to "video/ComfyUI", "format" to "auto", "codec" to "auto"),
    )

    @Test fun wansTemplateIsOneClip() {
        val notes = run(flow(
            "u" to n("UNETLoader", "unet_name" to "wan2.2_ti2v_5B_fp16.safetensors", "weight_dtype" to "default"), "m" to n("ModelSamplingSD3", "model" to at("u"), "shift" to 8),
            "t" to n("CLIPLoader", "clip_name" to "umt5_xxl_fp8_e4m3fn_scaled.safetensors", "type" to "wan", "device" to "default"), "v" to n("VAELoader", "vae_name" to "wan2.2_vae.safetensors"),
            "p" to n("CLIPTextEncode", "text" to "a fox runs", "clip" to at("t")), "q" to n("CLIPTextEncode", "text" to "blurry", "clip" to at("t")),
            "l" to n("Wan22ImageToVideoLatent", "vae" to at("v"), "width" to 1280, "height" to 704, "length" to 121, "batch_size" to 1), "k" to sampler("m"), *ending(24),
        ))
        val j = phone.clips.single()
        assertEquals(ModelCatalog.WAN22.id, j.spec.id)
        assertEquals("a fox runs" to "blurry", j.prompt to j.negative)
        assertEquals(listOf(1280, 704, 121, 7), listOf(j.width, j.height, j.frames, j.seed))
        assertEquals("5", j.seconds)
        assertNull(j.start)
        assertTrue("$notes", notes.any { "wan2.2_ti2v_5B" in it } && notes.any { "shift" in it })
        val f = shown.getValue("s").getJSONArray("images").getJSONObject(0)
        assertTrue(f.getString("filename").endsWith(".mp4") && files.file(f.getString("filename"), f.getString("subfolder"), f.getString("type")).isFile)
    }

    private fun two(second: String = "wan2.2_i2v_low_noise_14B_fp8_scaled.safetensors", vararg more: Pair<String, JSONObject>) = flow(
        "u" to n("UNETLoader", "unet_name" to "wan2.2_i2v_high_noise_14B_fp8_scaled.safetensors", "weight_dtype" to "default"), "u2" to n("UNETLoader", "unet_name" to second, "weight_dtype" to "default"),
        "t" to n("CLIPLoader", "clip_name" to "umt5_xxl_fp8_e4m3fn_scaled.safetensors", "type" to "wan"), "v" to n("VAELoader", "vae_name" to "wan_2.1_vae.safetensors"), "i" to n("LoadImage", "image" to "a.png"),
        "p" to n("CLIPTextEncode", "text" to "she turns", "clip" to at("t")), "q" to n("CLIPTextEncode", "text" to "", "clip" to at("t")),
        "w" to n("WanImageToVideo", "positive" to at("p"), "negative" to at("q"), "vae" to at("v"), "width" to 640, "height" to 640, "length" to 33, "batch_size" to 1, "start_image" to at("i")),
        "k1" to n("KSamplerAdvanced", "add_noise" to "enable", "noise_seed" to 5, "steps" to 4, "cfg" to 1, "sampler_name" to "euler", "scheduler" to "simple", "start_at_step" to 0, "end_at_step" to 2, "return_with_leftover_noise" to "enable",
            "model" to at("u"), "positive" to at("w", 0), "negative" to at("w", 1), "latent_image" to at("w", 2)),
        "k" to n("KSamplerAdvanced", "add_noise" to "disable", "noise_seed" to 0, "steps" to 4, "cfg" to 1, "sampler_name" to "euler", "scheduler" to "simple", "start_at_step" to 2, "end_at_step" to 10000, "return_with_leftover_noise" to "disable",
            "model" to at("u2"), "positive" to at("w", 0), "negative" to at("w", 1), "latent_image" to at("k1")), *ending(16), *more,
    )

    /** ⭐ ComfyUI runs its two experts one after the other; here that is one render. */
    @Test fun wan14sTwoSamplersAreOneClip() {
        files.upload(FakePhone.picture(900, 600), "a.png", "", "input", true)
        run(two())
        val j = phone.clips.single()
        assertEquals(ModelCatalog.WAN22_A14B_I2V.id, j.spec.id)
        assertEquals(listOf(640, 640, 33, 5), listOf(j.width, j.height, j.frames, j.seed))
        assertEquals("cut to the clip's shape", 600 to 600, j.start!!.w to j.start!!.h)
        assertNotNull(refused(two(second = "wan2.2_ti2v_5B_fp16.safetensors")).instead)
        assertTrue(refused(two(more = arrayOf("d1" to n("VAEDecode", "samples" to at("k1"), "vae" to at("v")), "x" to n("PreviewImage", "images" to at("d1"))))).message.contains("noise"))
    }

    private fun fun_(audio: Boolean) = flow(
        "u" to n("UNETLoader", "unet_name" to "wan2.2_fun_control_5B_bf16.safetensors", "weight_dtype" to "default"), "t" to n("CLIPLoader", "clip_name" to "umt5_xxl_fp8_e4m3fn_scaled.safetensors", "type" to "wan"),
        "v" to n("VAELoader", "vae_name" to "wan2.2_vae.safetensors"), "i" to n("LoadImage", "image" to "a.png"), "f" to n("LoadVideo", "file" to "dance_480x832_72.mp4"), "g" to n("GetVideoComponents", "video" to at("f")),
        "p" to n("CLIPTextEncode", "text" to "she dances", "clip" to at("t")), "q" to n("CLIPTextEncode", "text" to "", "clip" to at("t")),
        "w" to n("Wan22FunControlToVideo", "positive" to at("p"), "negative" to at("q"), "vae" to at("v"), "width" to 480, "height" to 832, "length" to 121, "batch_size" to 1, "ref_image" to at("i"), "control_video" to at("g")),
        "k" to sampler(positive = at("w", 0), negative = at("w", 1), latent = at("w", 2)), *(if (audio) ending(24, "k", "audio" to at("g", 1)) else ending(24)),
    )

    @Test fun motionFollowsTheVideoAndStopsWhereItDoes() {
        files.upload(FakePhone.picture(480, 832), "a.png", "", "input", true)
        files.upload(byteArrayOf(1), "dance_480x832_72.mp4", "", "input", true)
        val notes = run(fun_(audio = true))
        val j = phone.clips.single()
        assertEquals(ModelCatalog.WAN22_FUN.id, j.spec.id)
        assertTrue(j.control!!.path.endsWith("dance_480x832_72.mp4") && j.keepsSound)
        assertEquals(72, j.frames)
        assertTrue("$notes", notes.any { "the driving video ends there" in it })
        run(fun_(audio = false))
        assertFalse(phone.clips.last().keepsSound)
    }

    private fun h3(audio: String = "wan", vararg more: Pair<String, JSONObject>) = flow(
        "u" to n("UNETLoader", "unet_name" to "minimax_h3_fl2va_pruned_int8_convrot.safetensors", "weight_dtype" to "default"), "t" to n("CLIPLoader", "clip_name" to "qwen3vl_32b_minimax_h3_nvfp4_awq.safetensors", "type" to "minimax"),
        "v" to n("VAELoader", "vae_name" to "minimax_h3_video_vae_int8_convrot.safetensors"), "a" to n("VAELoader", "vae_name" to "minimax_h3_audio_vae_fp32.safetensors"),
        "l" to n("MiniMaxH3ImageToVideo", "clip" to at("t"), "vae" to at("v"), "prompt" to "a cafe", "width" to 384, "height" to 672, "length" to 56),
        "o" to n("RandomNoise", "noise_seed" to 9), "z" to n("KSamplerSelect", "sampler_name" to "res_multistep"), "b" to n("BasicScheduler", "model" to at("u"), "scheduler" to "simple", "steps" to 4, "denoise" to 1), "y" to n("BasicGuider", "model" to at("u"), "conditioning" to at("l")),
        "k" to n("SamplerCustomAdvanced", "noise" to at("o"), "guider" to at("y"), "sampler" to at("z"), "sigmas" to at("b"), "latent_image" to at("l", 1)),
        "e" to n("VAEDecodeAudio", "samples" to at("k"), "vae" to at(if (audio == "wan") "a" else "v")), *ending(24, "k", "audio" to at("e")), *more,
    )

    @Test fun h3MakesASoundWithIt() {
        val notes = run(h3())
        val j = phone.clips.single()
        assertEquals(ModelCatalog.MINIMAX_H3.id to "a cafe", j.spec.id to j.prompt)
        assertEquals(listOf(384, 672, 56, 9), listOf(j.width, j.height, j.frames, j.seed))
        assertTrue("its own sampler and steps are asked for: $notes", notes.none { "distilled" in it || "sound of its own" in it })
        assertTrue("the picture's VAE decodes no sound", refused(h3("other")).node == "e")
    }

    private fun song(more: Array<Pair<String, JSONObject>> = emptyArray(), model: String = "u", vararg said: Pair<String, Any>) = flow(
        "u" to n("UNETLoader", "unet_name" to "acestep_v1.5_turbo.safetensors", "weight_dtype" to "default"), "t" to n("DualCLIPLoader", "clip_name1" to "qwen_0.6b_ace15.safetensors", "clip_name2" to "qwen_1.7b_ace15.safetensors", "type" to "ace"),
        "v" to n("VAELoader", "vae_name" to "ace_1.5_vae.safetensors"), "l" to n("EmptyAceStep1.5LatentAudio", "seconds" to 30, "batch_size" to 1),
        "p" to n("TextEncodeAceStepAudio1.5", "clip" to at("t"), "tags" to "synth pop", "lyrics" to "[verse]\nhello", "seed" to 1, "bpm" to 96, "duration" to 30, "timesignature" to "4", "language" to "en", "keyscale" to "E minor", "generate_audio_codes" to true,
            "cfg_scale" to 2, "temperature" to 0.85, "top_p" to 0.9, "top_k" to 0, "min_p" to 0, *said),
        "q" to n("ConditioningZeroOut", "conditioning" to at("p")), "k" to sampler(model, more = arrayOf("steps" to 8)), "e" to n("VAEDecodeAudio", "samples" to at("k"), "vae" to at("v")),
        "s" to n("SaveAudioAdvanced", "audio" to at("e"), "filename_prefix" to "audio/ComfyUI", "format" to "mp3", "format.quality" to "V0"), *more,
    )

    @Test fun acesTemplateIsASong() {
        run(song())
        val j = phone.sung.single()
        assertEquals(MusicNode.TURBO, j.song.id)
        assertEquals(listOf("synth pop", "[verse]\nhello", "en"), listOf(j.style, j.lyrics, j.language))
        assertEquals(listOf(30, 96, 8, 7), listOf(j.seconds, j.bpm, j.steps, j.seed))
        assertTrue(j.key.isNotBlank() && j.planner)
        assertTrue(shown.getValue("s").getJSONArray("audio").getJSONObject(0).getString("filename").endsWith(".mp3"))
        run(song(arrayOf("r" to n("LoraLoaderModelOnly", "model" to at("u"), "lora_name" to "song.safetensors", "strength_model" to 0.5)), "r"))
        assertEquals(listOf(LoraUse("song.safetensors", 0.5)), phone.sung.last().loras)
    }

    /** ComfyUI's template for ACE-Music V1 Flash without its loose texts. [prompt] is what the node that writes the song says, [k] what KSampler says. */
    private fun flash(prompt: Array<Pair<String, Any>> = emptyArray(), k: Array<Pair<String, Any>> = emptyArray(), vararg more: Pair<String, JSONObject>) = flow(
        "u" to n("CheckpointLoaderSimple", "ckpt_name" to "ace_music_v1_flash_int8_convrot.safetensors"),
        "p" to n(ComfyClips.FLASH_PROMPT, "clip" to at("u", 1), "caption" to "anime rock, 172 BPM", "lyrics" to "[Verse]\nhello", "duration" to 60, "seed" to 42, "use_abc" to false, *prompt),
        "l" to n(ComfyClips.FLASH_LATENT, "seconds" to at("p", 1), "batch_size" to 1), "q" to n("ConditioningZeroOut", "conditioning" to at("p")),
        "k" to sampler(more = arrayOf("seed" to 42, "steps" to 15, "sampler_name" to "ab3", *k)), "e" to n("VAEDecodeAudio", "samples" to at("k"), "vae" to at("u", 2)),
        "s" to n("SaveAudioAdvanced", "audio" to at("e"), "filename_prefix" to "audio/ace_music_flash", "format" to "mp3", "format.quality" to "V0"), *more,
    )
    private fun score(vararg more: Pair<String, Any>) = "a" to n(ComfyClips.FLASH_SCORE, "clip" to at("u", 1), "caption" to "anime rock, 172 BPM", "lyrics" to "[Verse]\nhello", "duration" to 60, "seed" to 42, *more)
    private val abc = arrayOf<Pair<String, Any>>("abc" to at("a"), "plan_mode" to "use supplied plan", "plan_mode.plan" to at("a", 1))

    @Test fun flashIsASongOfItsOwnNodes() {
        val notes = run(flash())
        val j = phone.sung.single()
        assertEquals(listOf(MusicNode.FLASH, "anime rock, 172 BPM", "[Verse]\nhello", "ab3"), listOf(j.song.id, j.style, j.lyrics, j.sampler))
        assertEquals("one seed said in both places is that seed", listOf(60, 15, 42), listOf(j.seconds, j.steps, j.seed))
        assertTrue(!j.score && j.loras.isEmpty())
        assertEquals("the file's name is all there is to say: $notes", 1, notes.size)
        assertTrue(shown.getValue("s").getJSONArray("audio").getJSONObject(0).getString("filename").endsWith(".mp3"))
        run(flash(k = arrayOf("sampler_name" to "euler")))
        assertEquals("euler", phone.sung.last().sampler)
        // The sampler it had first.
        run(flow("u" to n("CheckpointLoaderSimple", "ckpt_name" to "ace_music_v1_flash"), "p" to n(ComfyClips.FLASH_PROMPT, "clip" to at("u", 1), "caption" to "jazz", "lyrics" to "", "duration" to 45, "seed" to 3),
            "k" to n("SampleAceMusicFlash", "model" to at("u"), "conditioning" to at("p"), "seed" to 3, "sampler" to "euler", "steps" to 10), "e" to n("VAEDecodeAudio", "samples" to at("k"), "vae" to at("u", 2)), "s" to n("PreviewAudio", "audio" to at("e"))))
        assertEquals(listOf(45, 10, 3, "euler", ""), phone.sung.last().let { listOf(it.seconds, it.steps, it.seed, it.sampler, it.lyrics) })
    }

    /** ⭐⭐ What is asked for is what comes: every kind was an M4A until 1.6.492-dayhare.1. */
    @Test fun aSongIsSavedAsTheKindThatWasChosen() {
        fun saved(cls: String, vararg more: Pair<String, Any>): String {
            run(flash(more = arrayOf("s" to n(cls, "audio" to at("e"), *more))))
            val o = shown.getValue("s").getJSONArray("audio").getJSONObject(0)
            return o.getString("type") + " " + o.getString("filename").substringAfterLast('.')
        }
        val name = "filename_prefix" to "audio/x"
        assertEquals("output flac", saved("SaveAudioAdvanced", name, "format" to "flac"))
        assertEquals("output mp3", saved("SaveAudioAdvanced", name, "format" to "mp3", "format.quality" to "320k"))
        assertEquals("output opus", saved("SaveAudioAdvanced", name, "format" to "opus", "format.quality" to "96k"))
        assertEquals("output flac", saved("SaveAudio", name))
        assertEquals("output mp3", saved("SaveAudioMP3", name, "quality" to "V0"))
        assertEquals("output opus", saved("SaveAudioOpus", name, "quality" to "64k"))
        assertEquals("temp flac", saved("PreviewAudio"))
        assertEquals(listOf(0, 320, 96, 0, 256, 64, 0), phone.sounds.takeLast(7).map { it.kbps })
        assertEquals("over the API an MP3 alone goes to the Music folder, as it always did", listOf("mp3", "mp3"), phone.music)
        // One song, two files of it.
        val before = phone.sung.size
        run(flash(more = arrayOf("s" to n("SaveAudio", "audio" to at("e"), name), "s2" to n("SaveAudioMP3", "audio" to at("e"), name, "quality" to "128k"))))
        assertEquals(before + 1, phone.sung.size)
        assertEquals(listOf("flac", "mp3"), phone.sounds.takeLast(2).map { it.ext })
    }

    /** ⭐ What is shown is what the phone makes; what ComfyUI takes is still taken. */
    @Test fun aSongsLengthIsShownAsThePhoneHasIt() {
        fun info(cls: String) = ComfyInfo(phone).of(ComfyNodes.ALL.getValue(cls))
        for ((node, input) in listOf(ComfyClips.FLASH_PROMPT to "duration", ComfyClips.FLASH_SCORE to "duration", ComfyClips.FLASH_LATENT to "seconds", ComfyClips.SONG_LATENT to "seconds")) {
            val o = info(node).getJSONObject("input").getJSONObject("required").getJSONArray(input).getJSONObject(1)
            assertEquals(node, listOf(5.0, 180.0), listOf(o.getDouble("min"), o.getDouble("max")))
        }
        val notes = run(flash(arrayOf("duration" to 240)))
        assertTrue("$notes", notes.any { "180 s, not 240" in it })
        assertEquals("value_bigger_than_max", refused(flash(arrayOf("duration" to 700))).type)
        val k = info("KSampler")
        assertTrue(k.getString("description").contains("cfg 1"))
        for (i in listOf("steps", "cfg", "sampler_name")) assertTrue(i, "song" in k.getJSONObject("input").getJSONObject("required").getJSONArray(i).getJSONObject(1).getString("tooltip"))
    }

    /** ⭐ The engine has the score written and sung in one run: the node that writes it in ComfyUI asks for that, and so does the switch. */
    @Test fun flashWritesAScoreFirstWhenOneIsWired() {
        run(flash(abc, more = arrayOf(score())))
        assertTrue(phone.sung.last().let { it.score && it.seed == 42 })
        run(flash(arrayOf("use_abc" to true)))
        assertTrue(phone.sung.last().score)
        assertTrue("a preview of it says why there is nothing to see", run(flash(abc, more = arrayOf(score(), "t" to n("PreviewAny", "source" to at("a"))))).none { "abc" in it })
        assertTrue(shown.getValue("t").getJSONArray("text").getString(0).let { "engine" in it || it == "STRING" })
        assertTrue(run(flash(abc, more = arrayOf(score("lyrics" to "[Verse]\nbye")))).any { "of this node" in it })
    }

    /** ⭐ Any seed changed is another song, and the same seeds are the same one. */
    @Test fun everySeedOfAFlashSongCounts() {
        fun seed(prompt: Int, sampler: Int, abcs: Int) = run(flash(abc + ("seed" to prompt), arrayOf("seed" to sampler), score("seed" to abcs))).let { phone.sung.last().seed }
        val all = listOf(seed(1, 1, 1), seed(1, 2, 1), seed(2, 1, 1), seed(1, 1, 2), seed(2, 1, 2))
        assertEquals(1, all[0])
        assertEquals("$all", all.size, all.toSet().size)
        assertEquals(all[1], seed(1, 2, 1))
    }

    @Test fun flashSaysWhatItDoesNotDo() {
        val own = flash(arrayOf("abc" to "X:1\nK:C\nCDEF"))
        refused(own).let { assertEquals("p" to "abc", it.node to it.input); assertTrue(it.instead!!.contains(ComfyClips.FLASH_SCORE)) }
        refused(flash(arrayOf("plan_mode" to "use supplied plan", "plan_mode.plan" to "bpm: 84"))).let { assertEquals("p" to "plan_mode.plan", it.node to it.input) }
        refused(flash(arrayOf("caption" to " "))).let { assertEquals("caption", it.input) }
        refused(flash(arrayOf("lyrics" to "la ".repeat(1400)))).let { assertEquals("lyrics", it.input); assertTrue("4070" in it.message) }
        assertTrue(run(flash(arrayOf("music_temperature" to 1, "abc_top_k" to 30, "plan_mode" to "generate", "plan_mode.plan_top_p" to 0.9, "loop_depth" to 2))).none { "not read here" in it })
        run(flash(arrayOf("music_temperature" to 0.8, "loop_depth" to 3))).single { "not read here" in it }.let { assertTrue(it, "music_temperature, loop_depth" in it) }
        assertEquals(180, run(flash(arrayOf("duration" to 600))).let { n -> assertTrue("$n", n.any { "180 s, not 600" in it }); phone.sung.last().seconds })
        assertTrue(run(flash(more = arrayOf("l" to n(ComfyClips.FLASH_LATENT, "seconds" to 30, "batch_size" to 1)))).any { "not the latent's 30" in it })
        assertEquals("the words' length is the song's", 60, phone.sung.last().seconds)
        assertTrue(run(flash(k = arrayOf("sampler_name" to "res_multistep", "cfg" to 4))).let { n -> n.any { "ab3 or euler" in it } && n.any { "cfg 1.0" in it } })
        refused(flash(more = arrayOf("r" to n("LoraLoaderModelOnly", "model" to at("u"), "lora_name" to "song.safetensors", "strength_model" to 1), "k" to sampler("r")))).let { assertTrue(it.message, "LoRA" in it.message) }
    }

    /** ⚠ Its text encoder and VAE are nobody else's, nor anybody else's its. */
    @Test fun flashsPartsGoWithFlashAlone() {
        val pair = arrayOf("t2" to n("DualCLIPLoader", "clip_name1" to "qwen_0.6b_ace15.safetensors", "clip_name2" to "qwen_1.7b_ace15.safetensors", "type" to "ace"), "v2" to n("VAELoader", "vae_name" to "ace_1.5_vae.safetensors"))
        refused(flash(arrayOf("clip" to at("t2")), more = pair)).let { assertEquals("p" to "clip", it.node to it.input) }
        refused(flash(more = arrayOf(*pair, "e" to n("VAEDecodeAudio", "samples" to at("k"), "vae" to at("v2"))))).let { assertEquals("e", it.node); assertTrue(it.instead!!.contains("CheckpointLoaderSimple")) }
        val c = "c" to n("CheckpointLoaderSimple", "ckpt_name" to "ace_music_v1_flash")
        refused(song(arrayOf(c), "u", "clip" to at("c", 1))).let { assertEquals("p" to "clip", it.node to it.input); assertTrue(it.instead!!.contains(ComfyClips.FLASH_PROMPT)) }
        refused(song(arrayOf(c, "p" to n("CLIPTextEncode", "text" to "pop", "clip" to at("c", 1))))).let { assertEquals("k" to "positive", it.node to it.input) }
        refused(song(arrayOf(c, "e" to n("VAEDecodeAudio", "samples" to at("k"), "vae" to at("c", 2))))).let { assertEquals("e", it.node) }
        refused(song(arrayOf(c, "k" to sampler("c")))).let { assertEquals("ACE-Step's words on Flash", "k" to "positive", it.node to it.input) }
        // A picture model with either of them, and Flash as a picture model.
        val still = arrayOf("u" to n("UNETLoader", "unet_name" to "krea2_turbo"), "l" to n("EmptyLatentImage", "width" to 1024, "height" to 1024, "batch_size" to 1), "q" to n("ConditioningZeroOut", "conditioning" to at("p")), "k" to sampler(),
            "s" to n("SaveImage", "images" to at("d"), "filename_prefix" to "x"))
        val own = "t" to n("CLIPLoader", "clip_name" to "Qwen_Qwen3-VL-4B-Instruct-Q4_0.gguf", "type" to "krea2")
        assertTrue(refused(flow(c, *still, "p" to n("CLIPTextEncode", "text" to "a", "clip" to at("c", 1)), "d" to n("VAEDecode", "samples" to at("k"), "vae" to at("c", 2)))).message.contains("ACE-Music"))
        assertTrue(refused(flow(c, own, *still, "p" to n("CLIPTextEncode", "text" to "a", "clip" to at("t")), "d" to n("VAEDecode", "samples" to at("k"), "vae" to at("c", 2)))).message.contains("VAE of ACE-Music"))
        refused(flash(more = arrayOf("l" to n("EmptyLatentImage", "width" to 1024, "height" to 1024, "batch_size" to 1)))).let { assertEquals("latent_image", it.input); assertEquals(ComfyClips.FLASH_LATENT, it.instead) }
        refused(flow("u" to n("UNETLoader", "unet_name" to "ace_music_v1_flash"), "s" to n("PreviewAny", "source" to at("u")))).let { assertEquals("Load Checkpoint loads it, as in ComfyUI", "unet_name", it.input) }
        assertTrue(phone.sung.isEmpty() && phone.jobs.isEmpty())
    }

    /** ⚠ ComfyUI has one type for a picture and a clip's frames, one for every latent: what does not go together has to be said, by the node where it is. */
    @Test fun whatDoesNotGoTogetherIsRefusedBeforeAnythingRuns() {
        val loaders = arrayOf("u" to n("UNETLoader", "unet_name" to "krea2_turbo"), "t" to n("CLIPLoader", "clip_name" to "Qwen_Qwen3-VL-4B-Instruct-Q4_0.gguf", "type" to "krea2"), "v" to n("VAELoader", "vae_name" to "wan_2.1_vae.safetensors"),
            "p" to n("CLIPTextEncode", "text" to "a", "clip" to at("t")), "q" to n("CLIPTextEncode", "text" to "", "clip" to at("t")))
        val clip = "l" to n("EmptyHunyuanLatentVideo", "width" to 832, "height" to 480, "length" to 25, "batch_size" to 1)
        val still = "l" to n("EmptyLatentImage", "width" to 1024, "height" to 1024, "batch_size" to 1)
        refused(flow(*loaders, clip, "k" to sampler(), *ending(24))).let { assertEquals("k" to "model", it.node to it.input); assertNotNull(it.instead) }
        refused(flow(*loaders, still, "k" to sampler(), *ending(24))).let { assertEquals("c" to "images", it.node to it.input) }
        loaders[0] = "u" to n("UNETLoader", "unet_name" to ModelCatalog.WAN22.id)
        loaders[1] = "t" to n("CLIPLoader", "clip_name" to "umt5_xxl_fp8_e4m3fn_scaled.safetensors", "type" to "wan")
        refused(flow(*loaders, still, "k" to sampler(), "d" to n("VAEDecode", "samples" to at("k"), "vae" to at("v")), "s" to n("SaveImage", "images" to at("d"), "filename_prefix" to "x"))).let { assertEquals("latent_image", it.input) }
        loaders[2] = "v" to n("VAELoader", "vae_name" to "wan2.2_vae.safetensors")
        refused(flow(*loaders, clip, "k" to sampler(), "d" to n("VAEDecode", "samples" to at("k"), "vae" to at("v")), "s" to n("SaveImage", "images" to at("d"), "filename_prefix" to "x"))).let {
            assertEquals("s" to "images", it.node to it.input)
            assertTrue(it.instead!!.contains("CreateVideo"))
        }
        assertEquals("the 5B's clips are not decoded by the 14B's VAE", "d", refused(flow(*loaders, "v2" to n("VAELoader", "vae_name" to "taew2_1.safetensors"), clip, "k" to sampler(), "d" to n("VAEDecode", "samples" to at("k"), "vae" to at("v2")),
            "c" to n("CreateVideo", "images" to at("d"), "fps" to 24), "s" to n("SaveVideo", "video" to at("c")))).node)
        assertTrue(phone.clips.isEmpty() && phone.jobs.isEmpty())
    }

    /** ⭐ Every knob [ComfyClips.graph] turns is one the app's node has: a name misspelt there would be passed over. */
    @Test fun theAppsNodesKnowEveryKnob() {
        val p = Pix(8, 8, IntArray(64) { -1 })
        val film = ClipFile("/v.mp4", 480, 832, 72, 24.0, true)
        val unseen = setOf("x", "y", "w", "h", "keep_audio", MusicNode.LANGUAGE, MusicNode.FLASH_SCORE, MusicNode.FLASH_SAMPLER, MusicNode.MODEL, SdSampler.LORAS)
        fun check(g: Graph, what: String) {
            for (n in g.nodes) {
                val t = NODE_TYPES.getValue(n.type)
                for ((port, from) in n.inputs) {
                    val i = t.inputs.firstOrNull { it.name == port } ?: throw AssertionError("$what: ${n.type} has no $port: ${t.inputs.map { it.name }}")
                    assertEquals("$what: $port", i.type, NODE_TYPES.getValue(g.byId.getValue(from.node).type).outputs.first { it.name == from.port }.type)
                }
                assertEquals("$what: ${n.type}", emptySet<String>(), n.params.keys - t.widgets.map { it.name }.toSet() - unseen)
                for ((k, v) in n.params) t.widgets.firstOrNull { it.name == k }?.options?.takeIf { it.isNotEmpty() && k != MusicNode.MODEL }?.let { assertTrue("$what: $k = $v, of $it", v in it) }
            }
        }
        fun job(s: ModelSpec): ClipJob {
            val fun_ = s.id == ModelCatalog.WAN22_FUN.id
            val (seconds, frames) = if (fun_) "3" to 72 else ComfyClips.lengths(s).first()
            return ClipJob(s, "a", "b", emptyList(), 832, 480, frames, seconds, 7, p.takeIf { s.id != ModelCatalog.MINIMAX_H3_REF.id && s.id != ModelCatalog.WAN21_NSFW13.id }, p.takeIf { s.id == ModelCatalog.MINIMAX_H3_REF.id }, film.takeIf { fun_ })
        }
        for (s in ModelCatalog.video) check(ComfyClips.graph(job(s)) { id, _ -> "/$id.png" }, s.id)
        check(ComfyClips.graph(SongJob(phone.songs.first(), listOf(LoraUse("a", 1.0)), "pop", "la", 30, 96, "E minor", "en", true, 8, 7)), "song")
        check(ComfyClips.graph(SongJob(FakePhone.FLASH, emptyList(), "pop", "la", 30, 0, "", "", true, 15, 7, score = true, sampler = "euler")), "Flash's song")
    }
}
