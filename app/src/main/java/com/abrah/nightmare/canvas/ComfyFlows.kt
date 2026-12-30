package com.abrah.nightmare.canvas

import com.abrah.nightmare.Family
import com.abrah.nightmare.Graph
import com.abrah.nightmare.H3ImageEdit
import com.abrah.nightmare.LoraSpec
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.ModelSpec
import com.abrah.nightmare.Node
import com.abrah.nightmare.SdSampler
import com.abrah.nightmare.SelectedModel
import com.abrah.nightmare.Source
import com.abrah.nightmare.api.ApiCore
import com.abrah.nightmare.api.comfy.ComfyCanvas
import com.abrah.nightmare.api.comfy.ComfyClips

/*
 * ⭐⭐ The recommended flows, of ComfyUI's own nodes (the user, 2026-12-27: "turn the old recommended flows into ComfyUI ones"). Each does
 * what one of the app's older flows did, wired as ComfyUI's templates wire it: the model, its CLIP and its VAE from three loaders, a
 * node for every step. The older ones, of the app's own nodes, stay in [RECIPES] for the API and for flows people saved ([Recipe.legacy]).
 */

const val COMFY_LORA = "comfy_lora"
const val COMFY_I2I = "comfy_i2i"
const val COMFY_INPAINT = "comfy_inpaint"
const val COMFY_CONTROL = "comfy_controlnet"
const val COMFY_UPSCALE = "comfy_upscale"
const val COMFY_EDIT = "comfy_edit"
const val COMFY_CUTOUT = "comfy_cutout"
const val COMFY_CHARACTER = "comfy_character"

internal const val UNET = "Load Diffusion Model"
internal const val CLIP = "Load CLIP"
internal const val VAE = "Load VAE"
private const val PHOTO = "Load Image"
internal const val SAMPLER = "KSampler"

internal fun from(node: String, port: String) = Source(node, port)
internal val MODEL_OUT = from(UNET, "MODEL")
internal val CLIP_OUT = from(CLIP, "CLIP")
internal val VAE_OUT = from(VAE, "VAE")
internal val PHOTO_OUT = from(PHOTO, "IMAGE")

/**
 * ⭐ Columns of nodes, left to right, each node under the one before it by its real height. ⚠ Every wire runs from one column to a later
 * one. A node that grows a picture (Load Image) goes last in its column, where there is nothing under it to cover.
 */
internal class FlowSheet {
    private val columns = ArrayList<List<Node>>()

    fun column(vararg nodes: Node?): FlowSheet = apply { columns += nodes.filterNotNull() }

    fun workflow(): Workflow {
        // ⚠ Measured in the whole flow, wires and all: a setting that is wired is a port, and higher than its row was.
        val nodes = columns.flatten()
        val box = layout(Workflow(Graph(nodes), nodes.associate { it.id to Pt(0f, 0f) }), nodes.mapNotNull { n -> ComfyCanvas.of(n.type)?.let { n.type to it } }.toMap())
            .associateBy { it.id }
        val xs = ArrayList<Float>()
        var x = LEFT
        // ⚠ The narrowest phone shows 2400 across at the smallest zoom there is: a long flow stands closer.
        val gap = when { columns.size <= 7 -> GAP_X; columns.size == 8 -> GAP_X * .6f; else -> GAP_X * .3f }
        for (c in columns) { xs += x; x += (c.maxOfOrNull { box.getValue(it.id).width } ?: 0f) + gap }
        // ⚠ A wide flow is drawn small, and the space over it shrinks with it: it starts lower, or the bar at the top covers it.
        val top = maxOf(TOP, (xs.last() + Sizes.PROSE_NODE_WIDTH) * CLEAR)
        val at = HashMap<String, Pt>()
        columns.forEachIndexed { i, c ->
            var y = top
            for (n in c) { at[n.id] = Pt(xs[i], y); y += box.getValue(n.id).height + GAP_Y }
        }
        return Workflow(Graph(nodes), at)
    }

    private companion object {
        const val GAP_X = 60f
        const val GAP_Y = 36f
        const val CLEAR = .42f
    }
}

/** ⭐ The three loaders. ⚠ The model is named only when it is not the selected one: an empty list starts on that ([ComfyCanvas.first]), or on one that is there. */
private fun loaders(spec: ModelSpec): Array<Node> = arrayOf(
    comfyNode(UNET, "UNETLoader", if (spec.id == SelectedModel.id) emptyMap() else mapOf("unet_name" to spec.id)),
    comfyNode(CLIP, "CLIPLoader"), comfyNode(VAE, "VAELoader"),
)

