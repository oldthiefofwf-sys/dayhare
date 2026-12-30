package com.abrah.nightmare.api.comfy

import com.abrah.nightmare.Family
import com.abrah.nightmare.LoraLibrary
import com.abrah.nightmare.ModelFeatures
import com.abrah.nightmare.ModelSpec
import com.abrah.nightmare.Res
import com.abrah.nightmare.SwapInputs
import java.io.File

/**
 * ⭐⭐ What the ComfyUI layer needs of the phone, and nothing more: which files are on it, one render, one upscale, and the
 * picture codecs. The app's own implementation is [PhoneComfy]; the tests' is a fake one, so the whole protocol, translator
 * included, runs on the JVM.
 */
interface ComfyPhone {
    /** The installed picture models (no video, no background remover). */
    fun models(): List<ModelSpec>
    /** ⭐ The installed video models, and the music models that ComfyUI has nodes for. */
    fun videoModels(): List<ModelSpec> = emptyList()
    fun songModels(): List<ComfySong> = emptyList()
    /** What the music models read as their text encoders and VAE: one set for all of them. */
    fun songParts(kind: PartKind): ComfyPart? = null
    /** The sizes [spec] renders, when it is no free grid: SD 1.5's 512 and its installed patches. */
    fun sizes(spec: ModelSpec): List<Res>
    /** The installed LoRA files, and the model family one was trained for. */
    fun loras(): List<String>
    fun loraBase(name: String): LoraLibrary.Base
    fun upscalers(): List<ComfyUpscaler>
    /** The background removers installed, the quick one first: never among [models], they make no picture of their own. */
    fun removers(): List<ComfyRemover> = emptyList()
    /** ⭐ Whether [spec] can draw the character of a reference picture (Anima and MOSS-Image with SnapRef): null when it cannot here, false while its file is not installed. */
    fun character(spec: ModelSpec): Boolean? = null
    /** The ControlNet kinds installed for [spec]'s family: canny, depth, openpose. */
    fun controls(spec: ModelSpec): List<String>
    /** The ControlNet kinds [spec] can be steered by here, installed or not; none for a model that takes no ControlNet. */
    fun steers(spec: ModelSpec): List<String> =
        if ((spec.family == Family.SD15_SWAP || spec.family == Family.SDXL_SWAP) && ModelFeatures.CONTROLNET in spec.featureSet) SwapInputs.TYPES - SwapInputs.NONE
        else emptyList()
    /** Every text encoder and VAE on the phone, each once: the installed models' own first, then loose files. */
    fun parts(kind: PartKind): List<ComfyPart>
    /** Whether two files hold the same bytes: models often keep a copy each of one encoder. */
    fun same(a: String, b: String): Boolean = a == b
    /** What [spec] itself reads as its text encoder or VAE. */
    fun partsOf(spec: ModelSpec, kind: PartKind): ComfyPart?

    /** The size [decode] gives, or null when it is no picture. ⭐ [shrink]: how many times smaller than the file it is read. */
    fun sizeOf(file: File): Pair<Int, Int>?
    fun shrink(file: File): Int = 1
    fun decode(file: File): Pix
    /** [type] is png, jpeg or webp. [text] goes into a PNG as its tEXt chunks. */
    fun encode(p: Pix, type: String, quality: Int = 90, text: Map<String, String> = emptyMap()): ByteArray

    /** ⚠ Blocking, minutes long. Throws [ComfyStopped] when it was cancelled, anything else with the reason in its message. */
    fun render(job: RenderJob, on: RenderEvents): Pix
    /** [p] through [upscaler], as big as it makes it. */
    fun upscale(p: Pix, upscaler: ComfyUpscaler, on: RenderEvents): Pix
    /** ⭐ What of [p] is its subject, 1, and what is background, 0, at [p]'s own size: [remover]'s matte. */
    fun subject(p: Pix, remover: ComfyRemover, on: RenderEvents): Mat = throw UnsupportedOperationException("no background remover")
    /** ⭐ A clip, and a song: files that stay for a while. ⚠ Blocking, minutes long, as [render]. */
    fun clip(job: ClipJob, on: RenderEvents): ClipFile = throw UnsupportedOperationException("no video model")
    fun song(job: SongJob, on: RenderEvents): ClipFile = throw UnsupportedOperationException("no music model")
    /** ⭐ What the video [file] holds, or null when this phone cannot read it. */
    fun film(file: File): ClipFile? = null
    /** ⭐ The sound of the clip or song [clip] alone, as a file of [kind]. */
    fun sound(clip: File, kind: com.abrah.nightmare.music.SoundKind, on: RenderEvents): File = throw UnsupportedOperationException("no sound files")
    /** ⭐ Keeps [sound], which [sound] made of [clip], in the phone's Music folder. */
    fun toMusic(clip: File, sound: File, kind: com.abrah.nightmare.music.SoundKind, on: RenderEvents) {}
    /** Stops [render] or [upscale], from another thread. */
    fun stop()
    /** Lets go of the loaded model. */
    fun free()

