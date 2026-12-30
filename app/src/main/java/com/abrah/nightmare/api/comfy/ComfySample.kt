package com.abrah.nightmare.api.comfy

import com.abrah.nightmare.ControlNetCatalog
import com.abrah.nightmare.Family
import com.abrah.nightmare.LoraLibrary
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.ModelFeatures
import com.abrah.nightmare.ModelSpec
import com.abrah.nightmare.Res
import com.abrah.nightmare.Runtime
import com.abrah.nightmare.SdSampler
import com.abrah.nightmare.UltraFix
import com.abrah.nightmare.api.A1111
import com.abrah.nightmare.api.ApiCore
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** ⭐ The size a render really has: [w] x [h] on the canvas, [outW] x [outH] of it kept. */
internal class Fit(val w: Int, val h: Int, val aspect: String?, val outW: Int, val outH: Int) {
    override fun toString() = "${outW}x$outH"

    companion object {
        /** ⭐ The size nearest [w] x [h] that [spec] renders: its shape first, then its area. ⚠ Pure but for what is installed. */
        fun of(phone: ComfyPhone, spec: ModelSpec, w: Int, h: Int): Fit {
            if (spec.fixedCanvas) {
                val canvas = spec.native
                val aspect = A1111.nearestAspect(w, h)
                val t = ModelCatalog.aspectTarget(aspect, canvas) ?: canvas
                return Fit(canvas.width, canvas.height, aspect, t.width, t.height)
            }
            val r = if (spec.isDit && !spec.fixedSizes) {
                // ⚠ The shape first: the grid's own bounds cut each side alone, and 4096x2048 would come out square.
                val top = ModelCatalog.ditMax(spec.family).toDouble()
                val k = min(top / max(w, h), 1.0).let { if (min(w, h) * it < ModelCatalog.DIT_MIN) ModelCatalog.DIT_MIN.toDouble() / min(w, h) else it }
                ModelCatalog.keptSize(spec, (w * k).roundToInt(), (h * k).roundToInt())
            } else {
                val shape = kotlin.math.ln(w.toDouble() / h)
                val area = kotlin.math.ln(w.toDouble() * h)
                phone.sizes(spec).minWithOrNull(
                    compareBy<Res>({ abs(kotlin.math.ln(it.width.toDouble() / it.height) - shape) }, { abs(kotlin.math.ln(it.width.toDouble() * it.height) - area) }),
                ) ?: spec.native
            }
            return Fit(r.width, r.height, null, r.width, r.height)
        }

        /** Why [spec] does not render just any size, for the note that names another one. */
        fun why(phone: ComfyPhone, spec: ModelSpec): String = when {
            spec.fixedCanvas -> "it renders shapes of a ${spec.native} canvas (" +
                ModelCatalog.ASPECTS.joinToString { a -> (ModelCatalog.aspectTarget(a, spec.native) ?: spec.native).toString() } + ")"
            spec.isDit && !spec.fixedSizes ->
                "its sizes are multiples of ${ModelCatalog.DIT_STEP} from ${ModelCatalog.DIT_MIN} to ${ModelCatalog.ditMax(spec.family)}"
            else -> "it renders " + phone.sizes(spec).joinToString()
        }
    }
}

/**
 * ⭐ A picture of any shape on a canvas of another: stretched when they all but agree, otherwise widened with its own edge pixels to
 * the canvas's shape and cut back out afterwards, so nothing in it is squashed.
 */
internal class Frame(private val w: Int, private val h: Int, canvasW: Int, canvasH: Int) {
    private val want = canvasW.toDouble() / canvasH
    private val have = w.toDouble() / h
    private val same = abs(kotlin.math.ln(want / have)) < 0.04
    val outW = if (same || have >= want) w else max(w, (h * want).roundToInt())
    val outH = if (same || have <= want) h else max(h, (w / want).roundToInt())
    private val x = (outW - w) / 2
    private val y = (outH - h) / 2

