package com.abrah.nightmare.api.comfy

import com.abrah.nightmare.Family
import com.abrah.nightmare.LoraSpec
import com.abrah.nightmare.SdSampler
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * ⭐⭐⭐ **The ComfyUI nodes this phone runs**, by the names, inputs and outputs ComfyUI gives them. Written from its published node
 * list, none of its code: what each does here is the app's own render ([ComfySample]) or [Pixels].
 */
object ComfyNodes {
    /** ⭐ ComfyUI's entry in Load VAE for a model that renders pixels and has none. ⚠ No model here does since Iris left: known, never offered. */
    const val PIXEL_SPACE = "pixel_space"

    // ---- the inputs, in few words ------------------------------------------------------------------------------------

    internal fun link(name: String, type: String, required: Boolean = true, lazy: Boolean = false, tip: String? = null, clips: Boolean = false) = In(name, type, required, lazy = lazy, tip = tip, clips = clips)
    internal fun int(name: String, default: Long, min: Long, max: Long, step: Long = 1, required: Boolean = true, tip: String? = null) =
        In(name, "INT", required, default, min.toDouble(), max.toDouble(), step.toDouble(), tip = tip)
    internal fun float(name: String, default: Double, min: Double, max: Double, step: Double = 0.01, required: Boolean = true, tip: String? = null) =
        In(name, "FLOAT", required, default, min, max, step, tip = tip)
    internal fun text(name: String, default: String? = null, multiline: Boolean = false, required: Boolean = true, tip: String? = null) =
        In(name, "STRING", required, default, multiline = multiline, tip = tip)
    internal fun bool(name: String, default: Boolean, required: Boolean = true, tip: String? = null) = In(name, "BOOLEAN", required, default, tip = tip)
    internal fun pick(name: String, vararg options: String, default: String? = options.first(), required: Boolean = true, near: ((ComfyPhone, String) -> String?)? = null, tip: String? = null) =
        In(name, "COMBO", required, default, options = { options.toList() }, near = near, tip = tip)
    private fun file(name: String, required: Boolean = true, tip: String? = null, options: (ComfyPhone) -> List<String>, resolve: (ComfyPhone, String) -> ComfyNames.Pick<*>?) =
        In(name, "COMBO", required, options = options, resolve = resolve, tip = tip)

    internal fun seed(name: String) = In(name, "INT", true, 0L, 0.0, 18446744073709551615.0, tip = "The same seed gives the same result.")
    private fun steps(default: Long = 20, max: Long = 10000) = int("steps", default, 1, max, tip = "4 on FLUX.2 Klein, 8 on the Turbo models, 20 to 30 on the others. For a song 8 with ACE-Step 1.5, 15 with ACE-Music V1 Flash.")
    private fun cfg(default: Double = 8.0) = float("cfg", default, 0.0, 100.0, 0.1, tip = "1.0 on the distilled models (Z-Image Turbo, FLUX.2 Klein, Krea 2 Turbo…) and for a song, about 7 on SD 1.5 and 5 on SDXL.")
    private val denoise = float("denoise", 1.0, 0.0, 1.0, tip = "1.0 makes a new picture. 0.4 to 0.8 keeps that much less of the one it starts from.")

    private val samplerName = In(
        "sampler_name", "COMBO",
        options = { phone -> (ComfySamplers.samplers(phone.models().map { it.family }) + (if (phone.videoModels().isEmpty() && phone.songModels().isEmpty()) emptyList() else ComfySamplers.CLIPS) +
            (if (phone.songModels().any { it.flash }) ComfySamplers.FLASH else emptyList())).distinct().ifEmpty { listOf("euler") } },
        // ⚠ Any sampler some model here has passes this list; whether THIS model has it is the sampler node's to say.
        near = { phone, v -> phone.models().map { it.family }.distinct().map { ComfySamplers.near(v, it) }.distinct().joinToString(" or ") { "\"$it\"" }.ifEmpty { null } },
        tip = "For a song by ACE-Music V1 Flash ab3, or euler.",
    )
    private val scheduler = In("scheduler", "COMBO", options = { ComfySamplers.SCHEDULERS }, near = { _, v -> if (v == "kl_optimal") "\"karras\" or \"simple\"" else null })
    private fun scaling(name: String = "upscale_method", default: String? = null) = In(
        name, "COMBO", true, default, options = { listOf("nearest-exact", "bilinear", "area", "bicubic", "lanczos") },
        resolve = { _, v -> when (v) { "ravu" -> ComfyNames.Pick("lanczos", "lanczos", false); "bislerp" -> ComfyNames.Pick("bicubic", "bicubic", false); "nearest" -> ComfyNames.Pick("nearest-exact", "nearest-exact", false); else -> null } },
    )
    private val crop = pick("crop", "disabled", "center")
    internal const val EDGE = 16384L

    private val model = link("model", "MODEL")
    /** ⭐ …of a clip or a song too. */
    private val anyModel = link("model", "MODEL", clips = true)
    private val anyLatent = link("latent_image", "LATENT", clips = true)
    private val clip = link("clip", "CLIP")
    private val vae = link("vae", "VAE")
    private val vaeOption = link("vae", "VAE", required = false)
    private val image = link("image", "IMAGE")
    private val mask = link("mask", "MASK")
    private val positive = link("positive", "CONDITIONING")
    private val negative = link("negative", "CONDITIONING")

    internal fun out(type: String, name: String = type) = type to name
    private val MODEL = listOf(out("MODEL"))
    private val IMAGE = listOf(out("IMAGE"))
    private val MASK = listOf(out("MASK"))
    private val LATENT = listOf(out("LATENT"))
    private val COND = listOf(out("CONDITIONING"))
    private val SIGMAS = listOf(out("SIGMAS"))

    // ---- helpers -----------------------------------------------------------------------------------------------------

    private fun how(id: String) = Scale.of(id) ?: Scale.AREA
    private fun round(v: Double) = Math.rint(v).toInt()

    /** ⚠ Android gives an app a few hundred MB: a picture past this is refused with a word, not an OutOfMemoryError. */
    private const val PIXELS_MAX = 40_000_000L

    private fun PlanNode.sized(w: Int, h: Int): Pair<Int, Int> {
        if (w < 1 || h < 1) fail(null, "that comes to a picture of ${w}x$h", "a size of at least 1x1")
        if (w.toLong() * h > PIXELS_MAX) fail(null, "that comes to a picture of ${w}x$h, more than the phone holds in memory", "at most ${PIXELS_MAX / 1_000_000} megapixels")
        return w to h
    }

    private fun PlanNode.scaled(i: ImageV, w: Int, h: Int, method: String, centre: Boolean = false): ImageV {
        val (tw, th) = sized(w, h)
        if (tw == i.w && th == i.h) return i
        return i.to(id, tw, th) { Pixels.fit(it, tw, th, how(method), centre) }
    }

    private fun PlanNode.scaled(m: MaskV, w: Int, h: Int, method: String, centre: Boolean = false): MaskV {
        val (tw, th) = sized(w, h)
        return if (tw == m.w && th == m.h) m else m.to(id, tw, th) { Pixels.fit(it, tw, th, how(method), centre) }
    }

    /** ComfyUI's "0 = work it out from the other side". */
    private fun fill(w: Int, h: Int, tw: Int, th: Int): Pair<Int, Int> = when {
        tw == 0 && th == 0 -> w to h
        tw == 0 -> max(1, round(w.toDouble() * th / h)) to th
        th == 0 -> tw to max(1, round(h.toDouble() * tw / w))
        else -> tw to th
    }

    /** A size of about one megapixel in the shape [ratio]. */
    private fun megapixel(ratio: Double, mp: Double = 1.0, multiple: Int = 16): Pair<Int, Int> {
        val area = mp * 1024 * 1024
        fun side(v: Double) = max(multiple, Math.rint(v / multiple).toInt() * multiple)
        return side(sqrt(area * ratio)) to side(sqrt(area / ratio))
    }

    private fun PlanNode.sameSize(m: MaskV, w: Int, h: Int): MaskV = if (m.w == w && m.h == h) m else m.to(id, w, h) { Pixels.resize(it, w, h, Scale.BILINEAR) }

    /** A picture as a latent holds it: sides cut to a multiple of 8, from the middle. */
    private fun PlanNode.latentSized(i: ImageV): ImageV {
        val w = i.w / 8 * 8
        val h = i.h / 8 * 8
        if (w < 8 || h < 8) fail("pixels", "a picture of ${i.w}x${i.h} is too small to encode", "a larger one")
        return if (w == i.w && h == i.h) i else i.to(id, w, h) { Pixels.crop(it, (it.w - w) / 2, (it.h - h) / 2, w, h) }
    }

    /** What makes a vision tower of a prompt node: its pictures become the render's reference pictures. */
    private fun PlanNode.refer(c: CondV, pictures: List<ImageV>): CondV = c.copy(references = c.references + pictures)

    private fun checked(phone: ComfyPhone, v: String): ComfyNames.Pick<*>? = ComfyNames.model(phone, v) ?: ComfyNames.songFile(phone, v)

    /** ⭐ Load Checkpoint's three: a picture model with its own CLIP and VAE, or a music model that is one file. */
    private fun PlanNode.checkpoint(input: String): List<Any?> = str(input).let { id ->
        planner.phone.models().firstOrNull { it.id == id }?.let { listOf(ModelV(it), ClipV(it, emptyList(), it.id), VaeV(it, null, it.id)) }
            ?: planner.phone.songModels().first { it.name == id }.let { listOf(SongModelV(it), ClipV(null, emptyList(), it.name, it), VaeV(null, null, it.name, it)) }
    }

    /** ⭐ Load Diffusion Model lists the video and music models too, as ComfyUI's does. */
    private fun PlanNode.network(input: String): Any = str(input).let { id ->
        (planner.phone.models() + planner.phone.videoModels()).firstOrNull { it.id == id }?.let { ModelV(it) } ?: SongModelV(planner.phone.songModels().first { it.name == id })
    }

    private fun PlanNode.part(kind: PartKind, input: String): ComfyPart {
        val part = planner.phone.parts(kind).first { it.name == str(input) }
        part.unusable?.let { fail(input, it, "one of: " + planner.phone.parts(kind).filter { p -> p.unusable == null }.joinToString { p -> "\"${p.name}\"" }) }
        return part.copy(any = ComfyNames.usual(part.kind, written(input)) != null)
    }

    private fun clipFile(name: String) = file(name, options = { p -> p.parts(PartKind.CLIP).map { it.name } }, resolve = { p, v -> ComfyNames.part(p, PartKind.CLIP, v) },
        tip = "Text encoders on the phone: a model's own (\"model id/file\") or a loose .gguf in the models folder's _text_encoders.")
    private fun loraFile(name: String) = file(name, options = { it.loras() }, resolve = ComfyNames::lora)

    private fun PlanNode.withLora(m: Any?, file: String, strength: Double): Any? = when {
        strength == 0.0 -> m
        m is SongModelV -> m.copy(loras = m.loras + LoraUse(file, strength))
        else -> (m as ModelV).let { it.copy(loras = it.loras + LoraUse(file, strength)) }
    }

