package com.abrah.nightmare.api.comfy

import com.abrah.nightmare.Graph
import com.abrah.nightmare.LoraLibrary
import com.abrah.nightmare.LoraSpec
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.ModelSpec
import com.abrah.nightmare.Node
import com.abrah.nightmare.SdSampler
import com.abrah.nightmare.Source
import com.abrah.nightmare.music.MusicAudio
import com.abrah.nightmare.music.MusicNode
import com.abrah.nightmare.npu.H3Node
import com.abrah.nightmare.npu.LoadVideoNode
import com.abrah.nightmare.npu.WanA14Node
import com.abrah.nightmare.npu.WanFun
import com.abrah.nightmare.npu.WanFunNode
import com.abrah.nightmare.npu.WanNsfw13Node
import com.abrah.nightmare.npu.WanVideoNode
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** ⭐ A clip or a song as a file: one the phone made, or a video it was given. [poster] is its first picture in the canvas's store. */
class ClipFile(val path: String, val w: Int, val h: Int, val frames: Int, val fps: Double, val sound: Boolean, val poster: String? = null)

/** ⭐ What belongs to a clip or a song. It goes only into the inputs that say so ([In.clips]): a node that reads pictures would read nonsense. */
internal interface Moving

/** ⭐ One clip, or one song. ⚠ Made once, whoever asks: its frames, its sound and the whole of it are three looks at one file. */
class FilmV(
    val node: String, val w: Int, val h: Int, val frames: Int, val fps: Double, val sound: Boolean,
    /** The video it follows, whose sound it can keep. */
    val control: FilmV? = null,
    private val make: FilmV.(Exec) -> ClipFile,
) {
    private var made: ClipFile? = null
    /** Whether the workflow lays the sound of [control] under it. */
    var keepsSound = false
    /** A song asked for as an MP3. */
    var mp3 = false
    val song: Boolean get() = frames == 0

    fun get(x: Exec): ClipFile = made ?: at(node) { make(x) }.also { made = it }
}

/** A clip's pictures, one after another: `IMAGE` in ComfyUI. */
class FramesV(val film: FilmV) : Moving
/** Its sound, or a song: `AUDIO`. */
class SoundV(val film: FilmV)
/** The whole of it: `VIDEO`. */
class VideoV(val film: FilmV)

/** ⭐ A music model. It has none of a picture model's settings, so it is not a [ModelV]. */
data class SongModelV(val song: ComfySong, val loras: List<LoraUse> = emptyList()) : Moving

/** ⭐ A music model as the loaders list it. [id] is what the app's Music node calls it. [flash]: ACE-Music V1 Flash, one file with its own CLIP and VAE and nodes of its own. */
data class ComfySong(val id: String, val name: String, val label: String, val loras: Boolean, val flash: Boolean = false)

/** What a song's prompt node says beside the style. [flash] is what Flash's own says. */
class SongWords(val lyrics: String, val bpm: Int, val key: String, val language: String, val planner: Boolean, val flash: FlashWords? = null)

/** ⭐ ACE-Music V1 Flash: the length the words are set to, whether it writes a score first, and the seeds of the nodes that write. */
class FlashWords(val seconds: Double, val score: Boolean, val seeds: List<Long>)

/** ⭐ An empty clip: its size, its length in frames, and what it is to start from or follow. */
class VideoLatent(w: Int, h: Int, val frames: Int, val by: String, val start: ImageV? = null, val reference: ImageV? = null, val control: FilmV? = null) : LatentV(1, w, h, null), Moving {
    override fun picture(vae: VaeV, node: String): ImageV? = null
    override fun masked(m: MaskV?) = this
}

/** An empty song: its length. */
class SongLatent(val seconds: Double) : LatentV(1, 0, 0, null), Moving {
    override fun picture(vae: VaeV, node: String): ImageV? = null
    override fun masked(m: MaskV?) = this
}

/** ⭐ What a sampler made of a clip or a song. */
class SampledClip(val film: FilmV, val label: String, val parts: (VaeV, sound: Boolean) -> Unit) : LatentV(1, film.w, film.h, null), Moving {
    override fun picture(vae: VaeV, node: String): ImageV? = null
    override fun masked(m: MaskV?) = this
    override fun run(x: Exec) { film.get(x) }
}

