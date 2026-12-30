package com.abrah.nightmare.api.comfy

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import com.abrah.nightmare.AnimaControl
import com.abrah.nightmare.BuildConfig
import com.abrah.nightmare.Graph as CanvasGraph
import com.abrah.nightmare.ContextKey
import com.abrah.nightmare.ControlNetCatalog
import com.abrah.nightmare.DeviceProbe
import com.abrah.nightmare.Family
import com.abrah.nightmare.ImageStore
import com.abrah.nightmare.LoraLibrary
import com.abrah.nightmare.MediaOutputNode
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.ModelSpec
import com.abrah.nightmare.Node
import com.abrah.nightmare.NodeCtx
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.OpFailure
import com.abrah.nightmare.Ops
import com.abrah.nightmare.Port
import com.abrah.nightmare.Res
import com.abrah.nightmare.RunLock
import com.abrah.nightmare.SdSampler
import com.abrah.nightmare.SelectedModel
import com.abrah.nightmare.Source
import com.abrah.nightmare.SwapInputs
import com.abrah.nightmare.UltraFix
import com.abrah.nightmare.UpscaleNode
import com.abrah.nightmare.UpscalerCatalog
import com.abrah.nightmare.Value
import com.abrah.nightmare.Widget
import com.abrah.nightmare.music.MusicAudio
import com.abrah.nightmare.music.MusicImports
import com.abrah.nightmare.music.MusicModel
import com.abrah.nightmare.music.MusicNode
import com.abrah.nightmare.music.SongFile
import com.abrah.nightmare.music.SoundKind
import com.abrah.nightmare.api.ApiCore
import com.abrah.nightmare.api.ApiError
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CancellationException
import java.util.zip.CRC32

/** ⭐ The half of [ComfyPhone] that needs no engine: what is installed, and reading and writing pictures. */
abstract class PhoneFiles(protected val ctx: Context, private val images: ImageStore) : ComfyPhone {

    override val version: String get() = BuildConfig.VERSION_NAME
    override val device: String get() = DeviceProbe.chipName(DeviceProbe.caps().soc)
    override fun ram(): Pair<Long, Long> {
        val m = android.app.ActivityManager.MemoryInfo()
        ctx.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(m)
        return m.totalMem to m.availMem
    }

    // ---- what is installed ---------------------------------------------------------------------------------------------

    private val installed = Lately(LIST_MS) { ModelCatalog.installed(ctx).filter { !it.matte } }

    /**
     * ⚠ [ModelCatalog.installed] looks for every file of every model there is: 0.8 s with the models in Download (Xiaomi 15,
     * 2026-12-26). One workflow asks for the list up to nine times, so its check took 3 to 7 s and `/object_info` 7 s.
     * ⚠ A model deleted since is still refused before its render ([ApiCore.prepareOwn]).
     */
    override fun models(): List<ModelSpec> = installed.get()
    private val moving = Lately(LIST_MS) { ModelCatalog.video.filter { it.installed(ctx) } }
    override fun videoModels(): List<ModelSpec> = moving.get()

    private val songs = Lately<List<ComfySong>>(LIST_MS) {
        val caps = DeviceProbe.caps()
        buildList<ComfySong> {
            if (MusicModel.isInstalled(ctx)) {
                add(ComfySong(MusicNode.TURBO, MusicModel.ID, MusicModel.LABEL, loras = true))
                if (MusicModel.isXlInstalled(ctx) && MusicNode.runsOn(MusicNode.XL, caps)) add(ComfySong(MusicNode.XL, SONG_XL, MusicModel.XL_LABEL, loras = false))
                MusicImports.refresh(ctx)
                for (id in MusicImports.ids) if (MusicImports.kindOfId(id) == MusicImports.Kind.ACE_DIT) add(ComfySong(id, MusicImports.nameOf(id)!!, MusicNode.modelLabel(id), loras = true))
            }
            // ⭐ One file with everything in it: it needs nothing of ACE-Step's.
            if (MusicModel.isFlashInstalled(ctx) && MusicNode.runsOn(MusicNode.FLASH, caps)) add(ComfySong(MusicNode.FLASH, MusicModel.FLASH_ID, MusicModel.FLASH_LABEL, loras = false, flash = true))
        }
    }
    override fun songModels(): List<ComfySong> = songs.get()
    override fun songParts(kind: PartKind): ComfyPart? = ComfyParts.song(ctx, kind)