    internal fun entry(e: ComfyFiles.Entry) = JSONObject().put("filename", e.filename).put("subfolder", e.subfolder).put("type", e.type)

    private fun metadata(x: Exec): Map<String, String> = x.prompt?.let { mapOf("prompt" to it) }.orEmpty()

    /** Saves every picture of [i] into [type] and gives them as the `ui` list. */
    private fun PlanNode.keep(x: Exec, i: ImageV, type: String, prefix: String, format: String = "png", quality: Int = 90): JSONArray {
        x.show?.let { it(id, i.get(x)); return JSONArray() }
        val files = x.files ?: error("no place to save to")
        return JSONArray(i.get(x).mapIndexed { k, p ->
            entry(files.save(type, prefix, if (format == "jpeg") "jpg" else format, p.w, p.h, k) { x.phone.encode(p, format, quality, metadata(x)) })
        })
    }

    private fun PlanNode.saves(type: String, prefix: String, images: ImageV) = onRun { x -> Saved(JSONObject().put("images", keep(x, images, type, prefix))) }

    /** ⚠ A name is checked when the workflow is planned, so a picture that is missing or broken is a refusal, not a failed run. */
    private fun PlanNode.loaded(input: String, folder: String = "input"): Pair<ImageV, MaskV> {
        val name = str(input)
        val files = planner.files ?: error("no place to load from")
        val f = files.find(name, folder) ?: fail(input, "Invalid image file: $name", (files.list(folder).takeIf { it.isNotEmpty() }?.takeLast(20)?.joinToString(prefix = "one of: ") { "\"$it\"" }
            ?: "upload it first") + "; POST /upload/image (form field \"image\") puts one there and answers its name")
        val phone = planner.phone
        val (w, h) = phone.sizeOf(f) ?: fail(input, "\"$name\" is not a picture this phone can read", "a PNG, JPEG or WebP file")
        phone.shrink(f).takeIf { it > 1 }?.let { note("the picture is very large: read at 1/$it of its size, ${w}x$h", input) }
        var read: Pix? = null
        val pix: (Exec) -> Pix = { x -> read ?: x.phone.decode(f).also { read = it } }
        // ⚠ The mask is what is transparent; a picture with no alpha marks nothing.
        return ImageV(id, 1, w, h) { x -> listOf(Pixels.opaque(pix(x))) } to MaskV(id, 1, w, h) { x -> listOf(Pixels.invert(Pixels.channel(pix(x), 24))) }
    }

    private fun PlanNode.zero(c: CondV) = c.copy(zeroed = true)

    // ---- the nodes ---------------------------------------------------------------------------------------------------

    private val loaders = listOf(
        NodeDef(
            "CheckpointLoaderSimple", "Load Checkpoint", "model/loaders",
            listOf(file("ckpt_name", options = { p -> p.models().map { it.id } + p.songModels().filter { it.flash }.map { it.name } }, resolve = ::checked, tip = "The models installed on the phone, with their own text encoder and VAE.")),
            listOf(out("MODEL"), out("CLIP"), out("VAE")),
            about = "Lists every installed picture model, the DiT ones too (Z-Image, FLUX, Qwen…), and ACE-Music V1 Flash: its CLIP and VAE outputs are the model's own.",
        ) { checkpoint("ckpt_name") },
        NodeDef(
            "UNETLoader", "Load Diffusion Model", "model/loaders",
            listOf(file("unet_name", options = { p -> (p.models() + p.videoModels()).map { it.id } + p.songModels().filter { !it.flash }.map { it.name } }, resolve = { p, v -> ComfyNames.anyModel(p, v) ?: ComfyNames.song(p, v)?.takeIf { !it.value.flash } }), pick("weight_dtype", "default", "fp8_e4m3fn", "fp8_e4m3fn_fast", "fp8_e5m2")),
            MODEL, about = "weight_dtype does nothing: the phone runs the file in the precision it has.",
        ) {
            if (str("weight_dtype") != "default") note("weight_dtype does nothing here: the model runs in the precision its file has", "weight_dtype")
            listOf(network("unet_name"))
        },
        NodeDef(
            "CLIPLoader", "Load CLIP", "model/loaders",
            listOf(clipFile("clip_name"), In("type", "COMBO", default = "stable_diffusion", options = { CLIP_TYPES }, resolve = { _, v -> ComfyNames.Pick(v, v, true) }), pick("device", "default", "cpu", required = false)),
            listOf(out("CLIP")),
            about = "The text encoder really is swapped for the one named, when it is the same network in another file. type is not needed: the file says what it is.",
        ) { part(PartKind.CLIP, "clip_name").let { listOf(ClipV(null, listOf(it), "\"${it.name}\"")) } },
        NodeDef(
            "DualCLIPLoader", "Load CLIP (Dual)", "model/loaders",
            listOf(clipFile("clip_name1"), clipFile("clip_name2"), In("type", "COMBO", default = "flux", options = { listOf("sdxl", "sd3", "flux", "hunyuan_video", "hidream", "ace") }, resolve = { _, v -> ComfyNames.Pick(v, v, true) }), pick("device", "default", "cpu", required = false)),
            listOf(out("CLIP")), about = "For FLUX.1: its T5 and its CLIP-L, in either order. For ACE-Step: its text encoder and its planner.",
        ) {
            val a = part(PartKind.CLIP, "clip_name1")
            val b = part(PartKind.CLIP, "clip_name2")
            listOf(ClipV(null, listOf(a, b).distinctBy { it.name }, "\"${a.name}\" + \"${b.name}\""))
        },
        NodeDef(
            "VAELoader", "Load VAE", "model/loaders",
            listOf(file("vae_name", options = { p -> p.parts(PartKind.VAE).map { it.name } },
                resolve = { p, v -> if (v == PIXEL_SPACE) ComfyNames.Pick(v, v, true) else ComfyNames.part(p, PartKind.VAE, v) },
                tip = "VAEs on the phone: a model's own (\"model id/file\") or a loose .safetensors in the models folder's _vae.")),
            listOf(out("VAE")), about = "The VAE really is swapped for the one named, when it has the layout the model's latents need.",
        ) { if (str("vae_name") == PIXEL_SPACE) listOf(VaeV(null, null, PIXEL_SPACE)) else part(PartKind.VAE, "vae_name").let { listOf(VaeV(null, it, "\"${it.name}\"")) } },
        NodeDef(
            "LoraLoader", "Load LoRA (Model and CLIP)", "model/loaders",
            listOf(anyModel, clip, loraFile("lora_name"), float("strength_model", 1.0, -100.0, 100.0), float("strength_clip", 1.0, -100.0, 100.0)),
            listOf(out("MODEL"), out("CLIP")), about = "One strength for the whole LoRA, strength_model: the engine does not set the text encoder's apart.",
        ) {
            val m = float("strength_model")
            val c = float("strength_clip")
            if (m != c) note("the engine has one strength for a LoRA: ${LoraSpec.number(m)} (strength_model) is used, strength_clip ${LoraSpec.number(c)} is not", "strength_clip")
            listOf(withLora(any("model"), str("lora_name"), m), clip())
        },
        NodeDef(
            "LoraLoaderModelOnly", "Load LoRA", "model/loaders",
            listOf(anyModel, loraFile("lora_name"), float("strength_model", 1.0, -100.0, 100.0)), MODEL,
        ) { listOf(withLora(any("model"), str("lora_name"), float("strength_model"))) },
        NodeDef(
            "ControlNetLoader", "Load ControlNet Model", "model/loaders",
            listOf(In("control_net_name", "COMBO", options = { p -> p.models().flatMap { p.controls(it) }.distinct().ifEmpty { listOf("canny", "depth", "openpose") } },
                resolve = { _, v -> ComfyNames.Pick(v, ComfyNames.control(v) ?: v, ComfyNames.control(v) == null) }, tip = "canny, depth or openpose; a file name that says one of them is taken for it.")),
            listOf(out("CONTROL_NET")), about = "\"SD 1.5 Swap\" and \"SDXL Swap\" models take canny, depth and openpose; Anima takes depth and openpose, from one file.",
        ) { listOf(ControlV(ComfyNames.control(str("control_net_name")), str("control_net_name"))) },
        NodeDef(
            "SetUnionControlNetType", "Set Union ControlNet Type", "model/conditioning/controlnet",
            listOf(link("control_net", "CONTROL_NET"), text("type", "auto")), listOf(out("CONTROL_NET")),
        ) { val c = any("control_net") as ControlV; listOf(ControlV(ComfyNames.control(str("type")) ?: c.type, c.name + " (" + str("type") + ")")) },
        NodeDef(
            "UpscaleModelLoader", "Load Upscale Model", "model/loaders",
            listOf(file("model_name", options = { p -> p.upscalers().map { it.id } }, resolve = ComfyNames::upscaler)), listOf(out("UPSCALE_MODEL")),
        ) { listOf(planner.phone.upscalers().first { it.id == str("model_name") }) },
        NodeDef(
            "LoadBackgroundRemovalModel", "Load Background Removal Model", "model/loaders",
            listOf(file("bg_removal_name", options = { p -> p.removers().map { it.id } }, resolve = ComfyNames::remover, tip = "BiRefNet (seconds, any phone) or RMBG 3.0 (finer, about a minute), installed in the app under Models.")), listOf(out("BACKGROUND_REMOVAL", "bg_model")),
        ) { listOf(RemoverV(planner.phone.removers().first { it.id == str("bg_removal_name") })) },
    )