internal fun photo() = comfyNode(PHOTO, "LoadImage")
internal fun text(id: String, said: String) = comfyNode(id, "CLIPTextEncode", mapOf("text" to said), "clip" to CLIP_OUT)

/** ⚠ Steps and cfg are the model's own: ComfyUI's 20 steps at cfg 8 burn a picture on the distilled models most phones run. */
internal fun sampler(spec: ModelSpec, positive: Source, negative: Source, latent: Source, denoise: Double = 1.0, model: Source = MODEL_OUT) = comfyNode(
    SAMPLER, "KSampler", numbers(spec) + ("denoise" to LoraSpec.number(denoise)),
    "model" to model, "positive" to positive, "negative" to negative, "latent_image" to latent,
)

internal fun numbers(spec: ModelSpec) = if (ComfyClips.isVideo(spec)) clipNumbers(spec) else mapOf("steps" to spec.steps.toString(), "cfg" to LoraSpec.number(spec.cfg.toDouble()))
internal fun decode() = comfyNode("VAE Decode", "VAEDecode", emptyMap(), "samples" to from(SAMPLER, "LATENT"), "vae" to VAE_OUT)
private fun save(images: Source = from("VAE Decode", "IMAGE")) = comfyNode("Save Image", "SaveImage", emptyMap(), "images" to images)
internal fun empty(spec: ModelSpec) = comfyNode("Empty Latent Image", "EmptyLatentImage", mapOf("width" to spec.bornAt.width.toString(), "height" to spec.bornAt.height.toString()))

/** ⭐ A photo of any size brought to about as many pixels as [spec] renders, its shape kept: what it starts from, or reads. */
internal fun toSize(megapixels: Double, grid: Int = 1) = comfyNode("Scale Image to Total Pixels", "ImageScaleToTotalPixels", scaling(megapixels, grid), "image" to PHOTO_OUT)

/** [grid]: what both sides are a multiple of. */
internal fun scaling(megapixels: Double, grid: Int = 1) = mapOf("upscale_method" to "lanczos", "megapixels" to LoraSpec.number(megapixels)) + if (grid > 1) mapOf("resolution_steps" to grid.toString()) else emptyMap()

private fun megapixels(spec: ModelSpec): Double =
    Math.round(spec.bornAt.let { it.width.toDouble() * it.height } / (1024.0 * 1024.0) * 100) / 100.0

internal const val DEFAULT_NEGATIVE = "blurry, text, watermark"
internal val POSITIVE = from("Positive", "CONDITIONING")
internal val NEGATIVE = from("Negative", "CONDITIONING")

/** The model a flow is laid out for: the selected one, never a background remover, nor one that only fills a hole. */
internal fun picked(): ModelSpec = SelectedModel.spec.takeIf { !it.matte && !it.fill } ?: ofFamily(SelectedModel.spec.family)

/** ⭐ The selected model when it is of [family], else one of it, installed if there is one ([ctxKeyParams]). */
private fun ofFamily(family: Family, inpaint: Boolean = false): ModelSpec = ModelCatalog.byId(ctxKeyParams(inpaint, family)["model"].orEmpty()) ?: SelectedModel.spec

/** ⭐ [COMFY_LORA]: text to image with a Load LoRA between the model and the sampler. Another LoRA is another of the node after it. */
fun comfyLoraWorkflow(): Workflow {
    val spec = picked().takeIf(ApiCore::takesLoras)
        ?: ModelCatalog.all.firstOrNull { it.id in ModelCatalog.installedIds && !it.matte && !it.fill && ApiCore.takesLoras(it) } ?: picked()
    return FlowSheet()
        .column(*loaders(spec), empty(spec))
        .column(
            comfyNode("Load LoRA", "LoraLoaderModelOnly", mapOf("strength_model" to "1"), "model" to MODEL_OUT),
            text("Positive", "a red fox sitting in fresh snow, soft morning light"), text("Negative", DEFAULT_NEGATIVE),
        )
        .column(sampler(spec, POSITIVE, NEGATIVE, from("Empty Latent Image", "LATENT"), model = from("Load LoRA", "MODEL")))
        .column(decode()).column(save()).workflow()
}