    fun ram(): Pair<Long, Long>
    val version: String
    val device: String
}

/** What a render says while it runs. */
interface RenderEvents {
    fun progress(step: Int, total: Int) {}
    /** Something the caller should know: it ends up beside the result. */
    fun warn(text: String) {}
    /** ⭐ For the app's own canvas: the phase the steps belong to, the picture forming (JPEG or PNG), and a line for the run log. */
    fun phase(name: String?) {}
    fun preview(bytes: ByteArray) {}
    fun say(text: String) {}
    /** Whether to stop. Asked while waiting for the engine to be free. */
    val stopped: Boolean get() = false
}

class ComfyStopped : Exception("stopped")

/** [scale] is what the file makes of a picture, [maxEdge] the longest side it may end with. */
data class ComfyUpscaler(val id: String, val label: String, val scale: Int = 4, val maxEdge: Int = 4096)

enum class PartKind { CLIP, VAE }

/**
 * ⭐ One file a model is launched with. [slot] is the name the engine opens, [sign] what the file IS (its architecture and widths):
 * a file may stand in for another exactly when their signs are the same.
 */
data class PartFile(val slot: String, val path: String, val sign: String)

/** ⭐ A text encoder or VAE as the loaders list it. [about] is for the refusal that has to say what it is. */
data class ComfyPart(
    val name: String, val kind: PartKind, val files: List<PartFile>, val about: String = "", val unusable: String? = null,
    /** ⭐ Asked for by its network's usual file name ("ae.safetensors"), not as one file of the phone's: a model's own copy of it will do. */
    val any: Boolean = false,
)

data class LoraUse(val file: String, val strength: Double)

/** ⭐ What tells a picture's subject from its background: BiRefNet on the CPU ([spec] null), or a model that does it ([ModelSpec.matte]). */
class ComfyRemover(val id: String, val label: String, val spec: ModelSpec?) {
    companion object { val QUICK = ComfyRemover(com.abrah.nightmare.segment.Cutout.ID, com.abrah.nightmare.segment.Cutout.LABEL, null) }
}

/** [ready]: [picture] is known to be a finished edge map, taken as it is. Depth maps and skeletons are told from photos by the app itself. */
data class ControlJob(val type: String, val strength: Double, val picture: Pix, val ready: Boolean, /** The share of the steps it ends after; null = the model's own. */ val end: Double? = null)

/** ⭐ One render, every setting decided: what one KSampler comes to, for one picture. */
class RenderJob(
    val spec: ModelSpec,
    /** Slot to path: the files put in place of the model's own ([PartFile]). */
    val parts: Map<String, String> = emptyMap(),
    val loras: List<LoraUse> = emptyList(),
    val shift: Double? = null,
    val prompt: String,
    val negative: String = "",
    val steps: Int,
    val cfg: Double,
    /** One of `ModelCatalog.schedulersFor(spec.family)`. */
    val scheduler: String,
    val seed: Int,
    val denoise: Double = 1.0,
    val width: Int,
    val height: Int,
    /** A fixed-canvas family's shape, else null. */
    val aspect: String? = null,
    /** The picture to start from. With [mask], only what it marks is redrawn, and the result has this picture's size. */
    val image: Pix? = null,
    val mask: Mat? = null,
    val references: List<Pix> = emptyList(),
    val control: ControlJob? = null,
    /** SD 1.5 and SDXL: [image] is redrawn in tiles at its own size, which is over what the model renders in one go. */
    val tiled: Boolean = false,
)