    override fun sizes(spec: ModelSpec): List<Res> =
        SelectedModel.resolutionsOf(ctx, spec).ifEmpty { listOf(spec.native) }
    override fun loras(): List<String> = LoraLibrary.installed(ctx)
    override fun loraBase(name: String): LoraLibrary.Base =
        LoraLibrary.baseOverrides(ctx)[name] ?: LoraLibrary.baseOf(File(com.abrah.nightmare.BackendProcess.lorasDir(ctx), name))
    override fun upscalers(): List<ComfyUpscaler> =
        UpscalerCatalog.installed(ctx).map { ComfyUpscaler(it.id, it.modelName(ctx), UpscaleNode.NATIVE_SCALE, UpscaleNode.MAX_OUT_EDGE) }
    private val matting = Lately(LIST_MS) {
        listOfNotNull(ComfyRemover.QUICK.takeIf { com.abrah.nightmare.segment.Cutout.isInstalled(ctx) }) +
            ModelCatalog.installed(ctx).filter { it.matte }.map { ComfyRemover(it.id, it.label, it) }
    }
    override fun removers(): List<ComfyRemover> = matting.get()
    override fun character(spec: ModelSpec): Boolean? =
        if (!com.abrah.nightmare.SnapRef.takes(spec.family, inpaint = false) || !com.abrah.nightmare.SnapRef.runsOn(DeviceProbe.caps(), com.abrah.nightmare.DitRoute.hexAnima(spec), spec.family)) null
        else if (spec.family == Family.MOSS) com.abrah.nightmare.MossSnapRef.isInstalled(ctx) else com.abrah.nightmare.SnapRef.isInstalled(ctx)
    override fun controls(spec: ModelSpec): List<String> =
        steers(spec).filter { ControlNetCatalog.isInstalled(ctx, ControlNetCatalog.idFor(spec.family, it)) }
    override fun steers(spec: ModelSpec): List<String> =
        if (!AnimaControl.takes(spec.family)) super.steers(spec)
        else AnimaControl.kindsOn(spec)

    override fun parts(kind: PartKind): List<ComfyPart> = ComfyParts.all(ctx, models() + videoModels(), kind) + songParts(kind)?.let(ComfyParts::apart).orEmpty()
    override fun same(a: String, b: String): Boolean = ComfyParts.same(File(a), File(b))
    override fun partsOf(spec: ModelSpec, kind: PartKind): ComfyPart? = ComfyParts.of(ctx, spec, kind)

    // ---- pictures ------------------------------------------------------------------------------------------------------

    /** ⚠ A memory limit: what is over it is read at half the size, as `core.image` does ([shrink] says so). */
    private fun sample(w: Int, h: Int): Int { var s = 1; while (w.toLong() / s * (h / s) > PIXELS_MAX || maxOf(w, h) / s > EDGE_MAX) s *= 2; return s }

    private fun bounds(file: File): Pair<Int, Int>? = BitmapFactory.Options().apply { inJustDecodeBounds = true }.let { o ->
        BitmapFactory.decodeFile(file.path, o)
        (o.outWidth to o.outHeight).takeIf { o.outWidth > 0 && o.outHeight > 0 }
    }