    private val conditioning = listOf(
        NodeDef(
            "CLIPTextEncode", "CLIP Text Encode (Prompt)", "model/conditioning", listOf(text("text", multiline = true), clip), COND,
            about = "<lora:name:0.8> in the text also works.",
        ) { listOf(CondV(str("text"), clip())) },
        NodeDef(
            "CLIPTextEncodeSDXL", "CLIP Text Encode (SDXL)", "model/conditioning/stable diffusion",
            listOf(clip, int("width", 1024, 0, EDGE), int("height", 1024, 0, EDGE), int("crop_w", 0, 0, EDGE), int("crop_h", 0, 0, EDGE), int("target_width", 1024, 0, EDGE), int("target_height", 1024, 0, EDGE),
                text("text_g", multiline = true), text("text_l", multiline = true)), COND,
            about = "One prompt for both encoders. The size hints are the engine's own.",
        ) {
            val g = str("text_g").trim()
            val l = str("text_l").trim()
            if (g != l && g.isNotEmpty() && l.isNotEmpty()) note("both SDXL encoders get one prompt here: text_g and text_l are joined")
            if (int("crop_w") != 0 || int("crop_h") != 0) note("crop_w and crop_h have no effect: the engine sets SDXL's size hints itself", "crop_w")
            listOf(CondV(listOf(g, l).filter { it.isNotEmpty() }.distinct().joinToString(", "), clip()))
        },
        NodeDef(
            "CLIPTextEncodeFlux", "CLIPTextEncodeFlux", "model/conditioning/flux",
            listOf(clip, text("clip_l", multiline = true), text("t5xxl", multiline = true), float("guidance", 3.5, 0.0, 100.0, 0.1)), COND,
            about = "One prompt for both encoders: t5xxl.",
        ) {
            val t5 = str("t5xxl").trim()
            val l = str("clip_l").trim()
            if (t5.isNotEmpty() && l.isNotEmpty() && t5 != l) note("both encoders get one prompt here: t5xxl's. clip_l's is not used", "clip_l")
            listOf(CondV(t5.ifEmpty { l }, clip(), guidance = float("guidance")))
        },
        NodeDef("ConditioningZeroOut", "Conditioning Zero Out", "model/conditioning/transform", listOf(link("conditioning", "CONDITIONING")), COND, about = "An empty prompt.") { listOf(zero(cond("conditioning"))) },
        NodeDef(
            "ConditioningConcat", "Conditioning (Concat)", "model/conditioning/transform", listOf(link("conditioning_to", "CONDITIONING"), link("conditioning_from", "CONDITIONING")), COND,
            about = "The two prompts joined into one text.",
        ) {
            val a = cond("conditioning_to")
            val b = cond("conditioning_from")
            note("the two prompts are joined into one text, which weighs their words together")
            listOf(a.copy(text = listOf(a, b).filter { !it.zeroed }.map { it.text.trim() }.filter { it.isNotEmpty() }.joinToString(", "), zeroed = a.zeroed && b.zeroed,
                references = a.references + b.references, controls = a.controls + b.controls))
        },
        NodeDef(
            "FluxGuidance", "FluxGuidance", "model/conditioning/flux", listOf(link("conditioning", "CONDITIONING"), float("guidance", 3.5, 0.0, 100.0, 0.1)), COND,
            about = "The engine keeps FLUX.1's guidance at 3.5; no other model here reads one.",
        ) { listOf(cond("conditioning").copy(guidance = float("guidance"))) },
        NodeDef(
            "ReferenceLatent", "Set Reference Latent", "model/conditioning", listOf(link("conditioning", "CONDITIONING"), link("latent", "LATENT", required = false)), COND,
            about = "Pictures to edit or to borrow from, for the edit models (FLUX.2, Qwen Image 2.1, FLUX.3, Fibo 2, MiniMax H3 Image): up to 4. On Anima the character of one or two pictures, on MOSS-Image (8 Elite or newer) of one, with SnapRef installed.",
        ) {
            val c = cond("conditioning")
            val l = any("latent") as? LatentV
            listOf(if (l == null) c else refer(c, listOf(when (l) {
                is EmptyLatent -> fail("latent", "an empty latent is no reference picture", "VAEEncode of a picture")
                is EncodedLatent -> l.image
                else -> l.picture(VaeV((l as? SampledLatent)?.job?.spec, null, "its own"), id) ?: fail("latent", "that latent holds no picture", "VAEEncode of a picture")
            })))
        },
        NodeDef(
            "ReferenceMultiLatent", "Set Reference Multi Latent", "model/conditioning",
            listOf(positive, In("resolution", "COMBO", default = "keep resolution", options = { listOf("keep resolution", "resize") }, dyn = mapOf("keep resolution" to emptyList(), "resize" to listOf(float("megapixels", 1.0, 0.01, 16.0)))),
                link("negative", "CONDITIONING", required = false), vaeOption, In("images", "IMAGE", required = false, grow = In.Grow("image", min = 1, optional = true))),
            listOf(out("CONDITIONING", "positive"), out("CONDITIONING", "negative"), out("LATENT", "empty_latent")),
        ) {
            val mp = if (str("resolution") == "resize") float("resolution.megapixels") else null
            val all = many("images").filterIsInstance<ImageV>().map { i ->
                if (mp == null) i else sqrt(mp * 1024 * 1024 / (i.w.toDouble() * i.h)).let { k -> scaled(i, max(1, round(i.w * k)), max(1, round(i.h * k)), "lanczos") }
            }
            val size = all.firstOrNull()?.let { it.w to it.h } ?: round(sqrt((mp ?: 1.0) * 1024 * 1024)).let { it to it }
            val neg = condOrNull("negative")
            listOf(refer(cond("positive"), all), if (neg == null) refer(cond("positive"), all) else refer(neg, all), EmptyLatent(1, size.first, size.second))
        },
        NodeDef(
            "FluxKontextMultiReferenceLatentMethod", "Edit Model Reference Method", "model/conditioning/flux",
            listOf(link("conditioning", "CONDITIONING"), pick("reference_latents_method", "offset", "index", "uxo/uno", "index_timestep_zero")), COND, about = "The engine places reference pictures its own way.",
        ) { note("the engine places reference pictures its own way: reference_latents_method has no effect"); listOf(cond("conditioning")) },
        NodeDef(
            "TextEncodeQwenImageEdit", "Text Encode Qwen Image Edit", "model/conditioning/qwen image",
            listOf(clip, text("prompt", multiline = true), vaeOption, link("image", "IMAGE", required = false)), COND,
        ) { listOf(refer(CondV(str("prompt"), clip()), listOfNotNull(imageOrNull("image")))) },
        NodeDef(
            "TextEncodeQwenImageEditPlus", "Text Encode Qwen Image Edit Plus", "model/conditioning/qwen image",
            listOf(clip, text("prompt", multiline = true), vaeOption, link("image1", "IMAGE", required = false), link("image2", "IMAGE", required = false), link("image3", "IMAGE", required = false)), COND,
        ) { listOf(refer(CondV(str("prompt"), clip()), listOfNotNull(imageOrNull("image1"), imageOrNull("image2"), imageOrNull("image3")))) },
        NodeDef(
            "TextEncodeQwenImage21", "Text Encode Qwen Image 2.1", "model/conditioning/qwen image",
            listOf(clip, text("prompt", multiline = true), text("negative_prompt", "", multiline = true), int("resolution", 1024, 0, 4096, 32),
                In("images", "IMAGE", required = false, grow = In.Grow(names = List(16) { "image_${it + 1}" })), vaeOption, int("targets", 1, 1, 16, required = false)),
            listOf(out("CONDITIONING", "positive"), out("CONDITIONING", "negative"), out("LATENT", "latent")),
        ) {
            if (int("targets") > 1) fail("targets", "one picture a render here", "targets 1, and one KSampler for each picture")
            val r = int("resolution")
            val all = many("images").filterIsInstance<ImageV>().map { i ->
                val (w, h) = if (r > 0) megapixel(i.w.toDouble() / i.h, r.toDouble() * r / (1024 * 1024), 32) else max(32, round(i.w / 32.0) * 32) to max(32, round(i.h / 32.0) * 32)
                scaled(i, w, h, "lanczos")
            }
            val size = all.firstOrNull()?.let { it.w to it.h } ?: (if (r > 0) r else 1024).let { it to it }
            listOf(refer(CondV(str("prompt"), clip()), all), refer(CondV(str("negative_prompt"), clip()), all), EmptyLatent(1, size.first, size.second))
        },
        NodeDef(
            "TextEncodeFibo2", "TextEncodeFibo2", "model/conditioning/fibo",
            listOf(clip, text("prompt", multiline = true), text("negative_prompt", "", multiline = true), In("images", "IMAGE", required = false, grow = In.Grow(names = List(16) { "image_${it + 1}" })),
                int("width", 0, 0, EDGE, 16), int("height", 0, 0, EDGE, 16), int("batch_size", 1, 1, 4096), vaeOption),
            listOf(out("CONDITIONING", "positive"), out("CONDITIONING", "negative"), out("LATENT", "latent")),
        ) {
            val all = many("images").filterIsInstance<ImageV>()
            val auto = all.firstOrNull()?.let { megapixel(it.w.toDouble() / it.h) } ?: (1024 to 1024)
            val w = max(16, (int("width").takeIf { it > 0 } ?: auto.first) / 16 * 16)
            val h = max(16, (int("height").takeIf { it > 0 } ?: auto.second) / 16 * 16)
            listOf(refer(CondV(str("prompt"), clip()), all), refer(CondV(str("negative_prompt"), clip()), all), EmptyLatent(int("batch_size"), w, h))
        },
        NodeDef(
            "MiniMaxH3ImageConditioning", "MiniMax H3 Image Conditioning", "model/conditioning/minimax",
            listOf(clip, text("prompt", multiline = true), int("width", 0, 0, EDGE, 32), int("height", 0, 0, EDGE, 32), vaeOption, In("images", "IMAGE", required = false, grow = In.Grow("image_", optional = true))),
            listOf(out("CONDITIONING", "positive"), out("LATENT", "LATENT")),
        ) {
            val all = many("images").filterIsInstance<ImageV>()
            val auto = all.firstOrNull()?.let { i -> (min(max(min(i.w, i.h), 1024), 2048).toDouble() / min(i.w, i.h)).let { k -> max(32, round(i.w * k / 32) * 32) to max(32, round(i.h * k / 32) * 32) } } ?: (1024 to 1024)
            val w = int("width").takeIf { it > 0 } ?: auto.first
            val h = int("height").takeIf { it > 0 } ?: auto.second
            listOf(refer(CondV(str("prompt"), clip()), all), EmptyLatent(1, w, h))
        },
        NodeDef(
            "InpaintModelConditioning", "InpaintModelConditioning", "model/conditioning",
            listOf(positive, negative, vae, link("pixels", "IMAGE"), mask, bool("noise_mask", true)),
            listOf(out("CONDITIONING", "positive"), out("CONDITIONING", "negative"), out("LATENT", "latent")),
            about = "Works with every model that can inpaint here, not only the inpainting ones.",
        ) {
            val i = image("pixels")
            if (!bool("noise_mask")) note("noise_mask false has no equal: only the masked area is redrawn", "noise_mask")
            listOf(cond("positive"), cond("negative"), EncodedLatent(latentSized(i), vae(), sameSize(mask("mask"), i.w, i.h)))
        },
        NodeDef(
            "ControlNetApply", "Apply ControlNet (DEPRECATED)", "model/conditioning/controlnet",
            listOf(link("conditioning", "CONDITIONING"), link("control_net", "CONTROL_NET"), image, float("strength", 1.0, 0.0, 10.0)), COND, about = "One ControlNet a render; strength 0 to 2.",
        ) { listOf(control(cond("conditioning"), float("strength"))) },
        NodeDef(
            "ControlNetApplyAdvanced", "Apply ControlNet", "model/conditioning/controlnet",
            listOf(positive, negative, link("control_net", "CONTROL_NET"), image, float("strength", 1.0, 0.0, 10.0), float("start_percent", 0.0, 0.0, 1.0, 0.001), float("end_percent", 1.0, 0.0, 1.0, 0.001), vaeOption),
            listOf(out("CONDITIONING", "positive"), out("CONDITIONING", "negative")), about = "One ControlNet a render; strength 0 to 2. On Anima end_percent counts (its author suggests strength 0.8 and end_percent 0.5); the SD models have it on every step.",
        ) {
            // ⚠ Whether they count is the model's matter ([ComfySample.control]).
            listOf(control(cond("positive"), float("strength"), float("start_percent"), float("end_percent")), cond("negative"))
        },
    )