/** ⭐ The first of the two samplers that share one render of Wan 2.2 14B (its high noise expert, then its low noise one): the second makes the clip. */
internal class HalfClip(val ask: ComfySample.Ask) : LatentV(1, ask.latent.w, ask.latent.h, null), Moving {
    override fun picture(vae: VaeV, node: String): ImageV? = null
    override fun masked(m: MaskV?) = this
}

/** ⭐ One clip, every setting decided. [seconds] is written as the model's own node takes it. */
class ClipJob(
    val spec: ModelSpec, val prompt: String, val negative: String, val loras: List<LoraUse>,
    val width: Int, val height: Int, val frames: Int, val seconds: String, val seed: Int,
    val start: Pix? = null, val reference: Pix? = null, val control: ClipFile? = null, val keepsSound: Boolean = false,
)

/** ⭐ One song, every setting decided. */
class SongJob(
    val song: ComfySong, val loras: List<LoraUse>, val style: String, val lyrics: String, val seconds: Int, val bpm: Int, val key: String, val language: String,
    val planner: Boolean, val steps: Int, val seed: Int, val mp3: Boolean, /** Flash's. */ val score: Boolean = false, val sampler: String = "",
)

/**
 * ⭐⭐ Clips and songs out of ComfyUI's nodes. As with a picture ([ComfySample]), one sampler comes to one run of the app's own node for
 * that model ([com.abrah.nightmare.npu.WanVideoNode] and its kin, [MusicNode]), so the engine, its memory plan and its checks are theirs.
 */
internal object ComfyClips {
    fun isVideo(spec: ModelSpec): Boolean = ModelCatalog.video.any { it.id == spec.id }

    /** The app's node that runs [spec]. */
    fun nodeOf(spec: ModelSpec): String = when (spec.id) {
        ModelCatalog.WAN22.id -> WanVideoNode.name
        ModelCatalog.WAN22_FUN.id -> WanFunNode.name
        ModelCatalog.WAN22_A14B_I2V.id -> WanA14Node.name
        ModelCatalog.WAN21_NSFW13.id -> WanNsfw13Node.name
        else -> H3Node.name
    }

    fun profile(spec: ModelSpec): WanVideoNode.WanProfile = WanVideoNode.profileOf(nodeOf(spec), WanVideoNode.deviceArch())

    private fun isH3(spec: ModelSpec) = nodeOf(spec) == H3Node.name
    private fun takesLoras(spec: ModelSpec) = spec.id != ModelCatalog.WAN22_FUN.id

    /** ⭐ The lengths [spec] makes: how its node writes one, and the frames that come of it. */
    fun lengths(spec: ModelSpec, w: Int = 0, h: Int = 0): List<Pair<String, Int>> = when {
        isH3(spec) -> H3Node.LENGTHS.filter { it <= H3Node.SHORT_MAX_FRAMES || w.toLong() * h <= H3Node.LONG_MAX_AREA }.map { H3Node.label(it) to it }
        spec.id == ModelCatalog.WAN22.id && WanVideoNode.onGen1() -> WanVideoNode.gen1Lengths().toList()
        else -> profile(spec).let { p -> (1..p.maxSeconds).map { "$it" to WanVideoNode.framesFor(it, p) } }
    }

    /** ⭐ The frames a new flow asks [spec] for: the length its node opens with. */
    fun opening(spec: ModelSpec): Int = when {
        isH3(spec) -> H3Node.framesFor(H3Node.DEFAULT_SECONDS)
        spec.id == ModelCatalog.WAN22.id && WanVideoNode.onGen1() -> WanVideoNode.gen1Frames(null)
        spec.id == ModelCatalog.WAN21_NSFW13.id -> WanVideoNode.framesFor(WanNsfw13Node.DEFAULT_SECONDS, profile(spec))
        // ⚠ Minutes a second: the 14B opens on its shortest.
        spec.id == ModelCatalog.WAN22_A14B_I2V.id -> WanVideoNode.framesFor(WanA14Node.DEFAULT_SECONDS, profile(spec))
        else -> profile(spec).let { p -> WanVideoNode.framesFor(min(WanVideoNode.openingSeconds(), p.maxSeconds), p) }
    }