    fun wrap(p: Pix) = if (outW == w && outH == h) p else Pixels.pad(p, outW, outH, x, y)
    fun wrap(m: Mat) = if (outW == w && outH == h) m else Pixels.pad(m, outW, outH, x, y)
    fun unwrap(p: Pix): Pix {
        val r = if (p.w == outW && p.h == outH) p else Pixels.resize(p, outW, outH, Scale.LANCZOS)
        return if (outW == w && outH == h) r else Pixels.crop(r, x, y, w, h)
    }
}

/** ⭐ What one sampler node comes to: [n] renders, each as big as [outW] x [outH], made when a decoder asks for them. */
class SamplePlan internal constructor(
    val node: String,
    val spec: ModelSpec,
    val n: Int, val outW: Int, val outH: Int,
    /** The slots a VAE takes over in [spec], or a refusal ([Unfit]). */
    private val vaeSwap: (VaeV) -> Map<String, String>,
    /** Render [i] with the VAE files given. */
    private val render: (Exec, Int, Map<String, String>, RenderEvents) -> Pix,
    /** The mask it redraws by, and where it came from, for the check before the run. */
    val mask: MaskV? = null,
) {
    private val wanted = LinkedHashMap<Map<String, String>, ImageV>()

    fun picture(vae: VaeV): ImageV {
        val swap = vaeSwap(vae)
        return wanted.getOrPut(swap) {
            ImageV(node, n, outW, outH) { x ->
                List(n) { i ->
                    render(x, i, swap, object : RenderEvents by x.on {
                        override fun progress(step: Int, total: Int) = x.on.progress(i * total + step, n * total)
                    })
                }
            }
        }
    }

    /** ⭐ Everything asked of this node, made now: the sampler's own turn, before the decoder's. */
    fun run(x: Exec) { wanted.values.forEach { it.get(x) } }
}

/** A text encoder or VAE that is not the one the model reads. */
internal class Unfit(message: String, val instead: String?) : Exception(message)

internal object ComfySample {
    const val STEPS_MAX = com.abrah.nightmare.STEPS_MAX
    const val BATCH_MAX = 4
    private const val REFERENCES = 4

    /** ⭐ [files] put in place of [spec]'s own, slot by slot, by what each file is. Throws [Unfit]. */
    fun swap(phone: ComfyPhone, spec: ModelSpec, kind: PartKind, files: List<PartFile>, from: String, any: Set<PartFile> = emptySet()): Map<String, String> {
        val own = phone.partsOf(spec, kind) ?: return emptyMap()
        if (own.files == files) return emptyMap()
        val out = LinkedHashMap<String, String>()
        val taken = HashSet<String>()
        val what = if (kind == PartKind.CLIP) "text encoder" else "VAE"
        for (f in files) {
            val slot = own.files.firstOrNull { it.sign == f.sign && it.slot !in taken } ?: throw Unfit(
                "the $what $from (${f.sign}) does not fit ${spec.label}, which reads ${own.files.joinToString(" + ") { it.sign }}",
                phone.parts(kind).filter { p -> p.unusable == null && p.files.all { q -> own.files.any { it.sign == q.sign } } }.map { it.name }
                    .ifEmpty { listOf(own.name) }.joinToString(prefix = "one of: ") { "\"$it\"" },
            )
            taken += slot.slot
            if (f !in any && !phone.same(slot.path, f.path)) out[slot.slot] = f.path
        }
        return out
    }

    fun clipSwap(phone: ComfyPhone, spec: ModelSpec, clip: ClipV): Map<String, String> =
        if (clip.song != null) throw Unfit("the text encoder of ${clip.song.label} does not fit ${spec.label}, which makes pictures", phone.partsOf(spec, PartKind.CLIP)?.let { "\"${it.name}\"" })
        else if (clip.owner?.id == spec.id && clip.parts.isEmpty()) emptyMap()
        else swap(phone, spec, PartKind.CLIP, clip.owner?.let { phone.partsOf(it, PartKind.CLIP)?.files } ?: clip.parts.flatMap { it.files }, clip.from, clip.parts.filter { it.any }.flatMap { it.files }.toSet())