    private fun PlanNode.control(c: CondV, strength: Double, start: Double = 0.0, end: Double? = null): CondV {
        if (strength == 0.0 || end != null && end <= start) return c
        if (strength > 2.0) note("strength ${LoraSpec.number(strength)} is brought to 2, the engine's most", "strength")
        val net = any("control_net") as ControlV
        return c.copy(controls = c.controls + ControlUse(net.type, net.name, image("image"), strength, id, start, end))
    }

    private fun PlanNode.shifted(factor: Double? = null, exponent: Double? = null): Any {
        // ⚠ A distilled video or music model is run on the schedule it was made for, shift and all.
        (any("model") as? SongModelV)?.let { note("${it.song.label} keeps the shift it was made with: this has no effect"); return it }
        val m = model()
        if (ComfyClips.isVideo(m.spec)) { note("${m.spec.label} keeps the shift it was made with: this has no effect"); return m }
        if (!SdSampler.takesShift(m.spec.family)) { note("${m.spec.label} has no shift to set: this has no effect"); return m }
        return m.copy(shift = ComfySample.shift(m.spec.family, factor, exponent))
    }

    private fun speed(cls: String, title: String, vararg more: In) = NodeDef(cls, title, "model/patch", listOf(model) + more, MODEL, about = "A PC's speed setting: the phone's engine decides this itself.") {
        note("$cls is a speed setting of a PC: it has no effect here, and the picture is the same"); listOf(model())
    }

    private fun guidance(cls: String, title: String, vararg more: In) = NodeDef(cls, title, "advanced/guidance", listOf(model) + more, MODEL, about = "Let through at cfg 1.0, where it does nothing; refused above.") {
        listOf(model().let { it.copy(guidancePatches = it.guidancePatches + (id to def.cls)) })
    }

    private val patches = listOf(
        NodeDef("ModelSamplingAuraFlow", "ModelSamplingAuraFlow", "model/patch", listOf(anyModel, float("shift", 1.73, 0.0, 100.0), pick("sampling", "flow", "img_to_img_velocity", required = false)), MODEL,
            about = "The model's flow shift, up to 20. Changing it reloads the model.") { listOf(shifted(factor = float("shift"))) },
        NodeDef("ModelSamplingSD3", "ModelSamplingSD3", "model/patch/stable diffusion", listOf(anyModel, float("shift", 3.0, 0.0, 100.0)), MODEL, about = "The model's flow shift, up to 20. Changing it reloads the model.") { listOf(shifted(factor = float("shift"))) },
        NodeDef(
            "ModelSamplingFlux", "ModelSamplingFlux", "model/patch/flux", listOf(model, float("max_shift", 1.15, 0.0, 100.0), float("base_shift", 0.5, 0.0, 100.0), int("width", 1024, 16, EDGE, 8), int("height", 1024, 16, EDGE, 8)), MODEL,
        ) {
            // The shift grows with the picture: base_shift at 256 tokens of 16x16 pixels, max_shift at 4096.
            val tokens = int("width") / 16.0 * (int("height") / 16.0)
            listOf(shifted(exponent = float("base_shift") + (float("max_shift") - float("base_shift")) * (tokens - 256) / (4096 - 256)))
        },
        NodeDef(
            "ModelSamplingDiscrete", "ModelSamplingDiscrete", "model/patch", listOf(model, pick("sampling", "eps", "v_prediction", "lcm", "x0"), bool("zsnr", false)), MODEL,
            about = "eps and lcm change nothing; what a model predicts is read from its own files.",
        ) {
            val s = str("sampling")
            if (s == "x0") fail("sampling", "the engine has no x0 prediction", "no ModelSamplingDiscrete: the model's own files say how it predicts")
            if (s == "v_prediction" || bool("zsnr")) note("how a model predicts is read from its own files: this has no effect", "sampling")
            listOf(model())
        },
        NodeDef("DifferentialDiffusion", "Differential Diffusion", "experimental", listOf(model, float("strength", 1.0, 0.0, 1.0, required = false)), MODEL, about = "A soft mask is blended at its edge; it does not set how much each place changes.") {
            note("a soft mask is blended along its edge here; it does not set how strongly each place is redrawn"); listOf(model())
        },
        NodeDef("CLIPSetLastLayer", "CLIP Set Last Layer", "model/conditioning", listOf(clip, int("stop_at_clip_layer", -1, -24, -1)), listOf(out("CLIP")), about = "The phone's CLIP is compiled with the layer it reads: no effect.") {
            note("the phone's CLIP is compiled with the layer it stops at: stop_at_clip_layer has no effect"); listOf(clip())
        },
        guidance("CFGNorm", "CFGNorm", float("strength", 1.0, 0.0, 100.0), bool("pre_cfg", false, required = false)),
        guidance("CFGZeroStar", "CFGZeroStar"),
        guidance("RescaleCFG", "RescaleCFG", float("multiplier", 0.7, 0.0, 1.0)),
        speed("ModelAttentionBackend", "Model Attention Backend", text("attention", "pytorch attention")),
        speed("TorchCompileModel", "TorchCompileModel", text("backend", "inductor")),
        speed("QwenImage21Cache", "Qwen Image 2.1 Cache", text("device", "auto"), text("dtype", "default")),
        speed("EasyCache", "EasyCache", float("reuse_threshold", 0.2, 0.0, 3.0), float("start_percent", 0.15, 0.0, 1.0), float("end_percent", 0.95, 0.0, 1.0), bool("verbose", false)),
        speed("FluxKVCache", "Flux KV Cache"),
    )

    // ---- samplers ----------------------------------------------------------------------------------------------------

    private const val SPLIT = "this stops one render half way and lets another sampler finish it. The engine renders in one go"
    private const val SPLIT_INSTEAD = "one KSampler with all the steps; for a second pass that changes the picture, a second KSampler on its LATENT with denoise 0.3 to 0.6"

    private fun PlanNode.guided(g: GuiderV, sampler: SamplerV, s: SigmasV, seed: Long, latent: LatentV): List<Any?> {
        if (s.steps < 1) fail("sigmas", "those sigmas have no steps", "BasicScheduler with at least 1 step")
        if (s.schedule == CUT) fail("sigmas", SPLIT, SPLIT_INSTEAD)
        val out = ComfySample.sample(this, ComfySample.Ask(g.model, g.positive, g.negative, g.cfg, sampler.name, s.schedule, s.steps, s.denoise, seed, latent, "sampler", "sigmas"))
        onRun { x -> out.run(x); null }
        return listOf(out, out)
    }

    /** The first half of split sigmas: known so that wiring it to nothing stays harmless. */
    private const val CUT = "\u0000cut"

    private fun sampler(cls: String, name: String, vararg more: In, check: PlanNode.() -> Unit = {}) =
        NodeDef(cls, cls, "model/sampling/samplers", more.toList(), listOf(out("SAMPLER"))) { check(); listOf(SamplerV(name)) }

    private val sdeKnobs = arrayOf(float("eta", 1.0, 0.0, 100.0), float("s_noise", 1.0, 0.0, 100.0))
    private val sdeCheck: PlanNode.() -> Unit = { if (float("eta") != 1.0 || float("s_noise") != 1.0) note("the engine runs this sampler with eta 1 and s_noise 1", "eta") }

    /** ⭐ The defaults are ComfyUI's, for pictures: what a music model wants instead. */
    private const val FOR_A_SONG = "A song: 8 steps with ACE-Step 1.5, 15 with ACE-Music V1 Flash and the sampler ab3, both at cfg 1."

