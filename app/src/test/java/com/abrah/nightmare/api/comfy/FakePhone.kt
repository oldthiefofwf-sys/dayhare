package com.abrah.nightmare.api.comfy

import com.abrah.nightmare.Family
import com.abrah.nightmare.LoraLibrary
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.ModelFeatures
import com.abrah.nightmare.ModelSpec
import com.abrah.nightmare.Res
import com.abrah.nightmare.api.MiniHttp
import com.abrah.nightmare.music.SoundKind
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * ⭐ A phone for the JVM: the app's real catalogue as its models, pictures through ImageIO, and a "render" that paints a gradient
 * of the job's size. Every job is kept in [jobs], which is what the tests read: the translation of a workflow IS its jobs.
 */
class FakePhone(
    private val installed: List<ModelSpec> = ModelCatalog.all.filter { !it.matte },
    private val loraFiles: Map<String, LoraLibrary.Base> = emptyMap(),
    private val looseClips: List<ComfyPart> = emptyList(),
    private val looseVaes: List<ComfyPart> = emptyList(),
    private val stepMs: Long = 0,
    var fail: String? = null,
) : ComfyPhone {
    constructor(vararg ids: String) : this(ids.map { ModelCatalog.byId(it)!! })

    val jobs = java.util.Collections.synchronizedList(ArrayList<RenderJob>())
    val upscaled = java.util.Collections.synchronizedList(ArrayList<Pair<Pix, String>>())
    private val stopNow = AtomicBoolean()

    override fun models() = installed.filter { it !in ModelCatalog.video }
    override fun videoModels() = installed.filter { it in ModelCatalog.video }
    var songs: List<ComfySong> = emptyList()
    override fun songModels() = songs
    override fun songParts(kind: PartKind): ComfyPart? = if (songs.all { it.flash }) null else
        (if (kind == PartKind.CLIP) listOf("Qwen3-Embedding-0.6B-Q8_0.gguf" to ComfyNames.ACE_CLIP, "acestep-5Hz-lm-0.6B-Q8_0.gguf" to ComfyNames.ACE_PLANNER) else listOf("vae-BF16.gguf" to ComfyNames.ACE_VAE))
            .map { (n, s) -> PartFile(n, "/models/music/$n", s) }.let { fs -> ComfyPart(fs.joinToString("+") { it.slot }, kind, fs, fs.joinToString(" + ") { it.sign }) }

    val clips = java.util.Collections.synchronizedList(ArrayList<ClipJob>())
    val sung = java.util.Collections.synchronizedList(ArrayList<SongJob>())
    /** Where its clips go: a file that says what it is, no video. */
    private fun made(name: String) = File.createTempFile(name, ".mp4").apply { deleteOnExit(); writeText(name) }.path
    override fun clip(job: ClipJob, on: RenderEvents): ClipFile {
        clips += job
        for (s in 1..4) on.progress(s, 4)
        return ClipFile(made("clip"), job.width, job.height, job.frames, ComfyClips.profile(job.spec).fps.toDouble(), ComfyClips.profile(job.spec).sound || job.keepsSound)
    }
    override fun song(job: SongJob, on: RenderEvents): ClipFile { sung += job; return ClipFile(made("song"), 1280, 720, 1, 1.0, true) }
    /** ⭐ `dance_480x832_72.mp4`: a video of that size and length, 24 a second, with sound. */
    override fun film(file: File): ClipFile? = Regex("_(\\d+)x(\\d+)_(\\d+)\\.mp4$").find(file.name)?.destructured?.let { (w, h, n) -> ClipFile(file.path, w.toInt(), h.toInt(), n.toInt(), 24.0, true) }
    /** Every sound file it was asked for, and those that went to the Music folder. */
    val sounds = java.util.Collections.synchronizedList(ArrayList<SoundKind>())
    var failSound: String? = null
    /** Tells of a phase without a count first, as the app's own nodes do. */
    var uncounted = false
    val music = java.util.Collections.synchronizedList(ArrayList<String>())
    override fun sound(clip: File, kind: SoundKind, on: RenderEvents): File {
        failSound?.let { throw java.io.IOException(it) }
        sounds += kind
        return File.createTempFile("sound", "." + kind.ext).apply { deleteOnExit(); writeText("${kind.ext} ${kind.kbps}") }
    }
    override fun toMusic(clip: File, sound: File, kind: SoundKind, on: RenderEvents) { music += kind.ext }
    override fun sizes(spec: ModelSpec): List<Res> = when (spec.family) {
        Family.SD15 -> listOf(Res(512, 512), Res(512, 768), Res(768, 512), Res(768, 768))
        else -> listOf(spec.native)
    }
    override fun loras() = loraFiles.keys.toList()
    override fun loraBase(name: String) = loraFiles[name] ?: LoraLibrary.Base.OTHER
    override fun upscalers() = listOf(ComfyUpscaler("upscaler_realistic", "4x UltraSharp V2 Lite"), ComfyUpscaler("upscaler_anime", "RealESRGAN x4plus anime 6B"), ComfyUpscaler("upscaler_ultrasharp", "UltraSharp 4x"))
    /** ⭐ Models that came with the same file each have a copy of it. */
    override fun same(a: String, b: String) = a == b || published(a)?.let { it == published(b) } == true
    private fun published(path: String): String? = path.removePrefix("/models/").split('/').takeIf { it.size == 2 }?.let { (id, slot) ->
        ModelCatalog.byId(id)?.let { s -> (s.files + s.builds.flatMap { b -> b.files }).firstOrNull { it.name == slot }?.url?.substringAfterLast('/') }
    }
    override fun controls(spec: ModelSpec) = if (spec.family == Family.SD15_SWAP || spec.family == Family.SDXL_SWAP) listOf("canny", "depth", "openpose") else if (spec.family == Family.ANIMA_DIT && animaControl) listOf("depth", "openpose") else emptyList()
    /** Whether Anima's ControlNet is downloaded; the chip can run it. */
    var animaControl = true
    override fun steers(spec: ModelSpec) = if (spec.family == Family.ANIMA_DIT && com.abrah.nightmare.AnimaControl.fits(spec)) listOf("depth", "openpose") else super.steers(spec)

    private fun sign(kind: PartKind, spec: ModelSpec): List<Pair<String, String>> = if (spec in ModelCatalog.video) film(kind, spec) else when (kind) {
        PartKind.CLIP -> when (spec.family) {
            Family.FLUX1 -> listOf("clip_l.safetensors" to ComfyNames.CLIP_L, "llm.gguf" to ComfyNames.T5_XXL)
            Family.FLUX2 -> listOf("llm.gguf" to if ("9b" in spec.id) ComfyNames.QWEN3_8B else ComfyNames.QWEN3_4B)
            Family.ZIMAGE -> listOf("llm.gguf" to ComfyNames.QWEN3_4B)
            Family.QWEN21, Family.IDEOGRAM -> listOf("llm.gguf" to ComfyNames.QWEN3VL_8B)
            Family.ANIMA_DIT -> listOf("llm.gguf" to ComfyNames.QWEN3_06B)
            Family.MOSS -> listOf("llm.gguf" to ComfyNames.QWEN35_9B)
            Family.KREA2, Family.FLUX3, Family.FIBO2, Family.H3IMAGE -> listOf("llm.gguf" to ComfyNames.QWEN3VL_4B)
            else -> listOf("clip_v2.mnn" to "${spec.family} clip", "token_emb.bin" to "${spec.family} emb")
        }
        PartKind.VAE -> when (spec.family) {
            Family.FLUX1, Family.ZIMAGE -> listOf("vae.safetensors" to ComfyNames.VAE_FLUX1)
            Family.FLUX2, Family.FLUX3, Family.FIBO2, Family.IDEOGRAM, Family.MOSS -> listOf("vae.safetensors" to ComfyNames.VAE_FLUX2)
            Family.KREA2, Family.ANIMA_DIT -> listOf("vae.safetensors" to ComfyNames.VAE_WAN)
            Family.QWEN21, Family.H3IMAGE -> listOf("vae.safetensors" to "another ${spec.family}")
            else -> listOf("vae_decoder.bin" to "${spec.family} dec", "vae_encoder.bin" to "${spec.family} enc")
        }
    }

    private fun film(kind: PartKind, spec: ModelSpec) = when {
        ComfyClips.profile(spec).sound -> if (kind == PartKind.CLIP) listOf("llm.gguf" to ComfyNames.QWEN3VL_4B) else listOf("vae.gguf" to ComfyNames.H3_VAE, "audio_vae.safetensors" to ComfyNames.H3_SOUND)
        kind == PartKind.CLIP -> listOf("umt5.gguf" to ComfyNames.UMT5)
        else -> listOf("tae.safetensors" to if (spec.id == ModelCatalog.WAN22.id || spec.id == ModelCatalog.WAN22_FUN.id) ComfyNames.TAE_WAN22 else ComfyNames.TAE_WAN21)
    }

    override fun partsOf(spec: ModelSpec, kind: PartKind): ComfyPart? {
        val files = sign(kind, spec).map { (slot, sign) -> PartFile(slot, "/models/${spec.id}/$slot", sign) }
        return if (files.isEmpty()) null else ComfyPart("${spec.id}/" + (if (spec.isDit) files.last().slot else kind.name.lowercase()), kind, files, files.joinToString(" + ") { it.sign })
    }

    /** One entry for each network, as the phone lists files its models share. */
    override fun parts(kind: PartKind): List<ComfyPart> = installed.flatMap { s ->
        val p = partsOf(s, kind) ?: return@flatMap emptyList()
        if (!s.isDit) listOf(p) else p.files.map { f ->
            // As [ComfyParts] names them: what the file was published as, or its network's usual name.
            val published = (s.files + s.builds.flatMap { b -> b.files }).firstOrNull { it.name == f.slot }?.url?.substringAfterLast('/')?.takeIf { it != f.slot }
            ComfyPart(published ?: NAMES[f.sign] ?: "${s.id}/${f.slot}", kind, listOf(f), f.sign)
        }
    }.distinctBy { it.name } + songParts(kind)?.files.orEmpty().map { ComfyPart(it.slot, kind, listOf(it), it.sign) } + if (kind == PartKind.CLIP) looseClips else looseVaes

    override fun sizeOf(file: File): Pair<Int, Int>? = Jvm.read(file)?.let { it.w to it.h }
    override fun decode(file: File): Pix = Jvm.read(file) ?: throw IllegalArgumentException("${file.name} is no picture")
    /** ⚠ Always a PNG: a JVM test only looks at what is asked for. */
    override fun encode(p: Pix, type: String, quality: Int, text: Map<String, String>): ByteArray = PngText.add(Png.write(p), if (type == "png") text else emptyMap())

    override fun render(job: RenderJob, on: RenderEvents): Pix {
        jobs += job
        stopNow.set(false)
        if (uncounted) on.progress(0, 0)
        for (s in 1..job.steps) {
            if (stepMs > 0) Thread.sleep(stepMs)
            if (stopNow.get() || on.stopped) throw ComfyStopped()
            on.progress(s, job.steps)
        }
        fail?.let { throw IllegalStateException(it) }
        val w = if (job.mask != null || job.tiled) job.image!!.w else if (job.aspect != null) ModelCatalog.aspectTarget(job.aspect, job.spec.native)?.width ?: job.width else job.width
        val h = if (job.mask != null || job.tiled) job.image!!.h else if (job.aspect != null) ModelCatalog.aspectTarget(job.aspect, job.spec.native)?.height ?: job.height else job.height
        val c = (job.prompt.hashCode() xor job.seed) and 0xFF
        return Pix(w, h, IntArray(w * h) { i -> (0xFF shl 24) or ((i % w * 255 / w) shl 16) or ((i / w * 255 / h) shl 8) or c }, false)
    }

    /** ⭐ Both removers, as [PhoneComfy] lists them: the quick one first. */
    var removers = listOf(ComfyRemover.QUICK, ModelCatalog.byId(ModelCatalog.RMBG3)!!.let { ComfyRemover(it.id, it.label, it) })
    override fun removers() = removers
    /** ⭐ Null for every model but Anima's DiT and, on a newer chip, MOSS-Image, as on the phone: each has a file of its own. */
    var snapRef = true
    var mossSnapRef: Boolean? = null
    override fun character(spec: ModelSpec): Boolean? = when (spec.family) { Family.ANIMA_DIT -> snapRef; Family.MOSS -> mossSnapRef; else -> null }
    /** ⭐ The middle of the picture is its subject. */
    override fun subject(p: Pix, remover: ComfyRemover, on: RenderEvents): Mat =
        Mat(p.w, p.h, FloatArray(p.w * p.h) { i -> if (i % p.w in p.w / 4 until p.w * 3 / 4 && i / p.w in p.h / 4 until p.h * 3 / 4) 1f else 0f })

    override fun upscale(p: Pix, upscaler: ComfyUpscaler, on: RenderEvents): Pix {
        upscaled += p to upscaler.id
        val k = minOf(4, 4096 / maxOf(p.w, p.h))
        require(k >= 2) { "too big to upscale" }
        return Pixels.resize(p, p.w * k, p.h * k, Scale.NEAREST)
    }

    override fun stop() { stopNow.set(true) }
    override fun free() {}
    override fun ram() = 16L * 1024 * 1024 * 1024 to 9L * 1024 * 1024 * 1024
    override val version = "test"
    override val device = "SM8750"

    companion object {
        val FLASH = ComfySong(com.abrah.nightmare.music.MusicNode.FLASH, com.abrah.nightmare.music.MusicModel.FLASH_ID, com.abrah.nightmare.music.MusicModel.FLASH_LABEL, loras = false, flash = true)
        /** ⭐ Every picture and video model of the catalog, ACE-Step and ACE-Music V1 Flash. */
        fun full(stepMs: Long = 0) = FakePhone((ModelCatalog.all + ModelCatalog.video).distinct().filter { !it.matte }, stepMs = stepMs)
            .apply { songs = listOf(ComfySong(com.abrah.nightmare.music.MusicNode.TURBO, "acestep15_turbo", "ACE-Step 1.5", true), FLASH) }
        val NAMES = mapOf(
            ComfyNames.QWEN3_4B to "qwen_3_4b.gguf", ComfyNames.QWEN3_8B to "qwen_3_8b.gguf", ComfyNames.QWEN3_06B to "Qwen3-0.6B-Base.Q8_0.gguf",
            ComfyNames.QWEN3VL_4B to "Qwen_Qwen3-VL-4B-Instruct-Q4_0.gguf", ComfyNames.QWEN3VL_8B to "Qwen_Qwen3-VL-8B-Instruct-Q4_0.gguf", ComfyNames.QWEN35_9B to "Qwen3.5-9B-Q4_0.gguf",
            ComfyNames.T5_XXL to "t5-v1_1-xxl-encoder-Q5_K_M.gguf", ComfyNames.CLIP_L to "clip_l.safetensors",
            ComfyNames.VAE_FLUX1 to "ae.safetensors", ComfyNames.VAE_FLUX2 to "flux2-vae.safetensors", ComfyNames.VAE_WAN to "wan_2.1_vae.safetensors",
        )

        fun picture(w: Int, h: Int, alpha: (Int, Int) -> Int = { _, _ -> 255 }): ByteArray =
            Png.write(Pix(w, h, IntArray(w * h) { i -> (alpha(i % w, i / w) shl 24) or ((i * 7919) and 0xFFFFFF) }, true))
    }
}