    /** ⭐ The size nearest [w] x [h] that [spec] makes: its shape first. */
    fun size(spec: ModelSpec, w: Int, h: Int): Pair<Int, Int> {
        val p = profile(spec)
        if (w.toLong() * h < p.minArea) return WanVideoNode.sizeOf(mapOf("width" to "$w", "height" to "$h"), p)
        val k = min(1.0, min(sqrt(p.maxArea.toDouble() / (w.toDouble() * h)), p.maxSide.toDouble() / max(w, h)))
        return WanVideoNode.fitArea((w * k).roundToInt(), (h * k).roundToInt(), w >= h, p)
    }

    /** What starts a clip of [spec], by the node that says it. */
    private fun starts(spec: ModelSpec): String = when (spec.id) {
        ModelCatalog.WAN22.id -> "Wan22ImageToVideoLatent (start_image is optional)"
        ModelCatalog.WAN22_FUN.id -> "Wan22FunControlToVideo with ref_image and control_video"
        ModelCatalog.WAN22_A14B_I2V.id -> "WanImageToVideo with start_image"
        ModelCatalog.WAN21_NSFW13.id -> "EmptyHunyuanLatentVideo"
        ModelCatalog.MINIMAX_H3_REF.id -> "MiniMaxH3ReferenceToVideo with a picture in ref_images"
        else -> "MiniMaxH3ImageToVideo (first_frame is optional)"
    }

    // ---- the parts ---------------------------------------------------------------------------------------------------

    /**
     * ⭐ A clip's or a song's engine reads the text encoder and VAE its model came with, and there is no putting another in their place. So the
     * one that is wired has to BE that one, or be asked for by its network's usual name. Throws [Unfit].
     */
    fun own(phone: ComfyPhone, label: String, mine: ComfyPart?, files: List<PartFile>, any: Boolean, from: String, input: String) {
        if (mine == null) return
        for (f in files) {
            val same = mine.files.filter { it.sign == f.sign || STANDS_FOR[f.sign] == it.sign }
            if (same.isEmpty()) throw Unfit("${if (input == "clip_name") "the text encoder" else "the VAE"} $from (${f.sign}) is not $label's", "$input: \"${named(phone, mine)}\"")
            if (!any && same.none { it.path == f.path || phone.same(it.path, f.path) }) throw Unfit("$label runs with its own files, and $from is another one of the same kind", "$input: \"${named(phone, mine)}\"")
        }
    }

    /** ⭐ ComfyUI has one file for what the phone keeps in two kinds: Wan 2.1's VAE is also Qwen Image's and Krea 2's, and here a clip is decoded by its small one. */
    private val STANDS_FOR = mapOf(ComfyNames.VAE_WAN to ComfyNames.TAE_WAN21, ComfyNames.T5_XXL to ComfyNames.UMT5)

    /** The names the lists have for the files of [mine]. */
    private fun named(phone: ComfyPhone, mine: ComfyPart): String =
        phone.parts(mine.kind).filter { p -> p.files.any { f -> mine.files.any { it.path == f.path || phone.same(it.path, f.path) } } }.joinToString("\" or \"") { it.name }.ifEmpty { mine.name }

    private fun clips(p: PlanNode, label: String, mine: ComfyPart?, clip: ClipV?, owner: String, input: String) {
        if (clip == null || clip.owner?.id == owner) return
        val phone = p.planner.phone
        clip.song?.let { p.fail(input, "the text encoder of ${it.label} is not $label's", mine?.let { m -> "clip_name: \"${named(phone, m)}\"" }) }
        try {
            if (clip.owner != null) own(phone, label, mine, phone.partsOf(clip.owner, PartKind.CLIP)?.files.orEmpty(), false, clip.from, "clip_name")
            else for (part in clip.parts) own(phone, label, mine, part.files, part.any, clip.from, "clip_name")
        } catch (e: Unfit) { p.fail(input, e.message!!, e.instead) }
    }