/** ⭐ [COMFY_I2I]: the photo is encoded and the sampler starts from it; denoise says how much of it is redrawn. */
fun comfyImageToImageWorkflow(): Workflow {
    val spec = picked()
    return FlowSheet()
        .column(*loaders(spec), photo())
        .column(text("Positive", "the same scene as a watercolor painting, soft colors, paper texture"), text("Negative", DEFAULT_NEGATIVE), toSize(megapixels(spec)))
        .column(comfyNode("VAE Encode", "VAEEncode", emptyMap(), "pixels" to from("Scale Image to Total Pixels", "IMAGE"), "vae" to VAE_OUT))
        .column(sampler(spec, POSITIVE, NEGATIVE, from("VAE Encode", "LATENT"), REDRAWN))
        .column(decode()).column(save()).workflow()
}

/**
 * ⭐ [COMFY_INPAINT]: the mask painted on Load Image ([ComfyMaskControls]) is the only part redrawn. ⚠ The photo is not scaled: outside the
 * mask it comes back as it was, at its own size. A Fill model reads the hole through InpaintModelConditioning and fills it whole.
 */
fun comfyInpaintWorkflow(): Workflow {
    val spec = ofFamily(SelectedModel.spec.family, inpaint = true)
    val sheet = FlowSheet().column(*loaders(spec), photo())
    val positive = text("Positive", "a bunch of red tulips")
    val negative = text("Negative", DEFAULT_NEGATIVE)
    if (spec.fill) sheet.column(positive, negative).column(
        comfyNode(
            "InpaintModelConditioning", "InpaintModelConditioning", emptyMap(),
            "positive" to POSITIVE, "negative" to NEGATIVE, "vae" to VAE_OUT, "pixels" to PHOTO_OUT, "mask" to from(PHOTO, "MASK"),
        ),
    ).column(from("InpaintModelConditioning", "positive").let { sampler(spec, it, from(it.node, "negative"), from(it.node, "latent")) })
    else sheet.column(positive, negative, comfyNode("VAE Encode", "VAEEncode", emptyMap(), "pixels" to PHOTO_OUT, "vae" to VAE_OUT))
        .column(comfyNode("Set Latent Noise Mask", "SetLatentNoiseMask", emptyMap(), "samples" to from("VAE Encode", "LATENT"), "mask" to from(PHOTO, "MASK")))
        .column(sampler(spec, POSITIVE, NEGATIVE, from("Set Latent Noise Mask", "LATENT"), REDRAWN))
    return sheet.column(decode()).column(save()).workflow()
}

/** Image to image and inpaint alike ([SdSampler.INPAINT_DENOISE], the user's number of 2026-09-17). */
private val REDRAWN = SdSampler.INPAINT_DENOISE.toDouble()

/**
 * ⭐ [COMFY_CONTROL]: a photo holds the shapes, the prompt says the rest: by its edges on the Swap models, by its depth on Anima
 * ([com.abrah.nightmare.AnimaControl]), whose strength and end are its author's. The photo goes in as it is there: the phone finds its depth.
 */
fun comfyControlNetWorkflow(): Workflow {
    val spec = SelectedModel.spec.takeIf(::steerable)
        ?: ModelCatalog.all.firstOrNull { it.id in ModelCatalog.installedIds && steerable(it) } ?: ofFamily(Family.SD15_SWAP)
    val apply = "Apply ControlNet"
    val depth = spec.family == Family.ANIMA_DIT
    return FlowSheet()
        .column(*loaders(spec), photo())
        .column(
            text("Positive", "a cottage on a meadow, golden evening light, photo"), text("Negative", DEFAULT_NEGATIVE),
            comfyNode("Load ControlNet Model", "ControlNetLoader", mapOf("control_net_name" to if (depth) "depth" else "canny")),
            if (depth) null else comfyNode("Canny", "Canny", mapOf("low_threshold" to "0.2", "high_threshold" to "0.5"), "image" to PHOTO_OUT),
        )
        .column(
            comfyNode(
                apply, "ControlNetApplyAdvanced",
                if (depth) mapOf("strength" to com.abrah.nightmare.AnimaControl.STRENGTH, "end_percent" to LoraSpec.number(com.abrah.nightmare.AnimaControl.END)) else mapOf("strength" to "0.9"),
                "positive" to POSITIVE, "negative" to NEGATIVE, "control_net" to from("Load ControlNet Model", "CONTROL_NET"), "image" to if (depth) PHOTO_OUT else from("Canny", "IMAGE"),
            ),
            empty(spec),
        )
        .column(sampler(spec, from(apply, "positive"), from(apply, "negative"), from("Empty Latent Image", "LATENT")))
        .column(decode()).column(save()).workflow()
}