    private val sampling = listOf(
        NodeDef(
            "KSampler", "KSampler", "model/sampling",
            listOf(anyModel, seed("seed"), steps(), cfg(), samplerName, scheduler, positive, negative, anyLatent, denoise), LATENT,
            about = "One render of the phone's own engine. The next KSampler starts from this one's picture. At most ${ComfySample.STEPS_MAX} steps and ${ComfySample.BATCH_MAX} pictures a batch. $FOR_A_SONG",
        ) {
            val out = (any("model") as? SongModelV)?.let { if (it.song.flash) ComfyClips.flash(this, it) else ComfyClips.song(this, it) }
                ?: ComfySample.sample(this, ComfySample.Ask(model(), cond("positive"), cond("negative"), float("cfg"), str("sampler_name"), str("scheduler"), int("steps"), float("denoise"), long("seed"), latent("latent_image")))
            onRun { x -> out.run(x); null }
            listOf(out)
        },
        NodeDef(
            "KSamplerAdvanced", "KSampler (Advanced)", "model/sampling",
            listOf(model, pick("add_noise", "enable", "disable"), seed("noise_seed"), steps(), cfg(), samplerName, scheduler, positive, negative, anyLatent,
                int("start_at_step", 0, 0, 10000), int("end_at_step", 10000, 0, 10000), pick("return_with_leftover_noise", "disable", "enable")), LATENT,
            about = "A whole render, or its last steps on a picture (start_at_step above 0). A render split over two samplers with leftover noise is refused.",
        ) {
            val steps = int("steps")
            val start = int("start_at_step")
            if (latent("latent_image") is Moving) {
                val ask = ComfySample.Ask(model(), cond("positive"), cond("negative"), float("cfg"), str("sampler_name"), str("scheduler"), steps, 1.0, long("noise_seed"), latent("latent_image"))
                val clip = ComfyClips.advanced(this, ask, start, int("end_at_step"), str("add_noise") == "enable", str("return_with_leftover_noise") == "enable")
                onRun { x -> clip.run(x); null }
                return@NodeDef listOf(clip)
            }
            if (str("add_noise") == "disable") fail("add_noise", SPLIT, SPLIT_INSTEAD)
            if (int("end_at_step") < steps) fail("end_at_step", SPLIT, SPLIT_INSTEAD)
            if (start >= steps) { note("start_at_step is past the last step: the latent goes through as it came", "start_at_step"); return@NodeDef listOf(latent("latent_image")) }
            val out = ComfySample.sample(this, ComfySample.Ask(model(), cond("positive"), cond("negative"), float("cfg"), str("sampler_name"), str("scheduler"),
                steps - start, (steps - start).toDouble() / steps, long("noise_seed"), latent("latent_image")))
            onRun { x -> out.run(x); null }
            listOf(out)
        },
        NodeDef("KSamplerSelect", "KSamplerSelect", "model/sampling/samplers", listOf(samplerName), listOf(out("SAMPLER"))) { listOf(SamplerV(str("sampler_name"))) },
        sampler("SamplerEulerAncestral", "euler_ancestral", *sdeKnobs, check = sdeCheck),
        sampler("SamplerDPMPP_2M_SDE", "dpmpp_2m_sde", pick("solver_type", "midpoint", "heun"), *sdeKnobs, pick("noise_device", "gpu", "cpu"), check = sdeCheck),
        sampler("SamplerDPMPP_SDE", "dpmpp_sde", *sdeKnobs, float("r", 0.5, 0.0, 100.0), pick("noise_device", "gpu", "cpu"), check = sdeCheck),
        sampler("SamplerLCM", "lcm", float("s_noise", 1.0, 0.0, 64.0), float("s_noise_end", 1.0, 0.0, 64.0), float("noise_clip_std", 0.0, 0.0, 10.0)) {
            if (float("s_noise") != 1.0 || float("s_noise_end") != 1.0 || float("noise_clip_std") != 0.0) note("the engine runs LCM with its standard noise", "s_noise")
        },
        sampler("SamplerER_SDE", "er_sde", pick("solver_type", "ER-SDE", "Reverse-time SDE", "ODE"), int("max_stage", 3, 1, 3), float("eta", 1.0, 0.0, 10.0), float("s_noise", 1.0, 0.0, 100.0)) {
            if (str("solver_type") != "ER-SDE" || float("eta") != 1.0 || int("max_stage") != 3) note("the engine runs ER-SDE at its defaults", "solver_type")
        },
        NodeDef("RandomNoise", "RandomNoise", "model/sampling/noise", listOf(seed("noise_seed")), listOf(out("NOISE"))) { listOf(NoiseV(long("noise_seed"))) },
        NodeDef("BasicScheduler", "BasicScheduler", "model/sampling/schedulers", listOf(model, scheduler, steps(), denoise), SIGMAS) {
            if (float("denoise") <= 0.0) fail("denoise", "denoise 0 leaves no steps", "0.05 to 1.0"); listOf(SigmasV(str("scheduler"), int("steps"), float("denoise")))
        },
        NodeDef("Flux2Scheduler", "Flux2Scheduler", "model/sampling/schedulers", listOf(steps(max = 4096), int("width", 1024, 16, EDGE), int("height", 1024, 16, EDGE)), SIGMAS, about = "The model's own schedule.") { listOf(SigmasV("normal", int("steps"), 1.0)) },
        NodeDef("SDTurboScheduler", "SDTurboScheduler", "model/sampling/schedulers", listOf(model, steps(1, 10), denoise), SIGMAS) { listOf(SigmasV("normal", int("steps"), float("denoise").coerceAtLeast(0.01))) },
        NodeDef("KarrasScheduler", "KarrasScheduler", "model/sampling/schedulers", listOf(steps(), float("sigma_max", 14.614642, 0.0, 5000.0), float("sigma_min", 0.0291675, 0.0, 5000.0), float("rho", 7.0, 0.0, 100.0)), SIGMAS) {
            note("sigma_max, sigma_min and rho are the model's own here"); listOf(SigmasV("karras", int("steps"), 1.0))
        },
        NodeDef("ExponentialScheduler", "ExponentialScheduler", "model/sampling/schedulers", listOf(steps(), float("sigma_max", 14.614642, 0.0, 5000.0), float("sigma_min", 0.0291675, 0.0, 5000.0)), SIGMAS) {
            note("sigma_max and sigma_min are the model's own here"); listOf(SigmasV("exponential", int("steps"), 1.0))
        },
        NodeDef("BetaSamplingScheduler", "BetaSamplingScheduler", "model/sampling/schedulers", listOf(model, steps(), float("alpha", 0.6, 0.0, 50.0), float("beta", 0.6, 0.0, 50.0)), SIGMAS) {
            if (float("alpha") != 0.6 || float("beta") != 0.6) note("the engine's beta schedule has alpha and beta 0.6", "alpha"); listOf(SigmasV("beta", int("steps"), 1.0))
        },
        NodeDef("AlignYourStepsScheduler", "AlignYourStepsScheduler", "model/sampling/schedulers", listOf(pick("model_type", "SD1", "SDXL", "SVD"), steps(10), denoise), SIGMAS) {
            note("the engine has no Align Your Steps schedule: karras, the nearest it has, is used"); listOf(SigmasV("karras", int("steps"), float("denoise").coerceAtLeast(0.01)))
        },
        NodeDef("Ideogram4Scheduler", "Ideogram 4 Scheduler", "model/sampling/schedulers",
            listOf(steps(max = 200), int("width", 1024, 256, 8192, 16), int("height", 1024, 256, 8192, 16), float("mu", 0.0, -10.0, 10.0, 0.05), float("std", 1.75, 0.1, 5.0, 0.05), float("alpha", 0.5, 0.0, 2.0, 0.05, required = false)), SIGMAS) {
            note("the model's own schedule is used: mu and std have no equal"); listOf(SigmasV("normal", int("steps"), 1.0))
        },
        NodeDef("ManualSigmas", "ManualSigmas", "model/sampling/sigmas", listOf(text("sigmas", "1, 0.5")), SIGMAS, about = "Only their number is used, as steps on the model's own schedule.") {
            val v = Regex("-?\\d*\\.?\\d+(?:[eE][-+]?\\d+)?").findAll(str("sigmas")).mapNotNull { it.value.toDoubleOrNull() }.toList()
            if (v.size < 2) fail("sigmas", "at least two noise levels are needed", "\"1.0, 0.75, 0.5, 0.25, 0.0\", or BasicScheduler")
            if (v.last() != 0.0) fail("sigmas", SPLIT, "sigmas that end in 0")
            if (v.first() < 0.98) fail("sigmas", "these start part of the way in, and the engine takes no noise levels of its caller's", "BasicScheduler with denoise ${LoraSpec.number(v.first().coerceIn(0.05, 0.95))}")
            note("the ${v.size - 1} steps run on the model's own schedule: the levels themselves cannot be given")
            listOf(SigmasV("normal", v.size - 1, 1.0))
        },
        NodeDef("SplitSigmas", "SplitSigmas", "model/sampling/sigmas", listOf(link("sigmas", "SIGMAS"), int("step", 0, 0, 10000)), listOf(out("SIGMAS", "high_sigmas"), out("SIGMAS", "low_sigmas")),
            about = "low_sigmas is the last steps, for a second pass on a picture. high_sigmas cannot be rendered on its own.") {
            val s = any("sigmas") as SigmasV
            val left = s.steps - int("step")
            listOf(SigmasV(CUT, int("step"), 1.0), SigmasV(s.schedule, max(0, left), if (left <= 0) 1.0 else s.denoise * left / s.steps))
        },
        NodeDef("SplitSigmasDenoise", "SplitSigmasDenoise", "model/sampling/sigmas", listOf(link("sigmas", "SIGMAS"), denoise), listOf(out("SIGMAS", "high_sigmas"), out("SIGMAS", "low_sigmas"))) {
            val s = any("sigmas") as SigmasV
            val left = round(s.steps * float("denoise"))
            listOf(SigmasV(CUT, s.steps - left, 1.0), SigmasV(s.schedule, left, if (left <= 0) 1.0 else s.denoise * left / s.steps))
        },
        NodeDef("CFGGuider", "CFG Guider", "model/sampling/guiders", listOf(model, positive, negative, cfg()), listOf(out("GUIDER"))) { listOf(GuiderV(model(), cond("positive"), cond("negative"), float("cfg"))) },
        NodeDef("BasicGuider", "Basic Guider", "model/sampling/guiders", listOf(model, link("conditioning", "CONDITIONING")), listOf(out("GUIDER"))) { listOf(GuiderV(model(), cond("conditioning"), null, 1.0)) },
        NodeDef(
            "SamplerCustom", "SamplerCustom", "model/sampling/custom",
            listOf(model, bool("add_noise", true), seed("noise_seed"), cfg(), positive, negative, link("sampler", "SAMPLER"), link("sigmas", "SIGMAS"), anyLatent),
            listOf(out("LATENT", "output"), out("LATENT", "denoised_output")),
        ) {
            if (!bool("add_noise")) fail("add_noise", SPLIT, SPLIT_INSTEAD)
            guided(GuiderV(model(), cond("positive"), cond("negative"), float("cfg")), any("sampler") as SamplerV, any("sigmas") as SigmasV, long("noise_seed"), latent("latent_image"))
        },
        NodeDef(
            "SamplerCustomAdvanced", "SamplerCustomAdvanced", "model/sampling/custom",
            listOf(link("noise", "NOISE"), link("guider", "GUIDER"), link("sampler", "SAMPLER"), link("sigmas", "SIGMAS"), anyLatent),
            listOf(out("LATENT", "output"), out("LATENT", "denoised_output")),
        ) { guided(any("guider") as GuiderV, any("sampler") as SamplerV, any("sigmas") as SigmasV, (any("noise") as NoiseV).seed, latent("latent_image")) },
    )

    // ---- latents -----------------------------------------------------------------------------------------------------

    private fun empty(cls: String, title: String, category: String, step: Long) = NodeDef(
        cls, title, category, listOf(int("width", 1024, 16, EDGE, step), int("height", 1024, 16, EDGE, step), int("batch_size", 1, 1, 4096)), LATENT,
        about = "The render takes the nearest size the model has, and the answer's notes say when that is another one.",
    ) { listOf(EmptyLatent(int("batch_size"), int("width"), int("height"))) }

    private fun PlanNode.reshaped(l: LatentV, w: Int, h: Int, method: String, centre: Boolean): LatentV {
        val (tw, th) = sized(max(8, w / 8 * 8), max(8, h / 8 * 8))
        if (l is EmptyLatent) return EmptyLatent(l.n, tw, th, l.mask)
        return ReshapedLatent(l, l.n, tw, th, l.mask?.let { scaled(it, tw, th, "bilinear", centre) }) { i -> i.to(id, tw, th) { Pixels.fit(it, tw, th, if (method == "nearest-exact") Scale.LANCZOS else how(method), centre) } }
    }

    private val tiles = arrayOf(int("tile_size", 512, 64, 4096, 32), int("overlap", 64, 0, 4096, 32), int("temporal_size", 64, 8, 4096, 4), int("temporal_overlap", 8, 4, 4096, 4))

    private fun encode(cls: String, title: String, vararg more: In) = NodeDef(cls, title, "model/latent", listOf(link("pixels", "IMAGE"), vae) + more, LATENT,
        about = if (more.isEmpty()) "" else "The phone cuts its own tiles when it needs them.") { listOf(EncodedLatent(latentSized(image("pixels")), vae())) }

    private fun decode(cls: String, title: String, vararg more: In) = NodeDef(cls, title, "model/latent", listOf(link("samples", "LATENT", clips = true), vae) + more, IMAGE,
        about = if (more.isEmpty()) "" else "The phone cuts its own tiles when it needs them.") {
        val l = latent("samples")
        if (l is HalfClip) fail("samples", "that latent still has its noise: the second sampler has to finish it", "the LATENT of the second KSamplerAdvanced")
        if (l is SampledClip) {
            if (l.film.song) fail("samples", "a song has no pictures", "VAEDecodeAudio")
            l.parts(vae(), false)
            return@NodeDef listOf(FramesV(l.film))
        }
        listOf(l.picture(vae(), id) ?: fail("samples", "an empty latent holds no picture", "the LATENT of a KSampler"))
    }