    /** A check of the VAE that decodes: [sound] is the audio one. */
    private fun decoder(phone: ComfyPhone, label: String, mine: ComfyPart?, owner: String): (VaeV, Boolean) -> Unit = { vae, sound ->
        vae.song?.let { throw Unfit("the VAE of ${it.label} is not $label's", mine?.let { m -> "vae_name: \"${named(phone, m)}\"" }) }
        if (vae.owner?.id != owner) {
            val fits = mine?.copy(files = mine.files.filter { (it.sign in SOUNDS) == sound })?.takeIf { it.files.isNotEmpty() }
            own(phone, label, fits, vae.owner?.let { phone.partsOf(it, PartKind.VAE)?.files } ?: vae.part?.files.orEmpty(), vae.part?.any == true, vae.from, "vae_name")
        }
    }

    private val SOUNDS = setOf(ComfyNames.H3_SOUND, ComfyNames.ACE_VAE)

    // ---- a clip ------------------------------------------------------------------------------------------------------

    /** ⭐⭐ One sampler as one clip, or a refusal that says what to write instead. */
    fun clip(p: PlanNode, a: ComfySample.Ask): LatentV {
        val phone = p.planner.phone
        val spec = a.model.spec
        val lat = a.latent
        if (!isVideo(spec)) p.fail("model", "${spec.label} makes pictures, and this latent is a clip's", phone.videoModels().takeIf { it.isNotEmpty() }?.let { "a video model: " + ComfySample.names(it) } ?: "EmptyLatentImage; no video model is installed")
        if (lat !is VideoLatent) p.fail("latent_image", "${spec.label} makes clips, and this latent is " + (if (lat is SongLatent) "a song's" else "a picture's"), starts(spec))
        val need = when {
            spec.id == ModelCatalog.WAN22_FUN.id && lat.control == null -> "follows a video, and none is given"
            spec.id == ModelCatalog.WAN22_FUN.id && lat.start == null -> "moves a picture, and none is given"
            spec.id == ModelCatalog.WAN22_A14B_I2V.id && lat.start == null -> "sets a picture in motion, and none is given: let a picture model make the first frame"
            spec.id == ModelCatalog.MINIMAX_H3_REF.id && lat.reference == null -> "makes a clip of what is on a picture, and none is given"
            spec.id == ModelCatalog.WAN21_NSFW13.id && lat.start != null -> "makes clips from a text alone"
            spec.id != ModelCatalog.WAN22_FUN.id && lat.control != null -> "does not follow a video; " + (if (phone.videoModels().any { it.id == ModelCatalog.WAN22_FUN.id }) "\"${ModelCatalog.WAN22_FUN.id}\" does" else "${ModelCatalog.WAN22_FUN.label} does")
            spec.id != ModelCatalog.MINIMAX_H3_REF.id && lat.reference != null -> "takes no reference picture, only a first frame; ${ModelCatalog.MINIMAX_H3_REF.label} does"
            spec.id == ModelCatalog.MINIMAX_H3_REF.id && lat.start != null -> "takes a reference picture, not a first frame; ${ModelCatalog.MINIMAX_H3.label} takes one"
            else -> null
        }
        if (need != null) p.fail("latent_image", "${spec.label} $need", starts(spec))

        val mine = phone.partsOf(spec, PartKind.CLIP)
        clips(p, spec.label, mine, a.positive.clip, spec.id, a.positiveIn)
        a.negative?.takeIf { !it.zeroed }?.let { clips(p, spec.label, mine, it.clip, spec.id, "negative") }
        if (a.positive.controls.isNotEmpty()) p.fail(a.positiveIn, "${spec.label} takes no ControlNet", "Wan22FunControlToVideo with a driving video, on ${ModelCatalog.WAN22_FUN.label}")
        if (a.positive.references.isNotEmpty()) p.fail(a.positiveIn, "${spec.label} reads no ReferenceLatent", starts(spec))

        val prof = profile(spec)
        distilled(p, spec.label, a, prof.steps, ComfySamplers.ofClip(spec))
        val loras = loras(p, spec.label, a.model.loras, takesLoras(spec), if (isH3(spec)) LoraLibrary.Base.H3 else LoraLibrary.Base.WAN, phone.videoModels().filter(::takesLoras))

        val (w, h) = size(spec, lat.w, lat.h)
        if (w != lat.w || h != lat.h) p.note("made at ${w}x$h, not ${lat.w}x${lat.h}: ${spec.label} makes multiples of ${prof.grid} from ${prof.minSide} to ${prof.maxSide}, ${prof.maxArea / 1000}k pixels a frame at most", "latent_image")
        val control = lat.control
        val (seconds, frames) = if (control != null) {
            // ⚠ As long as the video it follows, at most.
            val most = min(WanFun.MAX_SECONDS * prof.fps, if (control.frames > 0) (control.frames / control.fps * prof.fps).toInt() else Int.MAX_VALUE)
            val n = lat.frames.coerceIn(WanFun.MIN_FRAMES, max(WanFun.MIN_FRAMES, most))
            if (n < lat.frames) p.note("$n frames, not ${lat.frames}: " + (if (n == WanFun.MAX_SECONDS * prof.fps) "${WanFun.MAX_SECONDS} s is the longest" else "the driving video ends there"), "latent_image")
            LoraSpec.number(n / prof.fps.toDouble()) to n
        } else {
            val all = lengths(spec, w, h)
            val pick = all.minBy { abs(it.second - lat.frames) }
            if (pick.second != lat.frames) p.note("${pick.second} frames (${LoraSpec.number(pick.second / prof.fps.toDouble())} s), not ${lat.frames}: ${spec.label} makes ${all.joinToString { "${it.second}" }}" + (if (isH3(spec)) "" else ", ${prof.fps} a second"), "latent_image")
            pick
        }

        val prompt = if (a.positive.zeroed) "" else a.positive.text
        val negative = if (a.negative == null || a.negative.zeroed) "" else a.negative.text
        val film = FilmV(p.id, w, h, frames, prof.fps.toDouble(), prof.sound || control?.sound == true, control) { x ->
            // ⚠ The picture is cut to the clip's shape here, from the middle, as ComfyUI cuts it.
            fun framed(i: ImageV?) = i?.get(x)?.first()?.let { q -> Pixels.opaque(q).let { o -> Pixels.centre(o.w, o.h, w, h).let { (cx, cy, cw, ch) -> Pixels.crop(o, cx, cy, cw, ch) } } }
            x.phone.clip(
                ClipJob(spec, prompt, negative, loras, w, h, frames, seconds, ComfySample.seed(a.seed), framed(lat.start), lat.reference?.get(x)?.first()?.let(Pixels::opaque), control?.get(x), keepsSound), x.on,
            )
        }
        return SampledClip(film, spec.label, decoder(phone, spec.label, phone.partsOf(spec, PartKind.VAE), spec.id))
    }