    fun vaeSwap(phone: ComfyPhone, spec: ModelSpec, vae: VaeV): Map<String, String> =
        if (vae.song != null) throw Unfit("the VAE of ${vae.song.label} does not fit ${spec.label}, which makes pictures", phone.partsOf(spec, PartKind.VAE)?.let { "\"${it.name}\"" })
        else if (vae.owner?.id == spec.id) emptyMap()
        else if (vae.from == ComfyNodes.PIXEL_SPACE) throw Unfit(
            "\"${ComfyNodes.PIXEL_SPACE}\" is for a model that renders pixels, and ${spec.label} renders latents", phone.partsOf(spec, PartKind.VAE)?.let { "\"${it.name}\"" },
        )
        else swap(phone, spec, PartKind.VAE, vae.owner?.let { phone.partsOf(it, PartKind.VAE)?.files } ?: vae.part?.files.orEmpty(), vae.from, vae.part?.takeIf { it.any }?.files.orEmpty().toSet())

    /**
     * ⭐⭐ ComfyUI's `steps` at `denoise` are the LAST steps of a longer schedule, all of them run; the engine takes the long schedule and
     * runs `denoise` of it. So what is sent is the long one and how much of it, by the engine's own rounding:
     *
     * - An SD pipeline starts at `int(n * (1 - d))` of n: the n whose run is [steps] steps.
     * - ⚠ The DiT engine runs `int(n * d) + 1` steps, from one step earlier than ComfyUI starts (`PipelineDit.hpp`, expected_steps).
     *   Sent the node's own denoise it ran 5 steps for 4, from more noise (seen on the phone, 2026-12-27). ComfyUI's schedule is
     *   `int(steps / denoise)` long, so that is n, and the part is the one that rounds to the last [steps] of it.
     */
    fun passFor(dit: Boolean, steps: Int, denoise: Double): Pass {
        if (denoise >= 1.0) return Pass(min(steps, STEPS_MAX), 1.0)
        if (dit) {
            val n = max(steps, (steps / denoise + 1e-9).toInt())
            val long = min(n, STEPS_MAX)
            val run = if (n == long) steps else (long * denoise).roundToInt().coerceIn(1, long)
            return Pass(long, (run - 0.5) / long)
        }
        val d = denoise.toFloat()
        fun runs(n: Int) = n - (n * (1.0f - d)).toInt()
        val near = (steps / denoise).roundToInt()
        val best = (max(1, near - 2)..near + 2).filter { runs(it) == steps }.minByOrNull { abs(it - steps / denoise) } ?: ceil(steps / denoise).toInt()
        return Pass(min(best, STEPS_MAX), denoise)
    }

    /** A schedule of [steps] and how much of it the engine is asked to run. */
    data class Pass(val steps: Int, val denoise: Double)

    /** ⭐ A 64-bit seed as the engine's: 31 bits, never its 0, which would roll a new one. A small seed stays itself. */
    fun seed(seed: Long): Int {
        val folded = if (seed in 1..Int.MAX_VALUE.toLong()) seed else (seed xor (seed ushr 31) xor (seed ushr 62)) and 0x7FFFFFFF
        return if (folded == 0L) Int.MAX_VALUE else folded.toInt()
    }

    /** FLUX.1, FLUX.2 and Krea 2 take their shift as an exponent (ComfyUI's ModelSamplingFlux), the other flow models as a factor. */
    private val EXPONENT = setOf(Family.FLUX1, Family.FLUX2, Family.KREA2)

    /** ⭐ A shift for [f]: [factor] as ModelSamplingAuraFlow and SD3 mean it, or [exponent] as ModelSamplingFlux does. */
    fun shift(f: Family, factor: Double? = null, exponent: Double? = null): Double {
        val v = if (f in EXPONENT) exponent ?: kotlin.math.ln(max(factor!!, 1e-3)) else factor ?: kotlin.math.exp(exponent!!)
        return v.coerceIn(0.01, SdSampler.MAX_SHIFT)
    }

    private fun plan(p: PlanNode) = p.planner