internal val CONTROL_FAMILIES = setOfNotNull(Family.SD15_SWAP, Family.SDXL_SWAP, Family.ANIMA_DIT.takeIf { com.abrah.nightmare.AnimaControl.inBuild })

/** ⭐ Whether [COMFY_CONTROL] can run on [spec]: Anima 2B, not 2.9B ([com.abrah.nightmare.AnimaControl.fits]). */
internal fun steerable(spec: ModelSpec): Boolean = spec.family in CONTROL_FAMILIES && com.abrah.nightmare.AnimaControl.fits(spec)

/** ⭐ [COMFY_UPSCALE]: a picture and an upscaler, no model that draws. */
fun comfyUpscaleWorkflow(): Workflow = FlowSheet()
    .column(comfyNode("Load Upscale Model", "UpscaleModelLoader"), photo())
    .column(comfyNode("Upscale Image", "ImageUpscaleWithModel", emptyMap(), "upscale_model" to from("Load Upscale Model", "UPSCALE_MODEL"), "image" to PHOTO_OUT))
    .column(save(from("Upscale Image", "IMAGE"))).workflow()

/**
 * ⭐ [COMFY_EDIT]: the photo goes to the prompt as a reference and the picture is made anew by what the prompt says of it, in the photo's own
 * shape. ⚠ The negative is the prompt zeroed out where the model runs at cfg 1, as in ComfyUI's Klein template.
 */
fun comfyEditWorkflow(): Workflow {
    val spec = SelectedModel.spec.takeIf { it.family.edit && !it.matte } ?: ofFamily(Family.FLUX2)
    val scaled = from("Scale Image to Total Pixels", "IMAGE")
    val guided = spec.cfg > 1f
    val size = "Get Image Size"
    val latent = comfyNode("Empty Latent Image", "EmptyLatentImage", mapOf(ComfyCanvas.AS_PORTS to "height,width"), "width" to from(size, "width"), "height" to from(size, "height"))
    fun reference(id: String, of: Source) = comfyNode(id, "ReferenceLatent", emptyMap(), "conditioning" to of, "latent" to from("VAE Encode", "LATENT"))
    return FlowSheet()
        .column(*loaders(spec), photo())
        // ⚠ MiniMax H3 Image smears an edit under 1536 x 1536 ([H3ImageEdit]).
        .column(
            text("Positive", "make it winter: snow on the ground and on the roofs, keep everything else"), if (guided) text("Negative", DEFAULT_NEGATIVE) else null,
            toSize(if (H3ImageEdit.isFor(spec.family)) 2.25 else 1.0),
        )
        .column(
            if (guided) null else comfyNode("ConditioningZeroOut", "ConditioningZeroOut", emptyMap(), "conditioning" to POSITIVE),
            comfyNode("VAE Encode", "VAEEncode", emptyMap(), "pixels" to scaled, "vae" to VAE_OUT), comfyNode(size, "GetImageSize", emptyMap(), "image" to scaled),
        )
        .column(reference("Reference Latent", POSITIVE), reference("Reference Latent 2", if (guided) NEGATIVE else from("ConditioningZeroOut", "CONDITIONING")), latent)
        .column(sampler(spec, from("Reference Latent", "CONDITIONING"), from("Reference Latent 2", "CONDITIONING"), from("Empty Latent Image", "LATENT")))
        .column(decode()).column(save()).workflow()
}

/** ⭐ [COMFY_CUTOUT]: ComfyUI's own way since its background removal nodes: the subject as a mask, turned over, and joined on as the alpha. */
fun comfyCutoutWorkflow(): Workflow = FlowSheet()
    .column(comfyNode("Load Background Removal Model", "LoadBackgroundRemovalModel", mapOf("bg_removal_name" to if (com.abrah.nightmare.segment.Cutout.rmbgInstead()) ModelCatalog.RMBG3 else com.abrah.nightmare.segment.Cutout.ID)), photo())
    .column(comfyNode("Remove Background", "RemoveBackground", emptyMap(), "bg_removal_model" to from("Load Background Removal Model", "bg_model"), "image" to PHOTO_OUT))
    .column(comfyNode("Invert Mask", "InvertMask", emptyMap(), "mask" to from("Remove Background", "mask")))
    .column(comfyNode("Join Image with Alpha", "JoinImageWithAlpha", emptyMap(), "image" to PHOTO_OUT, "alpha" to from("Invert Mask", "MASK")))
    .column(save(from("Join Image with Alpha", "IMAGE"))).workflow()