    /** ⭐ KSampler (Advanced) on a clip: whole, or the two halves of Wan 2.2 14B, which are one render here. */
    fun advanced(p: PlanNode, a: ComfySample.Ask, start: Int, end: Int, noise: Boolean, leftover: Boolean): LatentV {
        val from = a.latent
        val cut = end < a.steps || leftover
        if (from is HalfClip) {
            if (noise) p.fail("add_noise", "the latent still has its noise, from the sampler before", "\"disable\"")
            if (cut) p.fail("end_at_step", "a render in three parts", "two samplers: this one to the last step")
            val b = from.ask
            if (b.model.spec.id != a.model.spec.id) p.fail("model", "the two samplers of one render have different models: ${b.model.spec.label} and ${a.model.spec.label}", "the same model for both")
            // ⭐ Wan 2.2 14B is one model with two experts here: the LoRAs of both samplers go to it, each once.
            val loras = b.model.loras + a.model.loras.filter { l -> b.model.loras.none { it.file == l.file } }
            return clip(p, ComfySample.Ask(b.model.copy(loras = loras), b.positive, b.negative, b.cfg, b.sampler, b.schedule, max(a.steps, b.steps), 1.0, b.seed, b.latent, positiveIn = a.positiveIn))
        }
        if (start > 0 || !noise) p.fail(if (start > 0) "start_at_step" else "add_noise", "a clip is made whole, from its first step", "start_at_step 0 with add_noise enable; or the two samplers of Wan 2.2 14B, the first with return_with_leftover_noise enable")
        return if (cut) HalfClip(a) else clip(p, a)
    }