    /** ⚠ A phone photo lies on its side with a tag that says so: the size is the one it is seen at. */
    private fun turned(file: File): Boolean = runCatching {
        android.media.ExifInterface(file.path).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1) in 5..8
    }.getOrDefault(false)

    override fun shrink(file: File): Int = bounds(file)?.let { (w, h) -> sample(w, h) } ?: 1

    override fun sizeOf(file: File): Pair<Int, Int>? {
        val (w, h) = bounds(file) ?: return null
        val s = sample(w, h)
        // ⚠ As BitmapFactory rounds a sampled size: down, never to 0.
        val a = maxOf(1, w / s)
        val b = maxOf(1, h / s)
        return if (turned(file)) b to a else a to b
    }

    override fun decode(file: File): Pix {
        val (w, h) = bounds(file) ?: throw IllegalArgumentException("${file.name} is not a picture this phone can read")
        val o = BitmapFactory.Options().apply { inSampleSize = sample(w, h); inPremultiplied = false; inPreferredConfig = Bitmap.Config.ARGB_8888; inScaled = false }
        val raw = BitmapFactory.decodeFile(file.path, o) ?: throw IllegalArgumentException("${file.name} is not a picture this phone can read")
        // ⚠ An unpremultiplied bitmap cannot be drawn, and only a photo has the tag: turned pictures are read the ordinary way.
        val b = if (turned(file) || !raw.hasAlpha()) { o.inPremultiplied = true; upright(file, o) ?: raw } else raw
        // ⚠ The plan went by [sizeOf]; a decoder that rounds the other way is brought to it.
        return pix(b).let { p -> sizeOf(file)?.takeIf { it != p.w to p.h }?.let { (sw, sh) -> Pixels.resize(p, sw, sh, Scale.BILINEAR) } ?: p }
    }

    private fun upright(file: File, o: BitmapFactory.Options): Bitmap? = BitmapFactory.decodeFile(file.path, o)?.let { images.upright(it, file.readBytes()) }

    internal fun pix(b: Bitmap): Pix = IntArray(b.width * b.height).let { px -> b.getPixels(px, 0, b.width, 0, 0, b.width, b.height); Pix(b.width, b.height, px, b.hasAlpha()) }

    internal fun bitmap(p: Pix): Bitmap = Bitmap.createBitmap(p.w, p.h, Bitmap.Config.ARGB_8888).apply {
        // ⚠ Unpremultiplied while the pixels go in and while a PNG is made of them, or a masked picture loses the colours under its mask.
        if (p.alpha) isPremultiplied = false else setHasAlpha(false)
        setPixels(p.argb, 0, p.w, 0, 0, p.w, p.h)
    }

    override fun encode(p: Pix, type: String, quality: Int, text: Map<String, String>): ByteArray {
        if (type == "png") return PngText.add(if (p.alpha) Png.write(p) else ByteArrayOutputStream().also { bitmap(p).compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray(), text)
        @Suppress("DEPRECATION")
        val format = when {
            type == "jpeg" -> Bitmap.CompressFormat.JPEG
            android.os.Build.VERSION.SDK_INT >= 30 -> if (quality >= 100) Bitmap.CompressFormat.WEBP_LOSSLESS else Bitmap.CompressFormat.WEBP_LOSSY
            else -> Bitmap.CompressFormat.WEBP
        }
        val b = bitmap(p)
        if (p.alpha) b.isPremultiplied = true
        return ByteArrayOutputStream().also { b.compress(format, quality, it) }.toByteArray()
    }

    // ---- renders -------------------------------------------------------------------------------------------------------

    /** What a flow made: a picture, or a clip. */
    protected class Made(val picture: Pix? = null, val clip: ClipFile? = null)

    /** ⭐ One flow of the app's own nodes, run to what its last node makes. [make] gets a function that writes a picture to a file for `core.image`. */
    protected abstract fun made(on: RenderEvents, make: ((String, Pix) -> String) -> CanvasGraph): Made
    private fun own(on: RenderEvents, make: ((String, Pix) -> String) -> CanvasGraph): Pix = made(on, make).picture ?: throw IllegalStateException("the render gave no picture")
    private fun filmed(on: RenderEvents, make: ((String, Pix) -> String) -> CanvasGraph): ClipFile = made(on, make).clip ?: throw IllegalStateException("the render gave no clip")

    override fun clip(job: ClipJob, on: RenderEvents): ClipFile = filmed(on) { file -> ComfyClips.graph(job, file) }
    override fun song(job: SongJob, on: RenderEvents): ClipFile = filmed(on) { ComfyClips.graph(job) }

    /** [v] with what its file says of itself. */
    protected fun film(v: com.abrah.nightmare.Value.Video, poster: String?): ClipFile = film(File(v.path)).let { f -> ClipFile(v.path, v.w, v.h, v.frames, f?.fps ?: 0.0, f?.sound == true, poster) }

    override fun film(file: File): ClipFile? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(file.path)
            fun n(key: Int) = r.extractMetadata(key)?.toLongOrNull() ?: 0L
            val w = n(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).toInt()
            val h = n(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).toInt()
            val ms = n(MediaMetadataRetriever.METADATA_KEY_DURATION)
            val frames = n(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT).toInt()
            val lies = n(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180 != 0L
            if (w <= 0 || h <= 0 || ms <= 0) null
            else ClipFile(file.path, if (lies) h else w, if (lies) w else h, frames, if (frames > 0) Math.round(frames * 100_000.0 / ms) / 100.0 else 0.0, r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes")
        } catch (e: RuntimeException) {
            null
        } finally {
            runCatching { r.release() }
        }
    }

    override fun sound(clip: File, kind: SoundKind, on: RenderEvents): File {
        val out = File(File(ctx.cacheDir, "comfy-sound").apply { mkdirs() }, clip.nameWithoutExtension + kind.tag + "." + kind.ext)
        on.phase("writing the song")
        // ⚠ A song made before is not made again, and its clip outlives the sound it was made of.
        if (clip.name.startsWith(SONG) && SongFile.kept(ctx, clip) == null) on.warn("this song was made earlier and only its AAC copy is left: the ${kind.ext.uppercase()} is made of that. Another seed makes a new song")
        try {
            SongFile.write(ctx, clip, out, kind) { on.stopped }
        } catch (e: CancellationException) {
            throw ComfyStopped()
        }
        out.parentFile?.listFiles()?.sortedByDescending { it.lastModified() }?.drop(KEEP_SOUNDS)?.forEach { it.delete() }
        return out
    }

    override fun toMusic(clip: File, sound: File, kind: SoundKind, on: RenderEvents) {
        val name = (if (clip.name.startsWith(SONG)) "song_" + clip.nameWithoutExtension.removePrefix(SONG).take(12) else clip.nameWithoutExtension) + kind.tag + "." + kind.ext
        // ⭐ The same song saved again is the file that is there.
        if (MusicAudio.published(ctx, name)) return on.say("Music/Nightmare has $name already")
        runCatching { MusicAudio.publish(ctx, sound, name, on::say) }.onFailure { on.warn("the song could not be saved in Music/Nightmare: ${it.message}") }
    }

    override fun render(job: RenderJob, on: RenderEvents): Pix = own(on) { file -> PhoneComfy.graph(job, file) }

    override fun upscale(p: Pix, upscaler: ComfyUpscaler, on: RenderEvents): Pix = own(on) { file ->
        val scale = UpscaleNode.fittingScale(p.w, p.h, UpscaleNode.NATIVE_SCALE)
            ?: throw IllegalArgumentException("${p.w}x${p.h} is too big to upscale: ${UpscaleNode.MAX_OUT_EDGE / 2} px on the long side at most")
        MediaOutputNode.upscaleGraph(file("photo", p), upscaler.id, scale)
    }

    /** ⭐ The app's own Remove background: the remover on the edit sampler gives the photo back with its matte as the alpha ([com.abrah.nightmare.Matte]). */
    override fun subject(p: Pix, remover: ComfyRemover, on: RenderEvents): Mat = Pixels.channel(own(on) { file -> PhoneComfy.matte(file("photo", p), p.w, p.h, remover) }, 24)
        .let { m -> if (m.w == p.w && m.h == p.h) m else Pixels.resize(m, p.w, p.h, Scale.BILINEAR) }

    private companion object {
        /** How long one look at what is installed serves the questions that follow it. */
        const val LIST_MS = 2_000L
        const val KEEP_SOUNDS = 4
        /** How a song's clip is called ([com.abrah.nightmare.music.MusicNode]). */
        const val SONG = "music_"
        const val SONG_XL = "acestep15_xl_turbo"
        const val EDGE_MAX = 8192
        const val PIXELS_MAX = 20_000_000L
    }
}