    private val latents = listOf(
        empty("EmptyLatentImage", "Empty Latent Image", "model/latent", 8),
        empty("EmptySD3LatentImage", "EmptySD3LatentImage", "model/latent/stable diffusion", 16),
        empty("EmptyFlux2LatentImage", "Empty Flux 2 Latent", "model/latent/flux", 16),
        encode("VAEEncode", "VAE Encode"), encode("VAEEncodeTiled", "VAE Encode (Tiled)", *tiles),
        NodeDef("VAEEncodeForInpaint", "VAE Encode (for Inpainting)", "model/latent", listOf(link("pixels", "IMAGE"), vae, mask, int("grow_mask_by", 6, 0, 64)), LATENT) {
            val i = image("pixels")
            val by = ceil((int("grow_mask_by") - 1).coerceAtLeast(0) / 2.0).toInt()
            listOf(EncodedLatent(latentSized(i), vae(), sameSize(mask("mask"), i.w, i.h).map(id) { m -> Pixels.grow(Pixels.map(m) { if (it >= 0.5f) 1f else 0f }, by, tapered = false) }))
        },
        NodeDef("SetLatentNoiseMask", "Set Latent Noise Mask", "model/latent", listOf(link("samples", "LATENT"), mask), LATENT) {
            val l = latent("samples")
            listOf(l.masked(sameSize(mask("mask"), l.w, l.h)))
        },
        decode("VAEDecode", "VAE Decode"), decode("VAEDecodeTiled", "VAE Decode (Tiled)", *tiles),
        NodeDef(
            "LatentUpscale", "Upscale Latent", "model/latent", listOf(link("samples", "LATENT"), scaling(), int("width", 512, 0, EDGE, 8), int("height", 512, 0, EDGE, 8), crop), LATENT,
            about = "Done on the picture: the engine keeps its latents to itself.",
        ) { val l = latent("samples"); val (w, h) = fill(l.w, l.h, int("width"), int("height")); listOf(reshaped(l, w, h, str("upscale_method"), str("crop") == "center")) },
        NodeDef(
            "LatentUpscaleBy", "Upscale Latent By", "model/latent", listOf(link("samples", "LATENT"), scaling(), float("scale_by", 1.5, 0.01, 8.0)), LATENT, about = "Done on the picture: the engine keeps its latents to itself.",
        ) { val l = latent("samples"); val k = float("scale_by"); listOf(reshaped(l, round(l.w / 8 * k) * 8, round(l.h / 8 * k) * 8, str("upscale_method"), false)) },
        NodeDef("RepeatLatentBatch", "Repeat Latent Batch", "model/latent/batch", listOf(link("samples", "LATENT"), int("amount", 1, 1, 64)), LATENT) {
            val l = latent("samples")
            val n = l.n * int("amount")
            if (n > ComfySample.BATCH_MAX) fail("amount", "a batch of $n: at most ${ComfySample.BATCH_MAX} pictures a run", "${ComfySample.BATCH_MAX / l.n}")
            listOf(if (l is EmptyLatent) EmptyLatent(n, l.w, l.h, l.mask) else ReshapedLatent(l, n, l.w, l.h, l.mask) { i -> ImageV(id, n, i.w, i.h, i.alpha) { x -> i.get(x).let { a -> List(n) { a[it % a.size] } } } })
        },
    )

    // ---- pictures ----------------------------------------------------------------------------------------------------

    private val RESIZE = linkedMapOf(
        "scale dimensions" to listOf(int("width", 512, 0, EDGE), int("height", 512, 0, EDGE), pick("crop", "disabled", "center", default = "center")),
        "scale by multiplier" to listOf(float("multiplier", 1.0, 0.01, 8.0)),
        "scale longer dimension" to listOf(int("longer_size", 512, 0, EDGE)),
        "scale shorter dimension" to listOf(int("shorter_size", 512, 0, EDGE)),
        "scale width" to listOf(int("width", 512, 0, EDGE)),
        "scale height" to listOf(int("height", 512, 0, EDGE)),
        "scale total pixels" to listOf(float("megapixels", 1.0, 0.01, 16.0)),
        "match size" to listOf(link("match", "IMAGE,MASK"), pick("crop", "disabled", "center", default = "center")),
        "scale to multiple" to listOf(int("multiple", 8, 1, EDGE)),
        "stretch to multiple" to listOf(int("multiple", 8, 1, EDGE)),
    )