    /** ⭐ The engine runs a distilled model its own way: one word when something else was asked for. */
    private fun distilled(p: PlanNode, label: String, a: ComfySample.Ask, steps: Int, samplers: Set<String>) {
        if (a.steps != steps || abs(a.cfg - 1.0) > 0.01 || a.sampler !in samplers)
            p.note("$label always runs its own $steps steps at cfg 1.0 with its own sampler, which is what it is distilled for: steps, cfg, ${a.samplerIn} and ${a.scheduleIn} change nothing", "steps")
        if (a.denoise < 1.0) p.note("denoise ${ComfySample.num(a.denoise)} is taken as 1.0: a clip is always made from its first step", "denoise")
        if (a.model.guidancePatches.isNotEmpty()) p.note("${a.model.guidancePatches.first().second} does nothing at cfg 1.0")
    }

    private fun loras(p: PlanNode, label: String, asked: List<LoraUse>, takes: Boolean, base: LoraLibrary.Base, able: List<ModelSpec>): List<LoraUse> {
        val sum = LinkedHashMap<String, Double>()
        for (l in asked) sum[l.file] = (sum[l.file] ?: 0.0) + l.strength
        sum.values.removeAll { it == 0.0 }
        if (sum.isNotEmpty() && !takes) p.fail("model", "$label cannot take LoRAs", (if (able.isEmpty()) "" else "one of the models that can: " + ComfySample.names(able) + ", or ") + "no LoRA")
        for ((file, k) in sum.toMap()) {
            val of = p.planner.phone.loraBase(file)
            if (of != base && of != LoraLibrary.Base.OTHER) p.note("the LoRA \"$file\" was made for ${of.label}, not for $label: it will probably do nothing")
            val range = LoraSpec.typedRange(true)
            if (k !in range) { sum[file] = k.coerceIn(range); p.note("LoRA \"$file\": strength ${ComfySample.num(k)} is brought to ${ComfySample.num(sum[file]!!)}, the most this model's engine takes") }
        }
        return sum.map { LoraUse(it.key, it.value) }
    }

    // ---- a song ------------------------------------------------------------------------------------------------------

    const val SONG_LATENT = "EmptyAceStep1.5LatentAudio"
    const val SONG_PROMPT = "TextEncodeAceStepAudio1.5"
    const val SONG_STEPS = MusicAudio.STEPS
    const val FLASH_LATENT = "EmptyAceMusicFlashLatentAudio"
    const val FLASH_PROMPT = "TextEncodeAceMusicFlash"
    const val FLASH_SCORE = "AceMusicFlashGenerateABC"
    private const val SONG_MIN = 5
    private val SONG_MAX = MusicNode.LENGTHS.last().toInt()

