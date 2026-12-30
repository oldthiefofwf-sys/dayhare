package com.abrah.nightmare.canvas

import com.abrah.nightmare.Graph
import com.abrah.nightmare.LoraSpec
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.ModelSpec
import com.abrah.nightmare.Node
import com.abrah.nightmare.Source
import com.abrah.nightmare.api.comfy.ComfyCanvas
import com.abrah.nightmare.api.comfy.ComfyClips
import com.abrah.nightmare.music.MusicAudio
import com.abrah.nightmare.music.MusicModel
import com.abrah.nightmare.music.MusicNode
import com.abrah.nightmare.npu.VideoPrompts
import kotlin.math.roundToInt
import kotlin.math.sqrt

/*
 * ⭐⭐ The recommended flows for clips and songs, of ComfyUI's nodes and wired as its templates are. What ComfyUI does with another node for
 * each model (the empty clip, or the picture it starts from) is another node here too: [comfyVideoWorkflow] is laid out for ONE model.
 */

const val COMFY_T2V = "comfy_t2v"
const val COMFY_I2V = "comfy_i2v"
const val COMFY_H3REF = "comfy_h3_ref"
const val COMFY_T2V14 = "comfy_t2v14"
const val COMFY_MOTION = "comfy_motion"
const val COMFY_MUSIC = "comfy_music"
const val COMFY_MUSIC_FLASH = "comfy_music_flash"

/** The node a clip starts from, called what ComfyUI calls it: another one for each model. */
private fun begin(cls: String, params: Map<String, String>, vararg wires: Pair<String, Source>) = comfyNode(ComfyCanvas.of(ComfyCanvas.PREFIX + cls)!!.defaultId, cls, params, *wires)

private const val SIZE = "Get Image Size"
private const val SCALED = "Scale Image to Total Pixels"
private const val ZERO = "ConditioningZeroOut"
private const val CREATE = "Create Video"

/** ⭐ The lists' own entries for what Wan 2.2 14B came with: named in a flow with a second model, where an empty list would start on the first one's. */
private const val WAN_CLIP = "umt5-xxl-encoder-Q4_K_M.gguf"
private const val WAN_VAE = "taew2_1.safetensors"
internal val WAN_PARTS = setOf(WAN_CLIP, WAN_VAE)

/** H3's second VAE, the one for its sound: an empty list starts on the first. */
private const val H3_SOUND = "minimax_h3_audio_vae_fp32.safetensors"

/** ⭐ The video model a new flow is laid out for: Wan 2.2 5B, or one that is on the phone when that is not. */
private fun videoModel(i2v: Boolean): ModelSpec {
    val able = if (i2v) listOf(ModelCatalog.WAN22, ModelCatalog.WAN22_A14B_I2V, ModelCatalog.MINIMAX_H3) else listOf(ModelCatalog.WAN22, ModelCatalog.WAN21_NSFW13, ModelCatalog.MINIMAX_H3)
    return able.firstOrNull { it.id in ModelCatalog.installedVideoIds } ?: ModelCatalog.WAN22
}

private fun h3(spec: ModelSpec) = spec.id == ModelCatalog.MINIMAX_H3.id || spec.id == ModelCatalog.MINIMAX_H3_REF.id

private fun videoLoaders(spec: ModelSpec): Array<Node?> = arrayOf(
    comfyNode(UNET, "UNETLoader", mapOf("unet_name" to spec.id)),
    comfyNode(CLIP, "CLIPLoader", mapOf("type" to if (h3(spec)) "minimax" else "wan")),
    comfyNode(VAE, "VAELoader"),
    if (h3(spec)) comfyNode("$VAE 2", "VAELoader", mapOf("vae_name" to H3_SOUND)) else null,
)

/** ⚠ At cfg 1 a negative prompt is never read: the prompt zeroed out stands there, as in ComfyUI's templates for distilled models. */
private fun zero(of: Source = POSITIVE) = comfyNode(ZERO, "ConditioningZeroOut", emptyMap(), "conditioning" to of)
private val ZEROED = from(ZERO, "CONDITIONING")

/** …and an empty one where the prompt is in the node that makes the clip: nothing before the sampler could be zeroed out. */
private fun unread() = text("Negative", "")

private fun size(w: Int, h: Int) = mapOf("width" to w.toString(), "height" to h.toString())

/** ⭐ …or the shape of the picture it starts from, its sides on the grid the model wants. */
private val AS_PICTURE = mapOf(ComfyCanvas.AS_PORTS to "height,width")
private val BY_PICTURE = arrayOf("width" to from(SIZE, "width"), "height" to from(SIZE, "height"))
private const val GRID = 32
private val PIXELS = 832 * 480 / (1024.0 * 1024.0)