/**
 * ⭐⭐⭐ [ComfyPhone] on the real app: every render is a flow of the app's own nodes (`core.prompt`, `core.image`, the family's
 * sampler), run by the same [ApiCore.run] as `POST /run`. So the engine, its memory plan, its routes and its checks are Nightmare's,
 * and nothing about a model is decided here.
 *
 * ⚠ [core] is an [ApiCore] of this layer's own: its picture store and its results never push out another caller's.
 */
class PhoneComfy(ctx: Context, private val core: ApiCore) : PhoneFiles(ctx, core.ops.images) {

    init { core.ops.ownTypes = mapOf(TiledRedraw.name to TiledRedraw) }

    private val work = File(ctx.cacheDir, "comfy").apply { deleteRecursively(); mkdirs() }

    /**
     * ⭐ One flow of ours: waits for the engine, runs [make]'s graph and gives its picture. [make] gets a function that writes a
     * picture to a file for `core.image`; they go when the run ends.
     */
    override fun made(on: RenderEvents, make: ((String, Pix) -> String) -> CanvasGraph): Made {
        val dir = File(work, System.nanoTime().toString(36)).apply { mkdirs() }
        try {
            val graph = make { id, p -> File(dir, "$id.png").apply { writeBytes(encode(p, "png")) }.absolutePath }
            var failed: String? = null
            RunLock.next = HOLDER
            while (true) {
                // ⚠ The app's own Run, the chat or another API call has the engine: this workflow waits its turn, and can be stopped while it does.
                while (RunLock.heldBy != null) { if (on.stopped) throw ComfyStopped(); Thread.sleep(WAIT_MS) }
                if (on.stopped) throw ComfyStopped()
                val r = try {
                    core.run(core.prepareOwn(graph)) { event, data ->
                        // ⚠ A stop that came between the look above and the start of the render found nothing to cancel.
                        if (on.stopped) core.cancel()
                        when (event) {
                            "progress" -> on.progress(data.optInt("step"), data.optInt("total"))
                            "warn" -> on.warn(data.optString("text"))
                            "done_node" -> if (data.optString("outcome") == "failed") failed = data.optString("detail")
                        }
                    }
                } catch (e: ApiError) {
                    if (e.code == 409 && RunLock.heldBy != null) continue
                    throw IllegalStateException(e.message)
                }
                if (on.stopped || r.answer.optString("error") == "cancelled") throw ComfyStopped()
                val b = r.images.lastOrNull()?.second?.let { core.ops.images.get(it) }
                if (failed != null || b == null && r.clip == null) throw IllegalStateException(failed ?: why(r.answer))
                return (r.clip?.let { Made(clip = film(it, null)) } ?: Made(pix(b!!))).also { core.ops.images.clear() }
            }
        } finally {
            RunLock.next = null
            dir.deleteRecursively()
        }
    }