    private val images = listOf(
        NodeDef("LoadImage", "Load Image", "image", listOf(In("image", "COMBO", shown = { it.list("input").filter { n -> n.substringAfterLast('.').lowercase() !in ComfyClipNodes.FILMS } }, tip = "A name POST /upload/image answered. \"name [output]\" loads a saved one.")), listOf(out("IMAGE"), out("MASK")),
            about = "MASK is what is transparent in the picture.") { loaded("image").let { listOf(it.first, it.second) } },
        NodeDef("LoadImageOutput", "Load Image (from Outputs)", "image", listOf(In("image", "COMBO", shown = { it.list("output") })), listOf(out("IMAGE"), out("MASK"))) { loaded("image", "output").let { listOf(it.first, it.second) } },
        NodeDef("LoadImageMask", "Load Image (as Mask)", "image", listOf(In("image", "COMBO", shown = { it.list("input").filter { n -> n.substringAfterLast('.').lowercase() !in ComfyClipNodes.FILMS } }), pick("channel", "alpha", "red", "green", "blue")), MASK, about = "White (1) is what gets redrawn.") {
            val (i, m) = loaded("image")
            val shift = when (str("channel")) { "red" -> 16; "green" -> 8; "blue" -> 0; else -> return@NodeDef listOf(m) }
            listOf(MaskV(id, 1, i.w, i.h) { x -> i.get(x).map { Pixels.channel(it, shift) } })
        },
        NodeDef("SaveImage", "Save Image", "image", listOf(link("images", "IMAGE"), text("filename_prefix", "ComfyUI")), listOf(out("IMAGE", "images")), output = true) {
            val i = image("images"); saves("output", str("filename_prefix"), i); listOf(i)
        },
        NodeDef("PreviewImage", "Preview Image", "image", listOf(link("images", "IMAGE")), listOf(out("IMAGE", "images")), output = true) {
            val i = image("images"); saves("temp", "ComfyUI_temp", i); listOf(i)
        },
        NodeDef("SaveImageWebsocket", "SaveImageWebsocket", "image", listOf(link("images", "IMAGE")), emptyList(), output = true, about = "The PNG comes over the WebSocket, after 8 bytes of header; nothing is saved.") {
            val i = image("images"); onRun { x -> i.get(x).forEach { x.push(x.phone.encode(it, "png")) }; Saved(JSONObject()) }; emptyList()
        },
        NodeDef(
            "SaveImageAdvanced", "Save Image (Advanced)", "image",
            listOf(link("images", "IMAGE"), text("filename_prefix", "ComfyUI"), In("format", "COMBO", default = "png", options = { listOf("png") }, near = { _, v -> "\"png\" ($v is not written here; GET /view?…&preview=webp;90 gives a small copy)" },
                dyn = mapOf("png" to listOf(pick("bit_depth", "8-bit", "16-bit"), pick("input_color_space", "sRGB"), pick("channels", "auto", "grayscale (1 channel)", "RGB (3 channels)", "RGBA (4 channels)", required = false))))),
            listOf(out("IMAGE", "images")), output = true, about = "PNG, 8 bits a channel.",
        ) {
            if (str("format.bit_depth") != "8-bit") note("saved with 8 bits a channel, which is what a render has", "format.bit_depth")
            val i = image("images"); saves("output", str("filename_prefix"), i); listOf(i)
        },
        NodeDef("ImageScale", "Upscale Image", "image/upscaling", listOf(image, scaling(), int("width", 512, 0, EDGE), int("height", 512, 0, EDGE), crop), IMAGE) {
            val i = image("image"); val (w, h) = fill(i.w, i.h, int("width"), int("height")); listOf(scaled(i, w, h, str("upscale_method"), str("crop") == "center"))
        },
        NodeDef("ImageScaleBy", "Upscale Image By", "image/upscaling", listOf(image, scaling(), float("scale_by", 1.0, 0.01, 8.0)), IMAGE) {
            val i = image("image"); val k = float("scale_by"); listOf(scaled(i, round(i.w * k), round(i.h * k), str("upscale_method")))
        },
        NodeDef("ImageScaleToTotalPixels", "Scale Image to Total Pixels", "image/upscaling", listOf(image, scaling(default = "area"), float("megapixels", 1.0, 0.01, 16.0), int("resolution_steps", 1, 1, 256)), IMAGE) {
            val i = image("image"); val k = sqrt(float("megapixels") * 1024 * 1024 / (i.w.toDouble() * i.h)); val s = int("resolution_steps")
            listOf(scaled(i, max(1, round(i.w * k / s)) * s, max(1, round(i.h * k / s)) * s, str("upscale_method")))
        },
        NodeDef("ImageScaleToMaxDimension", "Scale Image to Max Dimension", "image/upscaling", listOf(image, scaling(default = "area"), int("largest_size", 512, 0, EDGE)), IMAGE) {
            val i = image("image"); val top = int("largest_size").coerceAtLeast(1); val k = top.toDouble() / max(i.w, i.h)
            listOf(scaled(i, if (i.w >= i.h) top else max(1, round(i.w * k)), if (i.h >= i.w) top else max(1, round(i.h * k)), str("upscale_method")))
        },
        NodeDef("FluxKontextImageScale", "FluxKontextImageScale", "model/conditioning/flux", listOf(image), IMAGE) {
            val i = image("image"); val r = i.w.toDouble() / i.h; val (w, h) = KONTEXT.minBy { kotlin.math.abs(r - it.first.toDouble() / it.second) }; listOf(scaled(i, w, h, "lanczos", true))
        },
        NodeDef("ImageUpscaleWithModel", "Upscale Image (using Model)", "image/upscaling", listOf(link("upscale_model", "UPSCALE_MODEL"), image), IMAGE, about = "The result's long side is at most 4096: a larger picture is enlarged less than 4 times.") {
            val u = any("upscale_model") as ComfyUpscaler; val i = image("image"); val long = max(i.w, i.h)
            if (long >= u.maxEdge) fail("image", "${i.w}x${i.h} is already as large as the phone's upscaler makes a picture (${u.maxEdge} pixels)", "a smaller picture, or none of this node")
            // ⭐ A phone's own photo is over it at 4 times. It is enlarged as far as it goes, 2 times at the least, from a copy brought down where even that is too much.
            val from = if (long * 2 <= u.maxEdge) i else (u.maxEdge / 2.0 / long).let { k -> scaled(i, round(i.w * k), round(i.h * k), "area") }
            val by = min(u.scale, u.maxEdge / max(from.w, from.h))
            if (by < u.scale) note("${i.w}x${i.h} times ${u.scale} is over ${u.maxEdge} pixels, the most the phone makes: it comes out at ${from.w * by}x${from.h * by}", "image")
            listOf(ImageV(id, i.n, from.w * by, from.h * by) { x -> from.get(x).map { x.phone.upscale(Pixels.opaque(it), u, x.on) } }.also { v -> onRun { x -> v.get(x); null } })
        },
        NodeDef("RemoveBackground", "Remove Background", "image/background removal", listOf(link("bg_removal_model", "BACKGROUND_REMOVAL"), image), listOf(out("MASK", "mask")),
            about = "White is the subject. To cut it out: InvertMask, then JoinImageWithAlpha.") {
            val r = (any("bg_removal_model") as RemoverV).remover; val i = image("image")
            listOf(MaskV(id, i.n, i.w, i.h) { x -> i.get(x).map { x.phone.subject(Pixels.opaque(it), r, x.on) } }.also { m -> onRun { x -> m.get(x); null } })
        },
        NodeDef("ImagePadForOutpaint", "Pad Image for Outpainting", "image/transform", listOf(image, int("left", 0, 0, EDGE, 8), int("top", 0, 0, EDGE, 8), int("right", 0, 0, EDGE, 8), int("bottom", 0, 0, EDGE, 8), int("feathering", 40, 0, EDGE)), listOf(out("IMAGE"), out("MASK")),
            about = "The new area takes the picture's edge colours, which the engine fills better than grey.") {
            val i = image("image"); val l = int("left"); val t = int("top"); val r = int("right"); val b = int("bottom"); val f = int("feathering"); val (w, h) = sized(i.w + l + r, i.h + t + b)
            listOf(i.to(id, w, h) { Pixels.pad(it, w, h, l, t) }, MaskV(id, 1, w, h) { listOf(Pixels.outpaintMask(i.w, i.h, l, t, r, b, f)) })
        },
        NodeDef("ImageInvert", "Invert Image Colors", "image/color", listOf(image), IMAGE) { listOf(image("image").map(id) { Pixels.invert(it) }) },
        NodeDef("ImageCrop", "Crop Image (DEPRECATED)", "image/transform", listOf(image, int("width", 512, 1, EDGE), int("height", 512, 1, EDGE), int("x", 0, 0, EDGE), int("y", 0, 0, EDGE)), IMAGE) {
            val i = image("image"); val x0 = min(int("x"), i.w - 1); val y0 = min(int("y"), i.h - 1); val w = min(int("width"), i.w - x0); val h = min(int("height"), i.h - y0)
            listOf(i.to(id, w, h) { Pixels.crop(it, x0, y0, w, h) })
        },
        NodeDef("EmptyImage", "Empty Image", "image", listOf(int("width", 512, 1, EDGE), int("height", 512, 1, EDGE), int("batch_size", 1, 1, 4096), int("color", 0, 0, 0xFFFFFF)), IMAGE) {
            val (w, h) = sized(int("width"), int("height")); val n = int("batch_size"); val c = int("color")
            if (n > 16) fail("batch_size", "a batch of $n pictures does not fit in the phone's memory", "16 or less")
            listOf(ImageV(id, n, w, h) { Pixels.solid(w, h, c).let { p -> List(n) { p } } })
        },
        NodeDef("ImageCompositeMasked", "Image Composite Masked", "image/compositing", listOf(link("destination", "IMAGE"), link("source", "IMAGE"), int("x", 0, 0, EDGE), int("y", 0, 0, EDGE), bool("resize_source", false), link("mask", "MASK", required = false)), IMAGE) {
            val d = image("destination"); val s0 = image("source"); val s = if (bool("resize_source")) scaled(s0, d.w, d.h, "bilinear") else s0
            val m = maskOrNull("mask"); val px = int("x"); val py = int("y"); val n = max(d.n, s.n)
            listOf(ImageV(id, n, d.w, d.h, d.alpha) { x -> val a = d.get(x); val b = s.get(x); val k = m?.get(x); List(n) { Pixels.over(a[it % a.size], b[it % b.size], px, py, k?.let { l -> l[it % l.size] }) } })
        },
        NodeDef("GetImageSize", "Get Image Size", "image", listOf(image), listOf(out("INT", "width"), out("INT", "height"), out("INT", "batch_size"))) { val i = image("image"); listOf(i.w.toLong(), i.h.toLong(), i.n.toLong()) },
        NodeDef("Canny", "Detect Edges (Canny)", "image/filters", listOf(image, float("low_threshold", 0.4, 0.01, 0.99), float("high_threshold", 0.8, 0.01, 0.99)), IMAGE) {
            val lo = float("low_threshold"); val hi = float("high_threshold"); listOf(image("image").map(id, alpha = false) { Pixels.edges(it, lo, hi) })
        },
        NodeDef("ImageBatch", "Batch Images (DEPRECATED)", "image/batch", listOf(link("image1", "IMAGE"), link("image2", "IMAGE")), IMAGE) { listOf(batch(listOf(image("image1"), image("image2")))) },
        NodeDef("BatchImagesNode", "Batch Images", "image/batch", listOf(In("images", "IMAGE", grow = In.Grow("image", min = 1, max = 50))), IMAGE) { listOf(batch(many("images").filterIsInstance<ImageV>())) },
        NodeDef("ImageFromBatch", "Get Image from Batch", "image/batch", listOf(image, int("batch_index", 0, -EDGE, EDGE), int("length", 1, 1, 4096)), IMAGE) {
            val i = image("image"); val at = int("batch_index").let { if (it < 0) i.n + it else it }.coerceIn(0, i.n - 1); val n = min(int("length"), i.n - at); listOf(ImageV(id, n, i.w, i.h, i.alpha) { x -> i.get(x).subList(at, at + n) })
        },
        NodeDef("ImageStitch", "Stitch Images", "image/transform", listOf(link("image1", "IMAGE"), pick("direction", "right", "down", "left", "up"), bool("match_image_size", true), int("spacing_width", 0, 0, 1024, 2), pick("spacing_color", "white", "black", "red", "green", "blue"), link("image2", "IMAGE", required = false)), IMAGE) {
            val a = image("image1"); val b0 = imageOrNull("image2") ?: return@NodeDef listOf(a); val dir = str("direction"); val side = dir == "right" || dir == "left"; val gap = int("spacing_width")
            val b = if (!bool("match_image_size")) b0 else if (side) scaled(b0, max(1, round(b0.w.toDouble() * a.h / b0.h)), a.h, "lanczos") else scaled(b0, a.w, max(1, round(b0.h.toDouble() * a.w / b0.w)), "lanczos")
            val (w, h) = if (side) sized(a.w + b.w + gap, max(a.h, b.h)) else sized(max(a.w, b.w), a.h + b.h + gap); val c = COLOURS.getValue(str("spacing_color")); val n = max(a.n, b.n)
            listOf(ImageV(id, n, w, h) { x -> val p = a.get(x); val q = b.get(x); List(n) { k ->
                val one = p[k % p.size]; val two = q[k % q.size]; val first = if (dir == "right" || dir == "down") one else two; val second = if (first === one) two else one
                val base = Pixels.over(Pixels.solid(w, h, c), first, if (side) 0 else (w - first.w) / 2, if (side) (h - first.h) / 2 else 0, null)
                Pixels.over(base, second, if (side) first.w + gap else (w - second.w) / 2, if (side) (h - second.h) / 2 else first.h + gap, null)
            } })
        },
        NodeDef("ImageFlip", "Flip Image", "image/transform", listOf(image, pick("flip_method", "x-axis: vertically", "y-axis: horizontally")), IMAGE) { val v = str("flip_method").startsWith("x"); listOf(image("image").map(id) { Pixels.flip(it, v) }) },
        NodeDef("ImageRotate", "Rotate Image", "image/transform", listOf(image, pick("rotation", "none", "90 degrees", "180 degrees", "270 degrees")), IMAGE) {
            val q = (str("rotation").substringBefore(' ').toIntOrNull() ?: 0) / 90; val i = image("image"); listOf(if (q % 2 == 1) i.to(id, i.h, i.w) { Pixels.turn(it, q) } else i.map(id) { Pixels.turn(it, q) })
        },
        NodeDef("ImageBlur", "Blur Image/Mask", "image/filters", listOf(link("image", "IMAGE,MASK"), int("blur_radius", 1, 1, 31), float("sigma", 1.0, 0.1, 10.0)), listOf(out("*", "blurred"))) {
            val r = int("blur_radius"); val s = float("sigma"); listOf(when (val v = any("image")) { is MaskV -> v.map(id) { Pixels.blur(it, r, s) }; else -> (v as ImageV).map(id) { Pixels.blur(it, r, s) } })
        },
        NodeDef("ImageSharpen", "Sharpen Image", "image/filters", listOf(image, int("sharpen_radius", 1, 1, 31), float("sigma", 1.0, 0.1, 10.0), float("alpha", 1.0, 0.0, 5.0)), listOf(out("IMAGE", "sharpened"))) {
            val r = int("sharpen_radius"); val s = float("sigma"); val a = float("alpha"); listOf(if (a == 0.0) image("image") else image("image").map(id) { Pixels.blur(it, r, s, a) })
        },
        NodeDef("ImageBlend", "Blend Images", "image/filters", listOf(link("image1", "IMAGE"), link("image2", "IMAGE"), float("blend_factor", 0.5, 0.0, 1.0), pick("blend_mode", "normal", "multiply", "screen", "overlay", "soft_light", "difference")), IMAGE) {
            val a = image("image1"); val b = image("image2"); val k = float("blend_factor"); val m = str("blend_mode"); listOf(ImageV(id, a.n, a.w, a.h, a.alpha) { x -> val q = b.get(x); a.get(x).mapIndexed { i, p -> Pixels.blend(p, q[i % q.size], k, m) } })
        },
        NodeDef("ResizeAndPadImage", "Resize And Pad Image", "image/transform", listOf(image, int("target_width", 512, 1, EDGE), int("target_height", 512, 1, EDGE), pick("padding_color", "white", "black"), scaling("interpolation", "area")), IMAGE) {
            val i = image("image"); val (w, h) = sized(int("target_width"), int("target_height")); val k = min(w.toDouble() / i.w, h.toDouble() / i.h); val iw = max(1, (i.w * k).toInt()); val ih = max(1, (i.h * k).toInt()); val c = COLOURS.getValue(str("padding_color")); val m = how(str("interpolation"))
            listOf(i.to(id, w, h, alpha = false) { Pixels.pad(Pixels.opaque(Pixels.resize(it, iw, ih, m)), w, h, (w - iw) / 2, (h - ih) / 2, c) })
        },
        NodeDef(
            "ResizeImageMaskNode", "Resize Image/Mask", "image/transform",
            listOf(link("input", "IMAGE,MASK"), In("resize_type", "COMBO", default = "scale dimensions", options = { RESIZE.keys.toList() }, dyn = RESIZE), scaling("scale_method", "area")), listOf(out("*", "resized")),
        ) {
            val v = any("input"); val (w, h) = if (v is ImageV) v.w to v.h else (v as MaskV).let { it.w to it.h }; val t = str("resize_type")
            fun side(n: String) = int("resize_type.$n")
            var centre = false
            val (tw, th) = when (t) {
                "scale dimensions" -> { centre = str("resize_type.crop") == "center"; fill(w, h, side("width"), side("height")) }
                "scale by multiplier" -> float("resize_type.multiplier").let { round(w * it) to round(h * it) }
                "scale longer dimension" -> side("longer_size").let { s -> if (h > w) round(w.toDouble() / h * s) to s else s to round(h.toDouble() / w * s) }
                "scale shorter dimension" -> side("shorter_size").let { s -> if (h < w) round(w.toDouble() / h * s) to s else s to round(h.toDouble() / w * s) }
                "scale width" -> fill(w, h, side("width"), 0)
                "scale height" -> fill(w, h, 0, side("height"))
                "scale total pixels" -> sqrt(float("resize_type.megapixels") * 1024 * 1024 / (w.toDouble() * h)).let { round(w * it) to round(h * it) }
                "match size" -> { centre = str("resize_type.crop") == "center"; any("resize_type.match").let { m -> if (m is ImageV) m.w to m.h else (m as MaskV).let { it.w to it.h } } }
                "scale to multiple" -> { centre = true; side("multiple").let { m -> if (w < m || h < m) w to h else w / m * m to h / m * m } }
                else -> side("multiple").let { m -> max(w / m * m, m) to max(h / m * m, m) }
            }
            listOf(if (v is ImageV) scaled(v, tw, th, str("scale_method"), centre) else scaled(v as MaskV, tw, th, str("scale_method"), centre))
        },
        NodeDef("ImageCompare", "Compare Images", "image", listOf(link("image_a", "IMAGE", required = false), link("image_b", "IMAGE", required = false)), emptyList(), output = true) {
            val a = imageOrNull("image_a"); val b = imageOrNull("image_b")
            onRun { x -> Saved(JSONObject().put("a_images", a?.let { keep(x, it, "temp", "ComfyUI_temp") } ?: JSONArray()).put("b_images", b?.let { keep(x, it, "temp", "ComfyUI_temp") } ?: JSONArray())) }
            emptyList()
        },
    )