    fun song(p: PlanNode, m: SongModelV): LatentV {
        val phone = p.planner.phone
        val label = m.song.label
        val lat = p.latent("latent_image") as? SongLatent ?: p.fail("latent_image", "$label makes songs, and this latent is no song's", SONG_LATENT)
        val said = p.cond("positive")
        val words = said.song
        val mine = phone.songParts(PartKind.CLIP)
        clips(p, label, mine, said.clip, m.song.id, "positive")
        if (words?.flash != null) p.fail("positive", "$FLASH_PROMPT writes for ACE-Music V1 Flash, and this is $label", SONG_PROMPT)
        if (words == null) p.note("a plain prompt says only the style: the song has no words. $SONG_PROMPT takes the lyrics, the tempo and the key", "positive")
        val steps = p.int("steps")
        val own = steps.coerceAtMost(MusicAudio.STEPS_MAX)
        if (own != steps) p.note("$own steps, not $steps: the most the engine runs", "steps")
        if (abs(p.float("cfg") - 1.0) > 0.01) p.note("$label is distilled: it runs at cfg 1.0", "cfg")
        if (p.float("denoise") < 1.0) p.note("denoise is taken as 1.0: a song is always made from nothing", "denoise")
        val seconds = lat.seconds.roundToInt().coerceIn(SONG_MIN, SONG_MAX)
        if (abs(seconds - lat.seconds) >= 1) p.note("$seconds s, not ${ComfySample.num(lat.seconds)}: the phone makes $SONG_MIN to $SONG_MAX s", "latent_image")
        val loras = loras(p, label, m.loras, m.song.loras, LoraLibrary.Base.ACE, emptyList())
        if (loras.size > 1) p.fail("model", "${loras.size} LoRAs: $label takes one", "the one that matters most")
        val seed = ComfySample.seed(p.long("seed"))
        val style = if (said.zeroed) "" else said.text
        val film = FilmV(p.id, 0, 0, 0, 0.0, true) { x ->
            x.phone.song(
                SongJob(m.song, loras, style, words?.lyrics.orEmpty(), seconds, words?.bpm ?: 0, words?.key.orEmpty(), words?.language.orEmpty(), words?.planner ?: true, own, seed, mp3), x.on,
            )
        }
        return SampledClip(film, label, decoder(phone, label, phone.songParts(PartKind.VAE), m.song.id))
    }

    /** ⭐⭐ KSampler on ACE-Music V1 Flash: the tune is written by the prompt node in ComfyUI and by the engine here, in the same run as the sound. */
    fun flash(p: PlanNode, m: SongModelV): LatentV {
        val lat = p.latent("latent_image") as? SongLatent ?: p.fail("latent_image", "${m.song.label} makes songs, and this latent is no song's", FLASH_LATENT)
        if (abs(p.float("cfg") - 1.0) > 0.01) p.note("${m.song.label} is distilled: it runs at cfg 1.0", "cfg")
        if (p.float("denoise") < 1.0) p.note("denoise is taken as 1.0: a song is always made from nothing", "denoise")
        return flash(p, m, "positive", lat.seconds, p.str("sampler_name"), "sampler_name")
    }

    /** …and on the sampler ComfyUI had for it at first, SampleAceMusicFlash, which takes the length from the prompt node. */
    fun flash(p: PlanNode, m: SongModelV, saidIn: String, asked: Double?, sampler: String, samplerIn: String): LatentV {
        val label = m.song.label
        val said = p.cond(saidIn)
        val words = said.song
        val more = words?.flash
        if (words != null && more == null) p.fail(saidIn, "$SONG_PROMPT writes for ACE-Step 1.5, and this is $label", FLASH_PROMPT)
        if (said.clip != null && said.clip.song?.id != m.song.id) p.fail(saidIn, "the text encoder ${said.clip.from} is not $label's", "the CLIP of the CheckpointLoaderSimple that loads \"${m.song.name}\"")
        if (words == null) p.note("a plain prompt says only the style: the song has no words. $FLASH_PROMPT takes the lyrics", saidIn)
        val style = if (said.zeroed) "" else said.text
        if (style.isBlank()) p.fail(saidIn, "there is no description of the song: $label makes none without", "caption: the style, the instruments, the voice and the mood")
        val steps = p.int("steps")
        val own = steps.coerceAtMost(MusicAudio.STEPS_MAX)
        if (own != steps) p.note("$own steps, not $steps: the most the engine runs", "steps")
        val runs = sampler.takeIf { it in ComfySamplers.FLASH } ?: MusicAudio.FLASH_SAMPLER.also { p.note("$label runs ab3 or euler: $it is used, not $sampler", samplerIn) }
        // ⚠ One length here: the words are set to it, and the sound is as long as they are.
        val length = more?.seconds ?: asked ?: SONG_MAX.toDouble()
        val seconds = length.roundToInt().coerceIn(SONG_MIN, SONG_MAX)
        if (abs(seconds - length) >= 1) p.note("$seconds s, not ${ComfySample.num(length)}: the phone makes $SONG_MIN to $SONG_MAX s", saidIn)
        else if (asked != null && abs(asked - length) >= 1) p.note("$seconds s, the length the words are set to, not the latent's ${ComfySample.num(asked)}: wire $FLASH_PROMPT's seconds into $FLASH_LATENT", "latent_image")
        loras(p, label, m.loras, m.song.loras, LoraLibrary.Base.ACE, emptyList())
        // ⭐ One seed in the engine, for the tune and the sound: the same in every node it is that one, else a number that changes with any of them.
        val seed = ComfySample.seed((listOf(p.long("seed")) + more?.seeds.orEmpty()).let { s -> if (s.distinct().size == 1) s[0] else s.reduce { a, b -> a * 31 + b } })
        val film = FilmV(p.id, 0, 0, 0, 0.0, true) { x ->
            x.phone.song(SongJob(m.song, emptyList(), style, words?.lyrics.orEmpty(), seconds, 0, "", "", true, own, seed, mp3, more?.score == true, runs), x.on)
        }
        return SampledClip(film, label) { vae, _ ->
            if (vae.song?.id != m.song.id) throw Unfit("the VAE ${vae.from} is not $label's", "the VAE of the CheckpointLoaderSimple that loads \"${m.song.name}\"")
        }
    }