    /** ⭐ Why no picture came: the backend's refusal in its own words when it did not start, else what the run said. */
    private fun why(answer: JSONObject): String =
        com.abrah.nightmare.BackendProcess.lastRefusal?.takeIf { "backend" in answer.optString("error") }
            ?: answer.optString("error").ifBlank { null } ?: answer.optJSONArray("warnings")?.optString(0)?.ifBlank { null } ?: "the render gave no picture"

    override fun stop() { core.cancel() }

    override fun free() {
        // ⚠ Only what nobody uses: never the model under the canvas's own render.
        if (!RunLock.tryAcquire(HOLDER)) return
        try { com.abrah.nightmare.BackendProcess.stop() } finally { RunLock.release(HOLDER) }
    }

    companion object {
        /**
         * ⭐⭐ [job] as a flow of the app's own nodes. [file] writes a picture where `core.image` reads it. ⚠ Pure: which node, which
         * port and which knob each part of a job goes to is all here, and `ComfyGraphTest` checks the names against the nodes.
         */
        internal fun graph(job: RenderJob, file: (String, Pix) -> String): CanvasGraph {
            val spec = job.spec
            val nodes = ArrayList<Node>()
            fun picture(id: String, p: Pix): Source { nodes += Node(id, "core.image", params = mapOf("uri" to file(id, p))); return Source(id, "image") }
            nodes += Node("prompt", "core.prompt", params = mapOf("prompt" to job.prompt, "negative" to job.negative))
            val inputs = linkedMapOf("prompt" to Source("prompt", "prompt"))
            job.image?.let { inputs["image"] = picture("image", it) }
            val parts = ComfyParts.write(job.parts)
            val params = linkedMapOf(
                "model" to spec.id, "steps" to job.steps.toString(), "cfg" to job.cfg.toString(), "seed" to job.seed.toString(),
                "denoise" to job.denoise.toString(), "scheduler" to job.scheduler,
            )
            parts?.let { params[SdSampler.PART_FILES] = it }
            if (job.tiled) {
                params[TiledRedraw.TILE] = UltraFix.tileFor(spec.family)!!.toString()
                return CanvasGraph(nodes + Node("render", TiledRedraw.name, params, inputs))
            }
            params["width"] = job.width.toString()
            params["height"] = job.height.toString()
            job.aspect?.let { params["aspect"] = it }
            job.shift?.let { params[SdSampler.SHIFT] = it.toString() }
            if (job.loras.isNotEmpty()) params[SdSampler.LORAS] = job.loras.joinToString(", ") { "${it.file}@${com.abrah.nightmare.LoraSpec.number(it.strength)}" }
            if (job.image != null) for ((k, v) in listOf("x" to "0", "y" to "0", "w" to "1", "h" to "1")) params[k] = v
            job.mask?.let { m ->
                inputs[SdSampler.MASK_PORT] = picture("mask", Pixels.grey(m))
                // ⚠ The mask is the workflow's, to the pixel: no growing, no crop around it, no blending back: [ComfySample] keeps what it does not mark.
                params += mapOf("grow" to "0", "feather" to "0", com.abrah.nightmare.MaskCropNode.ONLY_MASKED to "false", com.abrah.nightmare.PasteNode.STITCH to "false")
            }
            // ⚠ Without a picture to start from the engine still takes its first reference on `image`: the app's own Edit wires it so. This layer
            // gives one there whenever its shape allows ([ComfySample]); else all are references.
            val ports = listOf("reference") + SdSampler.EXTRA_REFS
            job.references.forEachIndexed { i, r -> inputs[ports[i]] = picture("reference_${i + 1}", r) }
            job.control?.let { c ->
                inputs[SdSampler.CONTROL] = picture("control", c.picture)
                params += mapOf(SdSampler.CONTROLNET to c.type, SdSampler.CONTROL_STRENGTH to c.strength.toString())
                if (c.ready) params[SdSampler.CONTROL_READY] = "true"
                c.end?.let { params[SdSampler.CONTROL_END] = it.toString() }
            }
            return CanvasGraph(nodes + Node("render", SdSampler.typeFor(spec.family, job.mask != null), params, inputs))
        }

        /** The [w]x[h] picture at [uri] through [remover], as the app's own flow has it, on a canvas of its shape. ⚠ Pure. */
        internal fun matte(uri: String, w: Int, h: Int, remover: ComfyRemover): CanvasGraph = CanvasGraph(listOf(
            Node("photo", "core.image", params = mapOf("uri" to uri)),
            if (remover.spec == null) Node("cut", com.abrah.nightmare.segment.CutoutNode.name, inputs = mapOf("image" to Source("photo", "image")))
            else Node(
                "cut", SdSampler.typeFor(remover.spec.family, false),
                com.abrah.nightmare.Matte.renderSize(w, h, ModelCatalog.ditMax(remover.spec.family)).let { (cw, ch) ->
                    mapOf("model" to remover.id, "width" to cw.toString(), "height" to ch.toString(), "seed" to "1", "x" to "0", "y" to "0", "w" to "1", "h" to "1")
                },
                mapOf("image" to Source("photo", "image")),
            ),
        ))

        const val HOLDER = "comfy"
        private const val WAIT_MS = 400L
    }
}

