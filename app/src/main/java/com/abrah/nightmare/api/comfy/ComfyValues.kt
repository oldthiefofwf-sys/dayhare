package com.abrah.nightmare.api.comfy

import com.abrah.nightmare.ModelSpec

/**
 * ⭐⭐ What flows through a workflow's links while it is PLANNED: every model, prompt and size is known, and a picture is a size and
 * a way to make it. So the whole graph is checked, and refused, before a single step is rendered; running it is then only asking the
 * output nodes for their pictures.
 */
class Exec(
    val phone: ComfyPhone, val on: RenderEvents,
    val files: ComfyFiles? = null,
    /** The workflow as it came, which goes into every PNG it saves. */
    val prompt: String? = null,
    /** ⭐ The app's canvas shows what an output node ends with, and keeps it its own way: then no file is written here ([ComfyCanvas]). */
    val show: ((node: String, pictures: List<Pix>) -> Unit)? = null,
    /** …and so with a clip or a song. */
    val showClip: ((node: String, clip: ClipFile) -> Unit)? = null,
    /** Hands a finished picture to whoever listens on the WebSocket (SaveImageWebsocket). */
    val push: (ByteArray) -> Unit = {},
)

/** A failure while running, with the node it happened in. */
class NodeFailed(val node: String, cause: Throwable) : Exception(cause.message ?: cause.javaClass.simpleName, cause)

internal inline fun <T> at(node: String, make: () -> T): T = try {
    make()
} catch (e: ComfyStopped) {
    throw e
} catch (e: NodeFailed) {
    throw e
} catch (e: Throwable) {
    throw NodeFailed(node, e)
}

/** [n] pictures of one size. ⚠ Made once, whoever asks; a picture of another size than planned is brought to it. */
class ImageV(val node: String, val n: Int, val w: Int, val h: Int, val alpha: Boolean = false, private val make: (Exec) -> List<Pix>) {
    private var made: List<Pix>? = null
    fun get(x: Exec): List<Pix> = made ?: at(node) { make(x).map { if (it.w == w && it.h == h) it else Pixels.resize(it, w, h, Scale.AREA) } }.also { made = it }

    /** The same pictures through [f], which changes no size. */
    fun map(node: String, alpha: Boolean = this.alpha, f: (Pix) -> Pix) = ImageV(node, n, w, h, alpha) { x -> get(x).map(f) }
    fun to(node: String, tw: Int, th: Int, alpha: Boolean = this.alpha, f: (Pix) -> Pix) = ImageV(node, n, tw, th, alpha) { x -> get(x).map(f) }
}

class MaskV(val node: String, val n: Int, val w: Int, val h: Int, private val make: (Exec) -> List<Mat>) {
    private var made: List<Mat>? = null
    fun get(x: Exec): List<Mat> = made ?: at(node) { make(x) }.also { made = it }
    fun map(node: String, f: (Mat) -> Mat) = MaskV(node, n, w, h) { x -> get(x).map(f) }
    fun to(node: String, tw: Int, th: Int, f: (Mat) -> Mat) = MaskV(node, n, tw, th) { x -> get(x).map(f) }
}

/**
 * ⭐ A checkpoint with what was patched onto it. [guidancePatches]: nodes that change how cfg is applied, by id and class. They do
 * nothing at cfg 1.0, so whether one can be let through is known only at the sampler.
 */
data class ModelV(
    val spec: ModelSpec, val loras: List<LoraUse> = emptyList(), val shift: Double? = null,
    val guidancePatches: List<Pair<String, String>> = emptyList(),
)

/** ⭐ A text encoder: a checkpoint's own ([owner]; [song] for a music model that is one file), or files loaded beside it. */
class ClipV(val owner: ModelSpec?, val parts: List<ComfyPart>, val from: String, val song: ComfySong? = null)

class VaeV(val owner: ModelSpec?, val part: ComfyPart?, val from: String, val song: ComfySong? = null)

/**
 * ⭐ The score (or the plan) AceMusicFlashGenerateABC stands for. The engine writes it and sings from it in one go and gives out no text of it, so what
 * goes along the wire says only that there is to be one, and for which words.
 */
class ScoreV(val caption: String, val lyrics: String, val seed: Long) {
    override fun toString() = "(the phone's engine writes this while it makes the song, and keeps it to itself)"
}