private fun decodeSound() = comfyNode("VAE Decode Audio", "VAEDecodeAudio", emptyMap(), "samples" to from(SAMPLER, "LATENT"), "vae" to from("$VAE 2", "VAE"))

private fun create(spec: ModelSpec, images: Source = from("VAE Decode", "IMAGE"), audio: Source? = if (h3(spec)) from("VAE Decode Audio", "AUDIO") else null) = comfyNode(
    CREATE, "CreateVideo", mapOf("fps" to ComfyClips.profile(spec).fps.toString()), *listOfNotNull("images" to images, audio?.let { "audio" to it }).toTypedArray(),
)

private fun saveVideo() = comfyNode("Save Video", "SaveVideo", emptyMap(), "video" to from(CREATE, "VIDEO"))

/** The sampler, the decoders and the file: the end of every clip. */
private fun FlowSheet.ending(spec: ModelSpec, positive: Source, latent: Source, negative: Source = ZEROED): Workflow =
    column(sampler(spec, positive, negative, latent))
        .column(decode(), if (h3(spec)) decodeSound() else null)
        .column(create(spec)).column(saveVideo()).workflow()

/** ⭐ [COMFY_T2V] and [COMFY_I2V], for [spec]. */
fun comfyVideoWorkflow(i2v: Boolean, spec: ModelSpec = videoModel(i2v)): Workflow {
    val said = VideoPrompts.forType(ComfyClips.nodeOf(spec), i2v)
    val length = mapOf("length" to ComfyClips.opening(spec).toString())
    val sized = if (i2v) AS_PICTURE else size(832, 480)
    val shape = if (i2v) BY_PICTURE else emptyArray()
    val scaled = from(SCALED, "IMAGE")
    val sheet = FlowSheet().column(*videoLoaders(spec), if (i2v) photo() else null)
    if (h3(spec)) {
        // ⚠ H3's node reads the prompt itself.
        if (i2v) sheet.column(toSize(PIXELS, GRID)).column(comfyNode(SIZE, "GetImageSize", emptyMap(), "image" to scaled), unread())
        val first = if (i2v) arrayOf("first_frame" to scaled) else emptyArray()
        val start = "MiniMax H3 Image to Video"
        return sheet.column(begin("MiniMaxH3ImageToVideo", mapOf("prompt" to said) + sized + length, "clip" to CLIP_OUT, "vae" to VAE_OUT, *shape, *first), if (i2v) null else unread())
            .ending(spec, from(start, "positive"), from(start, "LATENT"), NEGATIVE)
    }
    sheet.column(text("Positive", said), if (i2v) toSize(PIXELS, GRID) else null)
    if (i2v) sheet.column(zero(), comfyNode(SIZE, "GetImageSize", emptyMap(), "image" to scaled))
    return when (spec.id) {
        ModelCatalog.WAN22_A14B_I2V.id ->
            sheet.column(begin("WanImageToVideo", sized + length, "positive" to POSITIVE, "negative" to ZEROED, "vae" to VAE_OUT, *shape, "start_image" to scaled))
                .column(sampler(spec, from("WanImageToVideo", "positive"), from("WanImageToVideo", "negative"), from("WanImageToVideo", "latent")))
                .column(decode()).column(create(spec)).column(saveVideo()).workflow()
        ModelCatalog.WAN21_NSFW13.id -> sheet.column(zero(), begin("EmptyHunyuanLatentVideo", sized + length)).ending(spec, POSITIVE, from("Empty Hunyuan Video 1.0 Latent", "LATENT"))
        else -> {
            val start = begin("Wan22ImageToVideoLatent", sized + length, "vae" to VAE_OUT, *shape, *(if (i2v) arrayOf("start_image" to scaled) else emptyArray()))
            (if (i2v) sheet.column(start) else sheet.column(zero(), start)).ending(spec, POSITIVE, from("Wan22ImageToVideoLatent", "LATENT"))
        }
    }
}

/** ⭐ [COMFY_H3REF]: what is on the picture, in a new scene. */
fun comfyReferenceVideoWorkflow(): Workflow {
    val spec = ModelCatalog.MINIMAX_H3_REF
    return FlowSheet().column(*videoLoaders(spec), photo())
        .column(
            unread(), // ⚠ Over it: the node below grows a port for every picture.
            begin(
                "MiniMaxH3ReferenceToVideo", mapOf("prompt" to VideoPrompts.H3_REF, "length" to ComfyClips.opening(spec).toString()) + size(384, 672),
                "clip" to CLIP_OUT, "vae" to VAE_OUT, "audio_vae" to from("$VAE 2", "VAE"), "ref_images.ref_image_0" to PHOTO_OUT,
            ),
        )
        .ending(spec, from("MiniMax H3 Reference to Video", "positive"), from("MiniMax H3 Reference to Video", "LATENT"), NEGATIVE)
}