/** ⭐ What [look] finds, kept for [ms] after it was found. ⚠ One look at a time: two requests at once wait for the same one. */
internal class Lately<T : Any>(private val ms: Long, private val clock: () -> Long = { System.nanoTime() / 1_000_000 }, private val look: () -> T) {
    private var found: T? = null
    private var at = 0L

    @Synchronized
    fun get(): T = found?.takeIf { clock() - at < ms } ?: look().also { found = it; at = clock() }
}

/**
 * ⭐ A picture over what SD 1.5 or SDXL renders in one go, redrawn in tiles at its own size: the app's UltraFix, with the workflow's
 * own steps, cfg and denoise. Known to [PhoneComfy]'s flows alone (`HarnessOps.ownTypes`).
 */
internal object TiledRedraw : NodeType {
    const val TILE = "tile"
    override val name = "comfy.tiled"
    override val version = "1"
    override val inputs = listOf(Port("prompt", "PROMPT"), Port("image", "IMAGE"))
    override val outputs = listOf(Port("image", "IMAGE"))
    override val category = "generate"
    override val widgets = emptyList<Widget>()

    override fun contextKey(node: Node): ContextKey {
        val spec = ModelCatalog.byId(node.params["model"].orEmpty()) ?: throw IllegalArgumentException("no model \"${node.params["model"]}\"")
        return ContextKey(ModelCatalog.backendTypeOf(spec.id), spec.id, spec.native.width, spec.native.height, parts = node.params[SdSampler.PART_FILES]?.ifBlank { null })
    }