class ControlV(val type: String?, val name: String)

/** ⭐ A model that tells the subject of a picture from its background. */
class RemoverV(val remover: ComfyRemover)

class ControlUse(val type: String?, val name: String, val image: ImageV, val strength: Double, val node: String, val start: Double = 0.0, /** Null where the node has no such setting. */ val end: Double? = null)

/** ⭐ A prompt with what is attached to it. [clip] is null for an empty conditioning. */
data class CondV(
    val text: String,
    val clip: ClipV?,
    val zeroed: Boolean = false,
    val guidance: Double? = null,
    val references: List<ImageV> = emptyList(),
    val controls: List<ControlUse> = emptyList(),
    /** A song's: its words, tempo and key. */
    val song: SongWords? = null,
)

/** ⭐ A latent. The engine keeps its own to itself, so here it is a size, and the picture it decodes to. */
sealed class LatentV(val n: Int, val w: Int, val h: Int, val mask: MaskV?) {
    /** The picture this decodes to, by [vae]. Null for an empty one. */
    abstract fun picture(vae: VaeV, node: String): ImageV?
    abstract fun masked(m: MaskV?): LatentV
    /** ⭐ Makes what a sampler was asked for, on that sampler's own turn. */
    open fun run(x: Exec) {}
}

class EmptyLatent(n: Int, w: Int, h: Int, mask: MaskV? = null) : LatentV(n, w, h, mask) {
    override fun picture(vae: VaeV, node: String): ImageV? = null
    override fun masked(m: MaskV?) = EmptyLatent(n, w, h, m)
}

/** A picture on its way into a sampler. ⚠ Not run through the VAE and back: decoding it at once gives the picture itself. */
class EncodedLatent(val image: ImageV, val vae: VaeV, mask: MaskV? = null) : LatentV(image.n, image.w, image.h, mask) {
    override fun picture(vae: VaeV, node: String): ImageV = image
    override fun masked(m: MaskV?) = EncodedLatent(image, vae, m)
}

/** What a sampler made. */
class SampledLatent(val job: SamplePlan, mask: MaskV? = null) : LatentV(job.n, job.outW, job.outH, mask) {
    override fun picture(vae: VaeV, node: String): ImageV = job.picture(vae)
    override fun masked(m: MaskV?) = SampledLatent(job, m)
    override fun run(x: Exec) = job.run(x)
}

/** A latent changed in size or number, which here is done to its picture. */
class ReshapedLatent(val from: LatentV, n: Int, w: Int, h: Int, mask: MaskV?, private val f: (ImageV) -> ImageV) : LatentV(n, w, h, mask) {
    override fun picture(vae: VaeV, node: String): ImageV? = from.picture(vae, node)?.let(f)
    override fun masked(m: MaskV?) = ReshapedLatent(from, n, w, h, m, f)
}

class SamplerV(val name: String)

/** ⭐ A list of noise levels as the engine takes one: how many steps, on which schedule, from how far in. */
class SigmasV(val schedule: String, val steps: Int, val denoise: Double)

class NoiseV(val seed: Long)

class GuiderV(val model: ModelV, val positive: CondV, val negative: CondV?, val cfg: Double)

/** An input that has a value but whose node failed: whoever reads it is left out quietly, as the first failure is said already. */
object Broken

/** The name ComfyUI gives the type of [v]. */
fun typeOf(v: Any?): String = when (v) {
    is ImageV, is FramesV -> "IMAGE"; is SoundV -> "AUDIO"; is VideoV -> "VIDEO"; is SongModelV -> "MODEL"
    is MaskV -> "MASK"; is ModelV -> "MODEL"; is ClipV -> "CLIP"; is VaeV -> "VAE"
    is CondV -> "CONDITIONING"; is LatentV -> "LATENT"; is ControlV -> "CONTROL_NET"; is ComfyUpscaler -> "UPSCALE_MODEL"; is RemoverV -> "BACKGROUND_REMOVAL"
    is SamplerV -> "SAMPLER"; is SigmasV -> "SIGMAS"; is NoiseV -> "NOISE"; is GuiderV -> "GUIDER"
    is Long, is Int -> "INT"; is Double -> "FLOAT"; is Boolean -> "BOOLEAN"; is String, is ScoreV -> "STRING"
    else -> "*"
}