    /** Everything a sampler node of whatever shape says. */
    class Ask(
        val model: ModelV, val positive: CondV, val negative: CondV?, val cfg: Double,
        val sampler: String, val schedule: String, val steps: Int, val denoise: Double, val seed: Long, val latent: LatentV,
        /** The inputs to blame, where the node calls them otherwise. */
        val samplerIn: String = "sampler_name", val scheduleIn: String = "scheduler", val positiveIn: String = "positive",
    )

    /** ⭐⭐ One KSampler as one render of the app, or a refusal that says what to write instead. */
    fun sample(p: PlanNode, a: Ask): LatentV {
        val phone = plan(p).phone
        val spec = a.model.spec
        if (a.latent is Moving || ComfyClips.isVideo(spec)) return ComfyClips.clip(p, a)
        val f = spec.family
        if (a.denoise <= 0.0) {
            p.note("denoise 0 changes nothing: the latent goes through as it came")
            return a.latent
        }

        // ---- the prompt and what is attached to it
        val prompt = if (a.positive.zeroed) "" else a.positive.text
        if (a.positive.zeroed) p.note("the positive prompt was zeroed out: rendered with an empty one", a.positiveIn)
        val negative = if (a.negative == null || a.negative.zeroed) "" else a.negative.text
        val clips = LinkedHashMap<String, String>()
        try {
            a.positive.clip?.let { clips += clipSwap(phone, spec, it) }
            a.negative?.takeIf { !it.zeroed && it.text.isNotBlank() }?.clip?.let {
                if (clipSwap(phone, spec, it) != clips) p.fail("negative", "the two prompts are encoded by different text encoders, and one render has one", "the same CLIP for both prompts")
            }
        } catch (e: Unfit) {
            p.fail(a.positiveIn, e.message!!, e.instead?.let { "clip_name = $it" })
        }
        if (f == Family.FLUX1 && a.positive.guidance != null && abs(a.positive.guidance - 3.5) > 0.01) {
            p.note("the engine keeps FLUX.1's guidance at 3.5: ${num(a.positive.guidance)} has no effect")
        }

        // ---- LoRAs
        val loras = LinkedHashMap<String, Double>()
        for (l in a.model.loras) loras[l.file] = (loras[l.file] ?: 0.0) + l.strength
        loras.values.removeAll { it == 0.0 }
        if (loras.isNotEmpty() && !ApiCore.takesLoras(spec)) {
            p.fail("model", "${spec.label} cannot take LoRAs", "one of the models that can: " + names(phone.models().filter { ApiCore.takesLoras(it) }) + ", or no LoRA")
        }
        val base = LoraLibrary.Base.of(spec)
        for ((file, k) in loras.toMap()) {
            val of = phone.loraBase(file)
            if (base != null && of != base && of != LoraLibrary.Base.OTHER) p.note("the LoRA \"$file\" was made for ${of.label}, not for ${spec.label}: it will probably do nothing")
            val range = com.abrah.nightmare.LoraSpec.typedRange(spec.isDit)
            if (k !in range) {
                loras[file] = k.coerceIn(range)
                p.note("LoRA \"$file\": strength ${num(k)} is brought to ${num(loras[file]!!)}, the most this model's engine takes")
            }
        }

        // ---- the numbers
        if (a.model.guidancePatches.isNotEmpty() && a.cfg > 1.0) {
            val (node, cls) = a.model.guidancePatches.first()
            p.planner.failAt(node, "$cls changes how cfg is applied, which the engine keeps to itself", "no $cls: wire its model input straight to what it feeds, or use cfg 1.0, where it does nothing")
        }
        val choice = ComfySamplers.choose(f, a.sampler, a.schedule) ?: p.fail(
            a.samplerIn, "${spec.label}'s engine has no sampler \"${a.sampler}\"",
            "\"${ComfySamplers.near(a.sampler, f)}\" (it has ${ComfySamplers.samplers(f).joinToString()})", "value_not_in_list",
        )
        choice.note?.let { p.note(it, a.scheduleIn) }
        val cfg = a.cfg.coerceIn(1.0, 20.0)
        if (abs(cfg - a.cfg) > 1e-6) p.note("cfg ${num(a.cfg)} is brought to ${num(cfg)}: the engine takes 1 to 20", "cfg")
        if (spec.cfg <= 1.0 && cfg > 1.5) p.note("${spec.label} is made for cfg 1.0 and about ${spec.steps} steps: cfg ${num(cfg)} doubles the time and tends to burn the picture", "cfg")
        else if (spec.steps <= 12 && a.steps > spec.steps * 2) p.note("${spec.label} is made for about ${spec.steps} steps: ${a.steps} only take longer", "steps")

        // ---- where it starts
        val lat = a.latent
        var init: ImageV? = null
        var mask = lat.mask
        if (lat is EmptyLatent) {
            if (mask != null) { p.note("a mask on an empty latent marks nothing: the whole picture is made", "latent_image"); mask = null }
            if (a.denoise < 1.0) p.note("denoise ${num(a.denoise)} on an empty latent is taken as 1.0: there is no picture to start from", "denoise")
        } else if (a.denoise < 1.0 || mask != null) {
            init = try {
                lat.picture((lat as? EncodedLatent)?.vae ?: VaeV(spec, null, spec.id), p.id)
            } catch (e: Unfit) { p.fail("latent_image", e.message!!, e.instead) }
        } else if (a.positive.references.isEmpty()) {
            p.note("denoise 1.0 starts from pure noise, so the input picture only gives its size. " +
                if (f.edit) "To edit the picture, give it to the prompt with ReferenceLatent" else "For image to image use 0.4 to 0.8", "denoise")
        }
        if (mask != null && spec.matte) mask = null
        if (mask != null && !SdSampler.canInpaint(f)) {
            p.fail("latent_image", "${spec.label} cannot redraw only a masked part", "one of the models that can: " + names(phone.models().filter { SdSampler.canInpaint(it.family) }))
        }
        if (spec.fill && mask == null) p.fail("latent_image", "${spec.label} fills a masked hole and makes nothing else", "InpaintModelConditioning with a mask, or another model")
        val denoise = if (init == null) 1.0 else a.denoise.coerceIn(0.01, 1.0)
        val pass = passFor(spec.isDit, a.steps, denoise)
        val steps = pass.steps
        if (steps == STEPS_MAX && a.steps / denoise > STEPS_MAX + 1) {
            p.note("the engine runs a schedule of $STEPS_MAX steps at most, so " + (if (denoise < 1.0) "at denoise ${num(denoise)} it runs ${(STEPS_MAX * denoise).roundToInt()} of the ${a.steps}" else "${a.steps} become $STEPS_MAX"), "steps")
        }

        // ---- reference pictures
        var refs = a.positive.references
        // ⭐ Anima, and MOSS-Image on a newer chip, draw the CHARACTER of a picture (SnapRef): the pictures go on its own ports, never in as the one to edit.
        val character = refs.isNotEmpty() && !f.edit && phone.character(spec) != null
        if (character) {
            if (phone.character(spec) == false) p.fail(a.positiveIn, "${spec.label} reads a character's picture with SnapRef, which is not on the phone", "install SnapRef in the app: Models, Tools; or no ReferenceLatent", NEEDS_SNAPREF,
                mapOf("download" to com.abrah.nightmare.SnapRef.tool(f)))
            if (mask != null) p.fail(a.positiveIn, "${spec.label} does not read a character's picture while it redraws a masked part", "no ReferenceLatent, or no mask")
            val room = if (com.abrah.nightmare.SnapRef.takesMore(f, inpaint = false)) com.abrah.nightmare.SnapRef.PORTS.size else 1
            if (refs.sumOf { it.n } > room) p.fail(a.positiveIn, "${refs.sumOf { it.n }} reference pictures: ${spec.label} takes $room, a character each", "at most $room")
        } else if (refs.isNotEmpty()) {
            if (!f.edit) p.fail(a.positiveIn, "${spec.label} cannot read reference pictures", (phone.models().filter { it.family.edit }.takeIf { it.isNotEmpty() }
                ?.let { "an edit model: " + names(it) } ?: "an edit model (none is installed)") + "; or VAEEncode the picture and use denoise 0.4 to 0.8")
            // The picture it starts from is the engine's first reference already.
            if (init != null) refs = refs.filterNot { it === init }
            val room = if (mask != null) (if (f == Family.FIBO2) 0 else 1) else if (init != null) REFERENCES - 1 else REFERENCES
            if (refs.sumOf { it.n } > room) p.fail(a.positiveIn, "${refs.sumOf { it.n }} reference pictures: ${spec.label} takes $room here" + (if (init != null) " beside the one it starts from" else ""), "at most $room")
            if (init != null && mask == null) p.note("${spec.label} also reads the picture it starts from as a reference")
        }

        // ---- ControlNet
        if (a.positive.controls.size > 1) p.fail(a.positiveIn, "two ControlNets on one prompt: the engine takes one", "the one that matters most")
        val control = a.positive.controls.firstOrNull()
        if (control != null) control(p, spec, control)

        // ---- the size
        val n = lat.n
        if (n > BATCH_MAX) p.fail("latent_image", "a batch of $n: at most $BATCH_MAX pictures a run", "batch_size $BATCH_MAX or less, and the workflow again with another seed")
        val fit = Fit.of(phone, spec, lat.w, lat.h)
        val tile = UltraFix.tileFor(f)
        val tiled = init != null && mask == null && control == null && tile != null && !spec.isInpaint && spec.runtime != Runtime.CPU &&
            min(lat.w, lat.h) >= tile && lat.w.toLong() * lat.h > 1.25 * fit.outW * fit.outH
        val outW = if (init == null) fit.outW else lat.w
        val outH = if (init == null) fit.outH else lat.h
        if (init == null && (outW != lat.w || outH != lat.h)) p.note("rendered at $fit, not ${lat.w}x${lat.h}: ${spec.label}: ${Fit.why(phone, spec)}", "latent_image")
        else if (tiled) p.note("over what ${spec.label} renders in one go ($fit): redrawn in tiles at ${lat.w}x${lat.h}")
        else if (init != null && mask == null && lat.w.toLong() * lat.h > 1.2 * fit.outW * fit.outH) p.note("redrawn at $fit and brought back to ${lat.w}x${lat.h}: ${spec.label}: ${Fit.why(phone, spec)}")

        val seed0 = a.seed
        val start = init
        val by = mask
        val job = SamplePlan(p.id, spec, n, outW, outH, { vaeSwap(phone, spec, it) }, { x, i, vae, on ->
            val frame = start?.let { Frame(it.w, it.h, fit.outW, fit.outH) }
            var image = start?.get(x)?.let { Pixels.opaque(it[i % it.size]) }
            val marked = by?.get(x)?.let { m -> Pixels.resize(m[i % m.size], outW, outH, Scale.BILINEAR) }
            if (marked != null && Pixels.isEmpty(marked)) throw IllegalArgumentException(EMPTY_MASK)
            if (tiled) image = UltraFix.snap(outW, outH).let { (w, h) -> Pixels.resize(image!!, w, h, Scale.LANCZOS) }
            val given = refs.flatMap { it.get(x) }.map { Pixels.opaque(it) }.toMutableList()
            if (image == null && given.isNotEmpty() && !character) {
                // ⭐ The first reference goes in as the picture to edit when it has the canvas's shape, as the app's own Edit does; the
                // engine has three more places, so a fourth of another shape is widened to it.
                val r = given.first()
                val alike = abs(kotlin.math.ln(r.w.toDouble() / r.h * fit.outH / fit.outW)) < 0.03
                if (alike || given.size == REFERENCES) image = Frame(r.w, r.h, fit.outW, fit.outH).wrap(given.removeAt(0))
            }
            val made = x.phone.render(
                RenderJob(
                    spec = spec, parts = clips + vae, loras = loras.map { LoraUse(it.key, it.value) }, shift = a.model.shift,
                    prompt = prompt, negative = negative, steps = steps, cfg = cfg, scheduler = choice.scheduler,
                    seed = seed(seed0 + i), denoise = pass.denoise, width = fit.w, height = fit.h, aspect = fit.aspect,
                    image = if (tiled || start == null) image else frame!!.wrap(image!!), mask = marked?.let { frame!!.wrap(it) },
                    references = given,
                    control = control?.let { c ->
                        val pic = Pixels.opaque(c.image.get(x).let { it[i % it.size] })
                        ControlJob(c.type!!, c.strength.coerceIn(0.0, 2.0), Pixels.centre(pic.w, pic.h, fit.outW, fit.outH).let { (cx, cy, cw, ch) -> Pixels.crop(pic, cx, cy, cw, ch) },
                            ready = c.type == "canny" && Pixels.looksLikeEdges(pic), end = c.end.takeIf { f == Family.ANIMA_DIT })
                    },
                    tiled = tiled,
                ), on,
            )
            val whole = if (frame == null || tiled) made else frame.unwrap(made)
            // ⭐ What the mask does not mark stays the picture that was given, not a copy of it through the VAE and a smaller canvas.
            if (marked == null) whole
            else Pixels.keepOutside(Pixels.opaque(start!!.get(x).let { it[i % it.size] }), whole, marked, (8.0 * outW / fit.outW).roundToInt().coerceIn(8, 32))
        }, by)
        return SampledLatent(job)
    }