    // ---- as flows of the app's own nodes -----------------------------------------------------------------------------

    /** ⭐⭐ [job] as a flow of the app's own nodes, its clip the last one's. [file] writes a picture where `core.image` reads it. ⚠ Pure. */
    fun graph(job: ClipJob, file: (String, Pix) -> String): Graph {
        val nodes = ArrayList<Node>()
        nodes += Node("prompt", "core.prompt", params = mapOf("prompt" to job.prompt, "negative" to job.negative))
        val inputs = linkedMapOf("prompt" to Source("prompt", "prompt"))
        fun picture(port: String, p: Pix) { nodes += Node(port, "core.image", params = mapOf("uri" to file(port, p))); inputs[port] = Source(port, "image") }
        job.start?.let { picture("image", it) }
        job.reference?.let { picture(H3Node.REFERENCE, it) }
        val type = nodeOf(job.spec)
        val params = linkedMapOf("width" to "${job.width}", "height" to "${job.height}", "seed" to "${job.seed}", "x" to "0", "y" to "0", "w" to "1", "h" to "1")
        if (job.control != null) {
            nodes += Node("driving", LoadVideoNode.name, params = mapOf("uri" to job.control.path))
            inputs[WanFunNode.CONTROL] = Source("driving", "video")
            params += mapOf(WanFun.START to "0.0", WanFun.END to job.seconds, WanFun.KEEP_AUDIO to "${job.keepsSound}")
        } else params["seconds"] = job.seconds
        if (job.loras.isNotEmpty()) params[SdSampler.LORAS] = written(job.loras)
        return Graph(nodes + Node("render", type, params, inputs))
    }

    fun graph(job: SongJob): Graph = Graph(listOf(
        Node("prompt", "core.prompt", params = mapOf("prompt" to job.style)),
        Node(
            "render", MusicNode.name,
            linkedMapOf(
                MusicNode.MODEL to job.song.id, MusicNode.LYRICS to job.lyrics, MusicNode.SECONDS to "${job.seconds}", MusicNode.BPM to "${job.bpm}",
                MusicNode.KEY to job.key.ifBlank { MusicAudio.AUTO_KEY }, MusicNode.LANGUAGE to job.language, "seed" to "${job.seed}", MusicNode.PLANNER to "${job.planner}", MusicNode.STEPS to "${job.steps}",
                MusicNode.MP3 to "${job.mp3}",
            ).also {
                if (job.loras.isNotEmpty()) it[SdSampler.LORAS] = written(job.loras)
                if (job.song.flash) { it[MusicNode.FLASH_SCORE] = "${job.score}"; it[MusicNode.FLASH_SAMPLER] = job.sampler }
            },
            mapOf("prompt" to Source("prompt", "prompt")),
        ),
    ))

    private fun written(loras: List<LoraUse>) = loras.joinToString(", ") { "${it.file}@${LoraSpec.number(it.strength)}" }
}
