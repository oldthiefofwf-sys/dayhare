package com.abrah.nightmare.create

import com.abrah.nightmare.Graph
import com.abrah.nightmare.LoraSpec
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.ModelSpec
import com.abrah.nightmare.PromptLoras
import com.abrah.nightmare.Res
import com.abrah.nightmare.Runtime
import com.abrah.nightmare.Source
import com.abrah.nightmare.UltraFix
import com.abrah.nightmare.api.A1111
import com.abrah.nightmare.api.comfy.ComfySamplers
import com.abrah.nightmare.canvas.Pt
import com.abrah.nightmare.canvas.Workflow
import com.abrah.nightmare.canvas.comfyNode
import com.abrah.nightmare.canvas.layoutAtRecipeOrigin
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * ⭐⭐ The text-to-image page's fields, as A1111's WebUI has them on its txt2img tab. ⚠ Pure: the page draws it, [CreateSession]
 * runs it, and [workflow] is the one place it becomes something the engine can render: a ComfyUI graph, the same one
 * "Open in nodes" shows.
 */
data class CreateForm(
    /** The checkpoint's id ([ModelSpec.id]); blank until a model is installed. */
    val model: String = "",
    /** ⭐ With A1111's `<lora:name:0.8>` tags in it: they load the LoRA and are not read as words. */
    val prompt: String = "",
    val negative: String = "",
    /** ComfyUI's names ([ComfySamplers]), shown by A1111's ([samplerLabel], [scheduleLabel]). */
    val sampler: String = "euler",
    val schedule: String = "normal",
    val steps: Int = ModelCatalog.DEFAULT_STEPS,
    val cfg: Double = ModelCatalog.DEFAULT_CFG,
    val width: Int = 512,
    val height: Int = 512,
    /** A1111's: -1 rolls a new one for every Generate. */
    val seed: Long = RANDOM,
    /** ⭐ Pictures a Generate makes, one after another, each with the next seed. */
    val count: Int = 1,
    /** ⭐ A1111's Hires. fix: the picture is enlarged and drawn over once more. */
    val hires: Boolean = false,
    val hiresScale: Double = 1.5,
    /** As A1111's: 0 is as many as the first pass. */
    val hiresSteps: Int = 0,
    val hiresDenoise: Double = 0.45,
) {
    /** The LoRAs the prompt names, in its order; a name written twice counts once, as last written. */
    val loras: List<PromptLoras.Tag> get() = PromptLoras.extract(prompt).tags.associateBy { it.name.lowercase() }.values.toList()

    /** ⭐ [name] at [strength] in the prompt: its tag rewritten where it stands, or added at the end; null takes it out. */
    fun withLora(name: String, strength: Double?): CreateForm {
        val bare = name.substringBeforeLast(".safetensors")
        val tag = Regex("""<\s*lora\s*:\s*${Regex.escape(bare)}(?:\.safetensors)?\s*(?::[^>]*)?>""", RegexOption.IGNORE_CASE)
        val said = strength?.let { "<lora:$bare:${LoraSpec.number(it)}>" }
        val at = tag.find(prompt)
        val next = when {
            said == null -> tag.replace(prompt, "").replace(Regex("""\s*,(?:\s*,)+"""), ",").replace(Regex("""[ \t]{2,}"""), " ").trim().trim(',').trim()
            at != null -> prompt.replaceRange(at.range, said)
            prompt.isBlank() -> said
            else -> prompt.trimEnd().trimEnd(',') + ", " + said
        }
        return copy(prompt = next)
    }

    fun toJson(): String = JSONObject().put("model", model).put("prompt", prompt).put("negative", negative).put("sampler", sampler)
        .put("schedule", schedule).put("steps", steps).put("cfg", cfg).put("width", width).put("height", height).put("seed", seed)
        .put("count", count).put("hires", hires).put("hires_scale", hiresScale).put("hires_steps", hiresSteps)
        .put("hires_denoise", hiresDenoise).toString()

    companion object {
        const val RANDOM = -1L

        /** ⚠ The engine's seeds are 31 bits, and 0 asks it to roll one. */
        const val SEED_TOP = Int.MAX_VALUE.toLong()
        const val COUNT_TOP = 4
        const val STEPS_TOP = 60
        const val CFG_TOP = 20.0
        const val SCALE_TOP = 2.0

        const val FIRST_PASS = "KSampler"
        const val SECOND_PASS = "Hires. fix"
        const val SAVED = "Save Image"

        /** ⚠ Every field on its own: a file from an older or newer build keeps what it can. */
        fun fromJson(text: String?): CreateForm? = runCatching {
            val o = JSONObject(text!!)
            val d = CreateForm()
            CreateForm(
                o.optString("model"), o.optString("prompt"), o.optString("negative"), o.optString("sampler", d.sampler),
                o.optString("schedule", d.schedule), o.optInt("steps", d.steps).coerceIn(1, STEPS_TOP),
                o.optDouble("cfg", d.cfg).takeIf { it.isFinite() }?.coerceIn(0.0, CFG_TOP) ?: d.cfg,
                o.optInt("width", d.width).coerceIn(64, 8192), o.optInt("height", d.height).coerceIn(64, 8192),
                o.optLong("seed", RANDOM).coerceIn(RANDOM, SEED_TOP - COUNT_TOP), o.optInt("count", 1).coerceIn(1, COUNT_TOP), o.optBoolean("hires"),
                o.optDouble("hires_scale", d.hiresScale).takeIf { it.isFinite() }?.coerceIn(1.0, SCALE_TOP) ?: d.hiresScale,
                o.optInt("hires_steps").coerceIn(0, STEPS_TOP),
                o.optDouble("hires_denoise", d.hiresDenoise).takeIf { it.isFinite() }?.coerceIn(0.05, 1.0) ?: d.hiresDenoise,
            )
        }.getOrNull()

        // ---- what a model takes ------------------------------------------------------------------------------------

        /** ⭐ A form on [spec]'s own recommendation, a prompt of the model's own to start from. */
        fun start(spec: ModelSpec): CreateForm =
            CreateForm(prompt = spec.starterPrompt, negative = spec.starterNegative).on(spec, null)

        /** The model's recommended sampler and schedule by ComfyUI's names. */
        fun recommended(spec: ModelSpec): Pair<String, String> {
            val all = samplers(spec).flatMap { s -> schedules(spec, s).map { s to it } }
            return all.firstOrNull { (s, k) -> ComfySamplers.choose(spec.family, s, k)?.scheduler == spec.scheduler }
                ?: all.firstOrNull() ?: ("euler" to "normal")
        }

        /** ⚠ Without the names ComfyUI has twice (the `_gpu` ones): one method, one row. */
        fun samplers(spec: ModelSpec): List<String> = ComfySamplers.samplers(spec.family).filterNot { it.endsWith("_gpu") || it == "ddim" }

        /** ⭐ Only the schedules this model's engine really has for [sampler]: one it would swap for another is not offered. */
        fun schedules(spec: ModelSpec, sampler: String): List<String> {
            val real = ComfySamplers.SCHEDULERS.filter { ComfySamplers.choose(spec.family, sampler, it)?.note == null }
            return real.distinctBy { ComfySamplers.choose(spec.family, sampler, it)?.scheduler }.ifEmpty { listOf("normal") }
        }

        /** ⭐ Whether any width and height will do; else [shapes] is the whole list. */
        fun anySize(spec: ModelSpec): Boolean = spec.isDit && !spec.fixedSizes

        /** ⭐ The size nearest [w] x [h] that [spec] renders. [sizes]: what it has on this phone, for a model with a list. */
        fun sizeOn(spec: ModelSpec, w: Int, h: Int, sizes: List<Res> = spec.resolutions): Res = when {
            spec.fixedCanvas -> ModelCatalog.aspectTarget(A1111.nearestAspect(w, h), spec.native) ?: spec.native
            anySize(spec) -> ModelCatalog.keptSize(spec, w, h)
            else -> sizes.ifEmpty { listOf(spec.native) }.minBy { r ->
                val shape = kotlin.math.abs(kotlin.math.ln(r.width.toDouble() / r.height * h / w))
                shape * 4 + kotlin.math.abs(kotlin.math.ln(r.width.toDouble() * r.height / (w.toDouble() * h)))
            }
        }

        /** ⭐ The shapes to tap, each with its size on [spec]; the list a model has when it has one. */
        fun shapes(spec: ModelSpec, sizes: List<Res> = spec.resolutions): List<Pair<String, Res>> = when {
            spec.fixedCanvas -> SHAPES.map { it to (ModelCatalog.aspectTarget(it, spec.native) ?: spec.native) }
            anySize(spec) -> SHAPES.map { a -> a to ModelCatalog.ditFit(ModelCatalog.ratioValue(a)!!.toFloat(), spec.native) }
            else -> sizes.ifEmpty { listOf(spec.native) }.map { (ModelCatalog.ratioOf(it) ?: it.toString()) to it }
        }
        private val SHAPES = listOf("1:1", "3:4", "4:3", "2:3", "3:2", "9:16", "16:9")

        /** ⭐ What Hires. fix ends at, or null where [spec] has nothing larger than [form]'s size to draw it over at. */
        fun hiresSize(form: CreateForm, spec: ModelSpec): Res? {
            // ⚠ As [com.abrah.nightmare.api.comfy.ComfyNodes] rounds "Upscale Latent By": the picture comes out at exactly this.
            val w = (form.width / 8 * form.hiresScale).roundToInt() * 8
            val h = (form.height / 8 * form.hiresScale).roundToInt() * 8
            if (w.toLong() * h <= form.width.toLong() * form.height * 11 / 10) return null
            // ⭐ SD 1.5 and SDXL draw a larger one over in tiles; a DiT in one go, up to its own largest.
            val tile = UltraFix.tileFor(spec.family)
            val drawn = when {
                tile != null -> minOf(w, h) >= tile && !spec.isInpaint && spec.runtime != Runtime.CPU
                anySize(spec) -> maxOf(w, h) <= ModelCatalog.ditMax(spec.family) && ModelCatalog.ditAreaFits(spec.family, w, h)
                else -> false
            }
            return if (drawn) Res(w, h) else null
        }

        private val SAMPLER_NAMES = mapOf(
            "euler" to "Euler", "euler_ancestral" to "Euler a", "heun" to "Heun", "dpmpp_sde" to "DPM++ SDE", "dpmpp_2m" to "DPM++ 2M",
            "dpmpp_2m_sde" to "DPM++ 2M SDE", "dpmpp_3m_sde" to "DPM++ 3M SDE", "lcm" to "LCM", "ddim" to "DDIM", "ipndm" to "IPNDM",
            "res_multistep" to "Res Multistep", "er_sde" to "ER SDE",
        )
        private val SCHEDULE_NAMES = mapOf(
            "normal" to "Normal", "simple" to "Simple", "sgm_uniform" to "SGM Uniform", "karras" to "Karras", "exponential" to "Exponential",
            "beta" to "Beta", "linear_quadratic" to "Linear Quadratic", "beta57" to "Beta57", "bong_tangent" to "Bong Tangent",
            "ddim_uniform" to "DDIM Uniform",
        )
        fun samplerLabel(s: String) = SAMPLER_NAMES[s] ?: s
        fun scheduleLabel(s: String) = SCHEDULE_NAMES[s] ?: s
    }

    /**
     * ⭐ This form on [spec], coming from [was]. What still stood at the old model's recommendation takes the new one's; what the
     * person set stays, as near as the model has it. ⚠ Steps and CFG are the exception when the two models differ in kind: a
     * distilled model at CFG 7 burns, an ordinary one at 4 steps is mud, so those follow the model unless both take the same.
     */
    fun on(spec: ModelSpec, was: ModelSpec?, sizes: List<Res> = spec.resolutions): CreateForm {
        val (s, k) = recommended(spec)
        val old = was?.let { recommended(it) }
        val alike = was != null && was.cfg == spec.cfg && was.steps == spec.steps
        val keepsSampler = old != null && (sampler to schedule) != old && sampler in samplers(spec) && schedule in schedules(spec, sampler)
        val mineSize = was != null && (width != was.native.width || height != was.native.height)
        val size = if (mineSize) sizeOn(spec, width, height, sizes) else spec.native
        val next = copy(
            model = spec.id,
            prompt = if (prompt.isBlank() || prompt == was?.starterPrompt) spec.starterPrompt else prompt,
            negative = if (was != null && negative == was.starterNegative) spec.starterNegative else negative,
            sampler = if (keepsSampler) sampler else s, schedule = if (keepsSampler) schedule else k,
            steps = if (alike) steps else spec.steps.coerceIn(1, STEPS_TOP), cfg = if (alike) cfg else spec.cfg,
            width = size.width, height = size.height,
        )
        return if (next.hires && hiresSize(next, spec) == null) next.copy(hires = false) else next
    }

    /** What stands in the way of a Generate, or the graph for it. */
    class Built(val workflow: Workflow, /** LoRAs the prompt names that are not on the phone. */ val missing: List<String>)

    /**
     * ⭐⭐ The form as a ComfyUI graph at [seed]: Load Checkpoint, a Load LoRA per tag, the two prompts, KSampler, and for Hires.
     * fix the enlarged latent through a second KSampler. [installed]: the LoRA files on the phone. [apart]: for the nodes page, with
     * the model, its CLIP and its VAE from three loaders; the lists left empty start on the model's own files.
     */
    fun workflow(seed: Long, spec: ModelSpec, installed: List<String>, apart: Boolean = false): Built {
        val nodes = ArrayList<com.abrah.nightmare.Node>()
        val at = HashMap<String, Pt>()
        fun put(n: com.abrah.nightmare.Node, x: Float, y: Float) { nodes += n; at[n.id] = Pt(x, y) }
        var model = Source(if (apart) "Load Diffusion Model" else "Load Checkpoint", "MODEL")
        var clip = Source(if (apart) "Load CLIP" else "Load Checkpoint", "CLIP")
        val vae = Source(if (apart) "Load VAE" else "Load Checkpoint", "VAE")
        if (apart) {
            put(comfyNode("Load Diffusion Model", "UNETLoader", mapOf("unet_name" to spec.id)), 0f, 0f)
            put(comfyNode("Load CLIP", "CLIPLoader"), 0f, 200f)
            put(comfyNode("Load VAE", "VAELoader"), 0f, 430f)
        } else put(comfyNode("Load Checkpoint", "CheckpointLoaderSimple", mapOf("ckpt_name" to spec.id)), 0f, 0f)
        val missing = ArrayList<String>()
        var x = 290f
        for (tag in loras) {
            val file = PromptLoras.resolve(tag.name, installed)
            if (file == null) { missing += tag.name; continue }
            val id = "Load LoRA" + if (nodes.any { it.id == "Load LoRA" }) " ${nodes.count { it.id.startsWith("Load LoRA") } + 1}" else ""
            val w = LoraSpec.number(tag.strength)
            put(comfyNode(id, "LoraLoader", mapOf("lora_name" to file, "strength_model" to w, "strength_clip" to w), "model" to model, "clip" to clip), x, 0f)
            model = Source(id, "MODEL"); clip = Source(id, "CLIP")
            x += 290f
        }
        val said = PromptLoras.extract(prompt).text
        put(comfyNode("Positive", "CLIPTextEncode", mapOf("text" to said), "clip" to clip), x, 0f)
        put(comfyNode("Negative", "CLIPTextEncode", mapOf("text" to PromptLoras.extract(negative).text), "clip" to clip), x, 250f)
        put(comfyNode("Empty Latent Image", "EmptyLatentImage", mapOf("width" to "$width", "height" to "$height")), 0f, if (apart) 600f else 290f)
        x += 360f
        fun sampling(steps: Int, denoise: Double) = mapOf(
            "seed" to "$seed", "control_after_generate" to "fixed", "steps" to "$steps", "cfg" to LoraSpec.number(cfg),
            "sampler_name" to sampler, "scheduler" to schedule, "denoise" to LoraSpec.number(denoise),
        )
        fun wired(latent: Source) = arrayOf(
            "model" to model, "positive" to Source("Positive", "CONDITIONING"), "negative" to Source("Negative", "CONDITIONING"), "latent_image" to latent,
        )
        put(comfyNode(FIRST_PASS, "KSampler", sampling(steps, 1.0), *wired(Source("Empty Latent Image", "LATENT"))), x, 0f)
        x += 290f
        var last = FIRST_PASS
        if (hires && hiresSize(this, spec) != null) {
            put(comfyNode("Upscale Latent By", "LatentUpscaleBy", mapOf("scale_by" to LoraSpec.number(hiresScale)), "samples" to Source(FIRST_PASS, "LATENT")), x, 0f)
            x += 290f
            put(comfyNode(SECOND_PASS, "KSampler", sampling(passSteps, hiresDenoise), *wired(Source("Upscale Latent By", "LATENT"))), x, 0f)
            x += 290f
            last = SECOND_PASS
        }
        put(comfyNode("VAE Decode", "VAEDecode", emptyMap(), "samples" to Source(last, "LATENT"), "vae" to vae), x, 0f)
        put(comfyNode(SAVED, "SaveImage", emptyMap(), "images" to Source("VAE Decode", "IMAGE")), x + 290f, 0f)
        return Built(Workflow(Graph(nodes), layoutAtRecipeOrigin(at)), missing)
    }

    /**
     * ⭐ The steps the second pass really takes. ⚠ The two tools count apart: A1111 draws `steps x denoise` of what is typed, a
     * KSampler all of them, so the node gets the product and a number copied from A1111 costs what it costs there.
     */
    val passSteps: Int get() = ((if (hiresSteps > 0) hiresSteps else steps) * hiresDenoise).roundToInt().coerceAtLeast(1)
}