    override suspend fun run(ctx: NodeCtx, node: Node, inputs: Map<String, Value>): Value {
        val prompt = inputs["prompt"] as Value.Prompt
        val b = ctx.images.get((inputs["image"] as Value.Image).id) ?: throw IllegalStateException("the picture is no longer in the store")
        fun p(k: String) = node.params.getValue(k)
        val r = ctx.host.ultrafix(
            png = ImageStore.encodePng(b), width = b.width, height = b.height, prompt = prompt.positive, negative = prompt.negative,
            steps = p("steps").toInt(), cfg = p("cfg").toDouble(), seed = p("seed").toInt(), denoise = p("denoise").toDouble(),
            tileSize = p(TILE).toInt(), scheduler = p("scheduler"), onProgress = ctx.onProgress,
        )
        return when (r) {
            is Ops.Result.Err -> throw OpFailure("generate", r.code, r.body)
            is Ops.Result.Ok -> BitmapFactory.decodeByteArray(r.value.png, 0, r.value.png.size)?.let { Value.Image(ctx.images.put(it), it.width, it.height) }
                ?: throw IllegalStateException("the redrawn picture will not decode")
        }
    }
}

/** ⭐ tEXt and iTXt chunks put into a finished PNG, where ComfyUI keeps the workflow (`prompt`). ⚠ Pure. */
internal object PngText {
    fun add(png: ByteArray, text: Map<String, String>): ByteArray {
        if (text.isEmpty()) return png
        // The signature, then IHDR: 4 length, 4 type, 13 data, 4 CRC.
        val at = 8 + 25
        val out = ByteArrayOutputStream(png.size + 1024)
        out.write(png, 0, at)
        for ((k, v) in text) {
            val latin = v.all { it.code in 32..126 || it == '\n' }
            val key = k.take(79).toByteArray(Charsets.ISO_8859_1) + 0
            out.write(Png.chunk(if (latin) "tEXt" else "iTXt", if (latin) key + v.toByteArray(Charsets.ISO_8859_1) else key + byteArrayOf(0, 0, 0, 0) + v.toByteArray(Charsets.UTF_8)))
        }
        out.write(png, at, png.size - at)
        return out.toByteArray()
    }
}

/** ⭐ A PNG written here, for the pictures with a transparent part: Android's own writer drops the colours under it. ⚠ Pure. */
internal object Png {
    fun chunk(type: String, data: ByteArray): ByteArray {
        val body = type.toByteArray(Charsets.US_ASCII) + data
        val crc = CRC32().apply { update(body) }.value
        fun int(v: Long) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
        return int(data.size.toLong()) + body + int(crc)
    }

    fun write(p: Pix): ByteArray {
        val rows = ByteArray((p.w * 4 + 1) * p.h)
        var o = 0
        for (y in 0 until p.h) {
            // Filter 1 (Sub): each byte less the one a pixel before it. Good enough, and one pass.
            rows[o++] = 1
            var left = 0
            for (x in 0 until p.w) {
                val c = p.argb[y * p.w + x]
                for (s in intArrayOf(16, 8, 0, 24)) rows[o++] = ((c ushr s) - (left ushr s)).toByte()
                left = c
            }
        }
        val packed = ByteArrayOutputStream()
        java.util.zip.DeflaterOutputStream(packed, java.util.zip.Deflater(4)).use { it.write(rows) }
        fun int(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
        return byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + chunk("IHDR", int(p.w) + int(p.h) + byteArrayOf(8, 6, 0, 0, 0)) +
            chunk("IDAT", packed.toByteArray()) + chunk("IEND", ByteArray(0))
    }
}