/** The desktop JVM's own picture reader, by reflection: Android's class path, which these tests compile against, has none. */
private object Jvm {
    fun read(file: File): Pix? = runCatching {
        val b = Class.forName("javax.imageio.ImageIO").getMethod("read", File::class.java).invoke(null, file) ?: return null
        fun int(name: String) = b.javaClass.getMethod(name).invoke(b) as Int
        val w = int("getWidth")
        val h = int("getHeight")
        val i = Int::class.javaPrimitiveType
        val px = b.javaClass.getMethod("getRGB", i, i, i, i, IntArray::class.java, i, i).invoke(b, 0, 0, w, h, null, 0, w) as IntArray
        val colours = b.javaClass.getMethod("getColorModel").invoke(b)
        Pix(w, h, px, Class.forName("java.awt.image.ColorModel").getMethod("hasAlpha").invoke(colours) as Boolean)
    }.getOrNull()
}

/**
 * ⭐ The ComfyUI calls on a real port, with [FakePhone] behind them: `POST /prompt` and `/ws` tried from a PC, no phone and no model.
 * Run its `main`: a port, a folder for its files, milliseconds a step, and the models to have (`z_image_turbo,anythingv5`; all without).
 */
object ComfyDevServer {
    fun start(port: Int, root: File, phone: ComfyPhone): Pair<MiniHttp, ComfyApi> {
        val api = ComfyApi(phone, ComfyFiles(root))
        val http = MiniHttp(port, { req, res ->
            val parts = req.path.trim('/').split('/').filter { it.isNotEmpty() }
            try {
                val mine = api.mine(parts) ?: throw com.abrah.nightmare.api.ApiError(404, "no such endpoint: ${req.path}")
                api.route(mine, req, res)
            } catch (e: com.abrah.nightmare.api.ApiError) {
                if (!res.started) res.json(e.code, MiniHttp.err(e.message ?: "error"))
            }
        }, admit = { true }, arrived = { true }, onDrop = { System.err.println("dropped: $it") })
        http.start()
        return http to api
    }

    @JvmStatic
    fun main(args: Array<String>) {
        val port = args.getOrNull(0)?.toInt() ?: 8188
        val root = File(args.getOrNull(1) ?: (System.getProperty("java.io.tmpdir") + "/comfy-dev"))
        val ms = args.getOrNull(2)?.toLong() ?: 50
        val ids = args.getOrNull(3)?.split(',')
        start(port, root, if (ids == null) FakePhone(stepMs = ms) else FakePhone(ids.map { ModelCatalog.byId(it)!! }, stepMs = ms))
        println("ComfyUI calls on http://127.0.0.1:$port (a fake phone: pictures are gradients)")
        Thread.currentThread().join()
    }
}