/**
 * ⭐ [COMFY_T2V14]: the selected picture model makes the first frame, Wan 2.2 14B sets it in motion. One prompt for both, each through its own
 * text encoder. ⚠ Every list is named: with two models in a flow an empty one would start on the first model's.
 * ⚠ The clip's size is the picture's shape as this is laid out, a number like ComfyUI's: with nodes that measure the picture the flow is
 * wider than a phone shows.
 */
fun comfyPictureToVideoWorkflow(): Workflow {
    val picture = picked()
    val spec = ModelCatalog.WAN22_A14B_I2V
    val prompt = arrayOf("text" to from("Prompt", "STRING"))
    val wired = mapOf(ComfyCanvas.AS_PORTS to "text")
    val (w, h) = picture.bornAt.let { b -> sqrt(PIXELS * 1024 * 1024 / (b.width.toDouble() * b.height)).let { k -> ComfyClips.size(spec, (b.width * k).roundToInt(), (b.height * k).roundToInt()) } }
    val start = "WanImageToVideo"
    return FlowSheet()
        .column(
            comfyNode(UNET, "UNETLoader", mapOf("unet_name" to picture.id)), comfyNode(CLIP, "CLIPLoader"), comfyNode(VAE, "VAELoader"), empty(picture),
            comfyNode("$UNET 2", "UNETLoader", mapOf("unet_name" to spec.id)),
            comfyNode("$CLIP 2", "CLIPLoader", mapOf("type" to "wan", "clip_name" to WAN_CLIP)), comfyNode("$VAE 2", "VAELoader", mapOf("vae_name" to WAN_VAE)),
            comfyNode("Prompt", "PrimitiveStringMultiline", mapOf("value" to VideoPrompts.WAN14_T2V)),
        )
        .column(comfyNode("Positive", "CLIPTextEncode", wired, "clip" to CLIP_OUT, *prompt), text("Negative", DEFAULT_NEGATIVE), comfyNode("Positive 2", "CLIPTextEncode", wired, "clip" to from("$CLIP 2", "CLIP"), *prompt))
        .column(sampler(picture, POSITIVE, NEGATIVE, from("Empty Latent Image", "LATENT")), zero(from("Positive 2", "CONDITIONING")))
        .column(decode())
        .column(
            begin(
                start, size(w, h) + ("length" to ComfyClips.opening(spec).toString()),
                "positive" to from("Positive 2", "CONDITIONING"), "negative" to ZEROED, "vae" to from("$VAE 2", "VAE"), "start_image" to from("VAE Decode", "IMAGE"),
            ),
            comfyNode("Preview Image", "PreviewImage", emptyMap(), "images" to from("VAE Decode", "IMAGE")),
        )
        .column(comfyNode("$SAMPLER 2", "KSampler", numbers(spec), "model" to from("$UNET 2", "MODEL"), "positive" to from(start, "positive"), "negative" to from(start, "negative"), "latent_image" to from(start, "latent")))
        .column(comfyNode("VAE Decode 2", "VAEDecode", emptyMap(), "samples" to from("$SAMPLER 2", "LATENT"), "vae" to from("$VAE 2", "VAE")))
        .column(create(spec, from("VAE Decode 2", "IMAGE"))).column(saveVideo()).workflow()
}

/** ⭐ [COMFY_MOTION]: the picture moves like the person in the video. ⚠ The video as it is: the phone finds the pose in it by itself. */
fun comfyMotionWorkflow(): Workflow {
    val spec = ModelCatalog.WAN22_FUN
    val parts = "Get Video Components"
    return FlowSheet().column(*videoLoaders(spec), photo())
        .column(text("Positive", VideoPrompts.MOTION), comfyNode("Load Video", "LoadVideo"))
        .column(zero(), comfyNode(parts, "GetVideoComponents", emptyMap(), "video" to from("Load Video", "VIDEO")))
        .column(
            begin(
                "Wan22FunControlToVideo", size(480, 832) + ("length" to (5 * ComfyClips.profile(spec).fps + 1).toString()),
                "positive" to POSITIVE, "negative" to ZEROED, "vae" to VAE_OUT, "ref_image" to PHOTO_OUT, "control_video" to from(parts, "images"),
            ),
        )
        .column(sampler(spec, from("Wan22FunControlToVideo", "positive"), from("Wan22FunControlToVideo", "negative"), from("Wan22FunControlToVideo", "latent")))
        .column(decode()).column(create(spec)).column(saveVideo()).workflow()
}