/** ⭐ [COMFY_CHARACTER]: the character of a picture in a new scene, on Anima. ⚠ Its own prompt ([snapRefWorkflow]): one that names hair or a face fights the picture. */
fun comfyCharacterWorkflow(): Workflow {
    val spec = ofFamily(Family.ANIMA_DIT)
    return FlowSheet()
        .column(*loaders(spec), photo())
        .column(
            text("Positive", SNAPREF_PROMPT), text("Negative", Family.ANIMA_DIT.negative),
            comfyNode("VAE Encode", "VAEEncode", emptyMap(), "pixels" to PHOTO_OUT, "vae" to VAE_OUT),
        )
        .column(comfyNode("Reference Latent", "ReferenceLatent", emptyMap(), "conditioning" to POSITIVE, "latent" to from("VAE Encode", "LATENT")), empty(spec))
        .column(sampler(spec, from("Reference Latent", "CONDITIONING"), NEGATIVE, from("Empty Latent Image", "LATENT")))
        .column(decode()).column(save()).workflow()
}

// ---- after a flow is open -------------------------------------------------------------------------------------------------

private fun Node.isComfy(vararg cls: String) = cls.any { type == ComfyCanvas.PREFIX + it }

/**
 * ⭐ What Use on [spec] sets on a flow of ComfyUI's nodes that is open: its model, and the steps, cfg and size that go with it; by node.
 * Nothing where [spec] is loaded already, so numbers somebody set stay. ⚠ Pure. Load CLIP and Load VAE follow the model on their own.
 */
internal fun comfyPointedAt(g: Graph, spec: ModelSpec): Map<String, Map<String, String>> {
    // ⭐ A background remover has a loader of its own, and no other flow may take it up.
    if (spec.matte) return g.nodes.firstOrNull { it.isComfy("LoadBackgroundRemovalModel") }?.let { mapOf(it.id to mapOf("bg_removal_name" to spec.id)) }.orEmpty()
    // ⭐ In a flow with two models, a picture's and a clip's, the one of [spec]'s own kind. ⚠ None: this flow is not for [spec].
    val video = ComfyClips.isVideo(spec)
    // ⚠ Never the one of ACE-Music V1 Flash: a Load Checkpoint too, in a flow no picture model runs.
    val loaders = g.nodes.filter { it.isComfy("UNETLoader", "CheckpointLoaderSimple") && it.params["ckpt_name"] != com.abrah.nightmare.music.MusicModel.FLASH_ID }
    val loader = loaders.firstOrNull { moves(it.params["unet_name"].orEmpty()) == video } ?: return emptyMap()
    val key = if (loader.isComfy("UNETLoader")) "unet_name" else "ckpt_name"
    val had = loader.params[key].orEmpty()
    if (had == spec.id || had.isBlank() && SelectedModel.id == spec.id) return emptyMap()
    val out = LinkedHashMap<String, Map<String, String>>()
    out[loader.id] = mapOf(key to spec.id)
    for (n in g.nodes) when {
        loaders.size > 1 && (n.isComfy("KSampler") && modelLoader(g, n) != loader.id || n.params.values.any { it in WAN_PARTS }) -> Unit
        video && !n.isComfy("KSampler") -> Unit
        // ⚠ Never a value that comes in on a wire.
        n.isComfy("KSampler") -> out[n.id] = numbers(spec).filterKeys { it !in n.inputs }
        n.isComfy("EmptyLatentImage", "EmptySD3LatentImage", "EmptyFlux2LatentImage") ->
            out[n.id] = mapOf("width" to spec.bornAt.width.toString(), "height" to spec.bornAt.height.toString()).filterKeys { it !in n.inputs }
        // ⭐ A file chosen by hand for another network fits this one no more: the list starts anew, on the model's own.
        n.isComfy("CLIPLoader", "DualCLIPLoader", "VAELoader") && ModelCatalog.byId(had)?.family?.let { it != spec.family } == true ->
            out[n.id] = n.params.keys.filter { it.startsWith("clip_name") || it == "vae_name" }.associateWith { "" }
        n.isComfy("ImageScaleToTotalPixels") && !spec.family.edit -> out[n.id] = mapOf("megapixels" to LoraSpec.number(megapixels(spec)))
    }
    return out.filterValues { it.isNotEmpty() }
}