    /** The [Problem.type] of a workflow that waits for SnapRef's download. */
    const val NEEDS_SNAPREF = "snapref_not_installed"

    /** …and for a ControlNet's. [Problem.extra] `download` says which, as the app's own offer does ([com.abrah.nightmare.NeedsDownload.tool]). */
    const val NEEDS_CONTROL = "controlnet_not_installed"

    const val EMPTY_MASK = "the mask is empty, so there is nothing to redraw. LoadImage's MASK is the picture's transparent part: send a PNG with the area erased, or a black and white picture through LoadImageMask (channel red, white = redraw)"

    private fun control(p: PlanNode, spec: ModelSpec, c: ControlUse) {
        val phone = plan(p).phone
        val takes = phone.steers(spec)
        fun canDo() = phone.models().filter { phone.steers(it).isNotEmpty() }
        if (takes.isEmpty()) p.planner.failAt(
            // ⭐ Anima 2.9B says why: Anima 2B, of the same name, takes one ([AnimaControl.fits]).
            c.node, if (com.abrah.nightmare.AnimaControl.fits(spec)) "${spec.label} cannot take a ControlNet" else "${spec.label} is Anima 2.9B, and Anima's ControlNet was made for Anima 2B",
            canDo().takeIf { it.isNotEmpty() }?.let { "a model that can: " + names(it) } ?: "an \"SD 1.5 Swap\", \"SDXL Swap\" or Anima 2B model (none that can is installed), or no ControlNet",
        )
        val installed = phone.controls(spec)
        if (c.type == null) p.planner.failAt(c.node, "\"${c.name}\" does not say which ControlNet it is", "canny, depth or openpose in ControlNetLoader")
        if (c.type !in takes) p.planner.failAt(c.node, "${spec.label} takes no ${c.type} ControlNet", takes.joinToString(" or "))
        if (c.type !in installed) p.planner.failAt(
            c.node, "the ${c.type} ControlNet for ${spec.family.label} is not on the phone",
            if (installed.isEmpty()) "download it in the app: Models, Tools" else "one that is: ${installed.joinToString()}",
            NEEDS_CONTROL, mapOf("download" to ControlNetCatalog.idFor(spec.family, c.type)),
        )
        if (spec.family == Family.ANIMA_DIT) {
            if (c.start > 0.0) p.planner.noteAt(c.node, "the ControlNet works from the first step: start_percent has no equal", "start_percent")
        } else if (c.start > 0.0 || (c.end ?: 1.0) < 1.0) {
            p.planner.noteAt(c.node, "the ControlNet works on every step: start_percent and end_percent have no equal on ${spec.label}. A lower strength loosens it", "end_percent")
        }
    }

    fun names(specs: List<ModelSpec>): String = specs.joinToString { "\"${it.id}\"" }.ifEmpty { "none is installed" }

    fun num(v: Double): String = com.abrah.nightmare.LoraSpec.number(v)
}