    private fun PlanNode.batch(all: List<ImageV>): ImageV {
        val a = all.first()
        val same = all.map { scaled(it, a.w, a.h, "bilinear", true) }
        return ImageV(id, all.sumOf { it.n }, a.w, a.h, all.all { it.alpha }) { x -> same.flatMap { it.get(x) } }
    }

    private val COLOURS = mapOf("white" to 0xFFFFFF, "black" to 0, "red" to 0xFF0000, "green" to 0x00FF00, "blue" to 0x0000FF)

    /** The sizes FLUX.1 Kontext was trained on, about a megapixel each. */
    private val KONTEXT = listOf(672 to 1568, 688 to 1504, 720 to 1456, 752 to 1392, 800 to 1328, 832 to 1248, 880 to 1184, 944 to 1104).let { half -> half + (1024 to 1024) + half.map { it.second to it.first } }

    private val CLIP_TYPES = listOf("stable_diffusion", "sd3", "flux", "flux2", "lumina2", "qwen_image", "krea2", "wan", "minimax", "ace", "chroma", "hidream", "omnigen2", "ideogram4", "moss_image")

    // ---- masks -------------------------------------------------------------------------------------------------------

    private val masks = listOf(
        NodeDef("ImageToMask", "Convert Image to Mask", "image/mask", listOf(image, pick("channel", "red", "green", "blue", "alpha")), MASK) {
            val i = image("image"); val s = when (str("channel")) { "red" -> 16; "green" -> 8; "blue" -> 0; else -> 24 }; listOf(MaskV(id, i.n, i.w, i.h) { x -> i.get(x).map { Pixels.channel(it, s) } })
        },
        NodeDef("MaskToImage", "Convert Mask to Image", "image/mask", listOf(mask), IMAGE) { val m = mask("mask"); listOf(ImageV(id, m.n, m.w, m.h) { x -> m.get(x).map { Pixels.grey(it) } }) },
        NodeDef("InvertMask", "Invert Mask", "image/mask", listOf(mask), MASK) { listOf(mask("mask").map(id) { Pixels.invert(it) }) },
        NodeDef("GrowMask", "Grow Mask", "image/mask", listOf(mask, int("expand", 0, -EDGE, EDGE), bool("tapered_corners", true)), MASK) { val by = int("expand").coerceIn(-1024, 1024); val t = bool("tapered_corners"); listOf(mask("mask").map(id) { Pixels.grow(it, by, t) }) },
        NodeDef("FeatherMask", "Feather Mask", "image/mask", listOf(mask, int("left", 0, 0, EDGE), int("top", 0, 0, EDGE), int("right", 0, 0, EDGE), int("bottom", 0, 0, EDGE)), MASK) {
            val l = int("left"); val t = int("top"); val r = int("right"); val b = int("bottom"); listOf(mask("mask").map(id) { Pixels.feather(it, min(l, it.w), min(t, it.h), min(r, it.w), min(b, it.h)) })
        },
        NodeDef("SolidMask", "Create Solid Mask", "image/mask", listOf(float("value", 1.0, 0.0, 1.0), int("width", 512, 1, EDGE), int("height", 512, 1, EDGE)), MASK) { val (w, h) = sized(int("width"), int("height")); val v = float("value").toFloat(); listOf(MaskV(id, 1, w, h) { listOf(Pixels.full(w, h, v)) }) },
        NodeDef("CropMask", "Crop Mask", "image/mask", listOf(mask, int("x", 0, 0, EDGE), int("y", 0, 0, EDGE), int("width", 512, 1, EDGE), int("height", 512, 1, EDGE)), MASK) {
            val m = mask("mask"); val x0 = min(int("x"), m.w - 1); val y0 = min(int("y"), m.h - 1); val w = min(int("width"), m.w - x0); val h = min(int("height"), m.h - y0); listOf(m.to(id, w, h) { Pixels.crop(it, x0, y0, w, h) })
        },
        NodeDef("MaskComposite", "Combine Masks", "image/mask", listOf(link("destination", "MASK"), link("source", "MASK"), int("x", 0, 0, EDGE), int("y", 0, 0, EDGE), pick("operation", "multiply", "add", "subtract", "and", "or", "xor")), MASK) {
            val d = mask("destination"); val s = mask("source"); val px = int("x"); val py = int("y"); val op = str("operation"); listOf(MaskV(id, d.n, d.w, d.h) { x -> val b = s.get(x); d.get(x).mapIndexed { i, a -> Pixels.combine(a, b[i % b.size], px, py, op) } })
        },
        NodeDef("ThresholdMask", "Threshold Mask", "image/mask", listOf(mask, float("value", 0.5, 0.0, 1.0)), MASK) { val v = float("value").toFloat(); listOf(mask("mask").map(id) { m -> Pixels.map(m) { if (it > v) 1f else 0f } }) },
        NodeDef("JoinImageWithAlpha", "Join Image with Alpha", "image/compositing", listOf(image, link("alpha", "MASK")), IMAGE) {
            val i = image("image"); val m = mask("alpha"); listOf(ImageV(id, i.n, i.w, i.h, alpha = true) { x -> val a = m.get(x); i.get(x).mapIndexed { k, p -> Pixels.withAlpha(p, Pixels.invert(a[k % a.size])) } })
        },
        NodeDef("SplitImageWithAlpha", "Split Image with Alpha", "image/compositing", listOf(image), listOf(out("IMAGE"), out("MASK"))) {
            val i = image("image"); listOf(i.map(id, alpha = false) { Pixels.opaque(it) }, MaskV(id, i.n, i.w, i.h) { x -> i.get(x).map { Pixels.invert(Pixels.channel(it, 24)) } })
        },
        NodeDef("MaskPreview", "Preview Mask", "image/mask", listOf(mask), listOf(out("MASK", "mask")), output = true) {
            val m = mask("mask"); val i = ImageV(id, m.n, m.w, m.h) { x -> m.get(x).map { Pixels.grey(it) } }; saves("temp", "ComfyUI_temp", i); listOf(m)
        },
    )

    // ---- values ------------------------------------------------------------------------------------------------------

    private fun primitive(cls: String, title: String, value: In) = NodeDef(cls, title, "utilities/primitive", listOf(value), listOf(out(value.type))) { listOf(any("value")) }

    private val values = listOf(
        NodeDef("SeedNode", "Seed", "utilities", listOf(seed("seed")), listOf(out("INT", "seed")), about = "One seed for several nodes.") { listOf(long("seed")) },
        primitive("PrimitiveInt", "Int", In("value", "INT")), primitive("PrimitiveFloat", "Float", In("value", "FLOAT")), primitive("PrimitiveBoolean", "Boolean", In("value", "BOOLEAN")),
        primitive("PrimitiveString", "Text", text("value")), primitive("PrimitiveStringMultiline", "Text (Multiline)", text("value", multiline = true)),
        NodeDef("StringConcatenate", "Concatenate Text", "text", listOf(text("string_a", multiline = true), text("string_b", multiline = true), text("delimiter", "")), listOf(out("STRING"))) { listOf(str("string_a") + str("delimiter") + str("string_b")) },
        NodeDef("StringReplace", "Replace Text", "text", listOf(text("string", multiline = true), text("find", multiline = true), text("replace", multiline = true)), listOf(out("STRING"))) { listOf(if (str("find").isEmpty()) str("string") else str("string").replace(str("find"), str("replace"))) },
        NodeDef("InvertBooleanNode", "Invert Boolean", "utilities/logic", listOf(In("boolean", "BOOLEAN")), listOf(out("BOOLEAN"))) { listOf(!bool("boolean")) },
        NodeDef("ComfyNumberConvert", "Convert Number", "utilities", listOf(In("value", "*")), listOf(out("FLOAT"), out("INT"))) {
            val v = when (val r = any("value")) { is Boolean -> if (r) 1.0 else 0.0; is Number -> r.toDouble(); else -> r?.toString()?.trim()?.toDoubleOrNull() } ?: fail("value", "\"${str("value")}\" is no number", "a number"); listOf(v, v.toLong())
        },
        NodeDef("ComfySwitchNode", "If/Else Switch", "utilities/logic", listOf(In("switch", "BOOLEAN"), link("on_false", "*", required = false, lazy = true), link("on_true", "*", required = false, lazy = true)), listOf(out("*", "output")), about = "Only the branch taken is run.") {
            val side = if (bool("switch")) "on_true" else "on_false"
            if (!has(side)) fail(side, "the switch goes to \"$side\", and nothing is wired there", "\"$side\": [\"node id\", 0]")
            listOf(any(side))
        },
        NodeDef(
            "ResolutionSelector", "Resolution Selector", "utilities",
            listOf(pick("aspect_ratio", "1:1 (Square)", "2:3 (Portrait Photo)", "3:2 (Photo)", "3:4 (Portrait Standard)", "4:3 (Standard)", "9:16 (Portrait Widescreen)", "16:9 (Widescreen)", "21:9 (Ultrawide)"), float("megapixels", 1.0, 0.1, 16.0), int("multiple", 8, 8, 128, 4)),
            listOf(out("INT", "width"), out("INT", "height")),
        ) {
            val (a, b) = str("aspect_ratio").substringBefore(' ').split(':').map { it.toDouble() }; val (w, h) = megapixel(a / b, float("megapixels"), int("multiple")); listOf(w.toLong(), h.toLong())
        },
        NodeDef("PreviewAny", "Preview as Text", "utilities", listOf(link("source", "*")), listOf(out("STRING")), output = true) {
            val v = any("source"); val t = when (v) { is String, is Number, is Boolean -> v.toString(); null -> "None"; else -> typeOf(v) }; onRun { Saved(JSONObject().put("text", JSONArray(listOf(t)))) }; listOf(t)
        },
    )

    /** ⭐ Every node, by class name, in the order `/object_info` gives them. */
    val ALL: Map<String, NodeDef> = (loaders + conditioning + patches + sampling + latents + images + masks + values + ComfyClipNodes.ALL).associateBy { it.cls }
}