/**
 * ⭐ A flow laid out while no model was on the phone has the numbers of the stand-in, [was]: with its loader filled by the first one
 * installed, Krea 2 Turbo ran 20 steps at cfg 7.5 on 512x512 (a fresh install, 2026-12-28). These are [spec]'s own instead; by node.
 * ⚠ Only numbers that are still as the app wrote them: one that somebody set stays, and with it the node's other ones. ⚠ Pure.
 */
internal fun comfyFirstModel(g: Graph, was: ModelSpec, spec: ModelSpec): Map<String, Map<String, String>> {
    if (was.id == spec.id || ComfyClips.isVideo(spec)) return emptyMap()
    fun size(r: com.abrah.nightmare.Res) = mapOf("width" to r.width.toString(), "height" to r.height.toString())
    fun Node.still(old: Map<String, String>) = old.all { (k, v) -> params[k] == v && k !in inputs }
    val out = LinkedHashMap<String, Map<String, String>>()
    for (n in g.nodes) when {
        n.isComfy("KSampler") -> if (n.still(numbers(was))) out[n.id] = numbers(spec)
        n.isComfy("EmptyLatentImage", "EmptySD3LatentImage", "EmptyFlux2LatentImage") ->
            if (n.still(size(was.native)) || n.still(size(was.bornAt))) out[n.id] = size(spec.bornAt)
        n.isComfy("ImageScaleToTotalPixels") && !spec.family.edit -> {
            val old = mapOf("megapixels" to LoraSpec.number(megapixels(was)))
            if (n.still(old)) out[n.id] = mapOf("megapixels" to LoraSpec.number(megapixels(spec)))
        }
    }
    return out
}

/** Whether the model [name] makes clips or songs. */
private fun moves(name: String): Boolean = ModelCatalog.byId(name)?.let(ComfyClips::isVideo) ?: (name == com.abrah.nightmare.music.MusicModel.ID || name.startsWith("acestep"))

/** The loader [sampler]'s model comes from, through the LoRAs and patches between. */
private fun modelLoader(g: Graph, sampler: Node): String? {
    var at = sampler.inputs["model"]?.let { g.byId[it.node] }
    repeat(16) { at = (at ?: return null).let { n -> n.inputs["model"]?.let { g.byId[it.node] } ?: return n.id } }
    return null
}

/** ⭐ Where a node of [comfyPrompts] keeps its text: a video or music model's own node reads the prompt itself. */
internal fun comfyPromptKey(n: Node): String = when {
    n.isComfy(ComfyClips.SONG_PROMPT) -> "tags"
    n.isComfy(ComfyClips.FLASH_PROMPT) -> "caption"
    n.isComfy("MiniMaxH3ImageToVideo", "MiniMaxH3ReferenceToVideo") -> "prompt"
    n.isComfy("PrimitiveStringMultiline", "PrimitiveString") -> "value"
    else -> "text"
}

/** ⭐ The two CLIP Text Encode nodes [g]'s sampler reads, through whatever stands between; null for one there is none of. ⚠ Pure. */
internal fun comfyPrompts(g: Graph): Pair<Node?, Node?> {
    fun said(s: Source?, negative: Boolean): Node? {
        var at = s?.let { g.byId[it.node] }
        repeat(8) {
            val n = at ?: return null
            // ⭐ A text that comes in on a wire is written where the wire starts.
            if (n.isComfy("CLIPTextEncode")) return n.inputs["text"]?.let { w -> g.byId[w.node]?.takeIf { it.isComfy("PrimitiveStringMultiline", "PrimitiveString") } } ?: n
            if (comfyPromptKey(n) != "text") return n
            // ⚠ A prompt zeroed out is no negative: the text behind it is the positive one.
            if (n.isComfy("ConditioningZeroOut")) return null
            at = (n.inputs["negative"].takeIf { negative } ?: n.inputs["conditioning"] ?: n.inputs["positive"])?.let { g.byId[it.node] }
        }
        return null
    }
    // ⭐ The sampler, or the guider that holds the texts of a SamplerCustomAdvanced.
    val sampler = g.nodes.firstOrNull { it.isComfy("KSampler", "KSamplerAdvanced", "SamplerCustom", "CFGGuider", "BasicGuider") } ?: return null to null
    return said(sampler.inputs["positive"] ?: sampler.inputs["conditioning"], false) to said(sampler.inputs["negative"], true)
}