/** ⭐ [COMFY_MUSIC]: ACE-Step 1.5, the style and the words in one node. */
fun comfyMusicWorkflow(model: String = MusicModel.ID): Workflow {
    val seconds = MusicNode.DEFAULT_SECONDS
    return FlowSheet()
        .column(
            comfyNode(UNET, "UNETLoader", mapOf("unet_name" to model)), comfyNode(DUAL, "DualCLIPLoader", mapOf("type" to "ace")), comfyNode(VAE, "VAELoader"),
            comfyNode("Empty Ace Step 1.5 Latent Audio", ComfyClips.SONG_LATENT, mapOf("seconds" to seconds)),
        )
        .column(comfyNode(SONG, ComfyClips.SONG_PROMPT, mapOf("tags" to MUSIC_PROMPT, "lyrics" to MUSIC_LYRICS, "duration" to seconds), "clip" to from(DUAL, "CLIP")))
        .column(zero(from(SONG, "CONDITIONING")))
        .column(
            comfyNode(
                SAMPLER, "KSampler", mapOf("steps" to ComfyClips.SONG_STEPS.toString(), "cfg" to "1", "sampler_name" to "euler", "scheduler" to "simple"),
                "model" to MODEL_OUT, "positive" to from(SONG, "CONDITIONING"), "negative" to ZEROED, "latent_image" to from("Empty Ace Step 1.5 Latent Audio", "LATENT"),
            ),
        )
        .column(comfyNode("VAE Decode Audio", "VAEDecodeAudio", emptyMap(), "samples" to from(SAMPLER, "LATENT"), "vae" to VAE_OUT))
        .column(comfyNode("Save Audio (Advanced)", "SaveAudioAdvanced", mapOf("format" to "mp3", "format.quality" to "V0"), "audio" to from("VAE Decode Audio", "AUDIO"))).workflow()
}

/** ⭐ [COMFY_MUSIC_FLASH]: ACE-Music V1 Flash, wired as ComfyUI's template is. ⚠ Load Checkpoint, not three loaders: the model is published as one file, its CLIP and VAE inside. */
fun comfyFlashWorkflow(): Workflow {
    val load = "Load Checkpoint"
    val write = "ACE Music Flash Generate Music"
    val empty = "Empty ACE Music Flash Latent Audio"
    return FlowSheet()
        .column(comfyNode(load, "CheckpointLoaderSimple", mapOf("ckpt_name" to MusicModel.FLASH_ID)))
        .column(comfyNode(write, ComfyClips.FLASH_PROMPT, mapOf("caption" to MUSIC_PROMPT, "lyrics" to MUSIC_LYRICS, "duration" to MusicNode.DEFAULT_SECONDS), "clip" to from(load, "CLIP")))
        .column(zero(from(write, "CONDITIONING")), comfyNode(empty, ComfyClips.FLASH_LATENT, emptyMap(), "seconds" to from(write, "seconds")))
        .column(
            comfyNode(
                SAMPLER, "KSampler", mapOf("steps" to MusicAudio.FLASH_STEPS.toString(), "cfg" to "1", "sampler_name" to MusicAudio.FLASH_SAMPLER, "scheduler" to "simple"),
                "model" to from(load, "MODEL"), "positive" to from(write, "CONDITIONING"), "negative" to ZEROED, "latent_image" to from(empty, "LATENT"),
            ),
        )
        .column(comfyNode("VAE Decode Audio", "VAEDecodeAudio", emptyMap(), "samples" to from(SAMPLER, "LATENT"), "vae" to from(load, "VAE")))
        .column(comfyNode("Save Audio (Advanced)", "SaveAudioAdvanced", mapOf("format" to "mp3", "format.quality" to "V0"), "audio" to from("VAE Decode Audio", "AUDIO"))).workflow()
}

private const val DUAL = "Load CLIP (Dual)"
private const val SONG = ComfyClips.SONG_PROMPT

/** ⭐ A video model's KSampler settings: the ones it is distilled for, which is what the engine runs anyhow. */
internal fun clipNumbers(spec: ModelSpec): Map<String, String> =
    ComfyClips.profile(spec).let { mapOf("steps" to it.steps.toString(), "cfg" to "1", "sampler_name" to it.sampler, "scheduler" to "simple") }

/**
 * ⭐ Use on the video model [spec] with [w] open: the same flow laid out for it, as each model starts its clips by another node. A prompt the
 * person wrote comes along. Null: [w] runs it already.
 */
internal fun comfyVideoFor(w: Workflow, i2v: Boolean, spec: ModelSpec): Workflow? {
    if (w.graph.nodes.any { it.params["unet_name"] == spec.id }) return null
    val made = comfyVideoWorkflow(i2v, spec)
    val said = comfyPrompts(w.graph).first?.let { it.params[comfyPromptKey(it)] }?.takeIf { it.isNotBlank() && !VideoPrompts.isDefault(it) } ?: return made
    val at = comfyPrompts(made.graph).first ?: return made
    return Workflow(made.graph.withParam(at.id, comfyPromptKey(at), said), made.positions)
}
