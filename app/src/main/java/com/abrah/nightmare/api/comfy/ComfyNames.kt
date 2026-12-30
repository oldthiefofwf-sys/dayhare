package com.abrah.nightmare.api.comfy

import com.abrah.nightmare.Family
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.ModelSpec

/**
 * ⭐⭐ The names a workflow uses, matched to what the phone has.
 *
 * An agent writes the file names it knows (`z_image_turbo_bf16.safetensors`, `qwen_3_4b.safetensors`, `ae.safetensors`); the phone
 * holds the same models under its own names and in its own formats. ⚠ Nothing is guessed: a name is taken when it is the same name
 * less its folder, extension and precision, or is in the table of official names below, and when only ONE file fits. What was used
 * is said in the answer; anything else is refused with the list of what there is.
 */
object ComfyNames {

    /** What a workflow's name was taken for. [exact]: it is the listed name, letter for letter. */
    class Pick<T>(val value: T, val name: String, val exact: Boolean)

    /** Precision, format and release words that do not change which model a file is. */
    private val NOISE = Regex(
        "(fp16|fp32|bf16|fp8|f16|int8|int4|w4a8|nvfp4|gptq|awq|nf4|e4m3fn|e5m2|q4_0|q4_1|q8_0|q4_k_m|q5_k_m|q6_k|scaled|fast|pruned|emaonly|mixed|convrot|comfy|repackaged|safetensors|gguf|ckpt|pth|sft|bin)",
    )

    /** ⚠ Pure: a name reduced to what tells models apart: `Flux-2-Klein-4B_fp8.safetensors` is `flux2klein4b`. */
    fun plain(name: String): String {
        val file = name.replace('\\', '/').substringAfterLast('/')
        val stem = file.replace(Regex("\\.(safetensors|gguf|ckpt|pth|pt|sft|bin)$", RegexOption.IGNORE_CASE), "").lowercase()
        // Each noise word only where it is a word of its own: `fp8` in `x_fp8_scaled`, never the `fast` in `breakfast`.
        val kept = stem.split(Regex("[^a-z0-9.]+")).filter { it.isNotEmpty() }
        val words = kept.joinToString("_").let { joined -> ("_" + joined + "_").replace(Regex("(?<=_)(?:${NOISE.pattern})+(?=_)"), "") }
        val bare = words.replace(Regex("(?<=[^a-z0-9])v(?=\\d)"), "").replace(Regex("[^a-z0-9]"), "")
        return bare.ifEmpty { stem.replace(Regex("[^a-z0-9]"), "") }
    }

    /**
     * The one of [all] that [wanted] names, or null. [names] gives an entry's names, the one it is listed under first.
     */
    fun <T> match(wanted: String, all: List<T>, names: (T) -> List<String>): Pick<T>? {
        all.firstOrNull { names(it).first() == wanted }?.let { return Pick(it, names(it).first(), true) }
        fun only(test: (String) -> Boolean): Pick<T>? =
            all.filter { t -> names(t).any(test) }.singleOrNull()?.let { Pick(it, names(it).first(), false) }
        only { it.equals(wanted, ignoreCase = true) }?.let { return it }
        val p = plain(wanted)
        if (p.length < 2) return null
        only { plain(it) == p }?.let { return it }
        return null
    }

    fun model(phone: ComfyPhone, wanted: String): Pick<ModelSpec>? = of(phone.models(), wanted)

    /** ⭐ A picture or a video model. */
    fun anyModel(phone: ComfyPhone, wanted: String): Pick<ModelSpec>? = of(phone.models() + phone.videoModels(), wanted)

    fun song(phone: ComfyPhone, wanted: String): Pick<ComfySong>? = match(wanted, phone.songModels()) { listOf(it.name, it.label) + OFFICIAL_MODELS[it.name].orEmpty() }

    /** ⭐ A music model that is one file, as Load Checkpoint takes one; the others are Load Diffusion Model's ([ComfySong.flash]). */
    fun songFile(phone: ComfyPhone, wanted: String): Pick<ComfySong>? = song(phone, wanted)?.takeIf { it.value.flash }

    private fun of(all: List<ModelSpec>, wanted: String) = match(wanted, all) { listOf(it.id, it.label) + OFFICIAL_MODELS[it.id].orEmpty() }

    fun lora(phone: ComfyPhone, wanted: String): Pick<String>? = match(wanted, phone.loras()) { listOf(it) }

    /** ⭐ `birefnet.safetensors` is ComfyUI's own template's: the phone's BiRefNet where it is there, and any network of that trade stands for another. */
    fun remover(phone: ComfyPhone, wanted: String): Pick<ComfyRemover>? = match(wanted, phone.removers()) { listOf(it.id, it.label) }
        ?: phone.removers().firstOrNull()?.takeIf { Regex("(?i)birefnet|rmbg|matt|background|rembg|u2net|isnet").containsMatchIn(wanted) }?.let { Pick(it, it.id, false) }

    fun upscaler(phone: ComfyPhone, wanted: String): Pick<ComfyUpscaler>? =
        match(wanted, phone.upscalers()) { listOf(it.id, it.label) + OFFICIAL_UPSCALERS[it.id].orEmpty() }

    /**
     * ⭐ The text encoder or VAE [wanted] names. The official repackaged names count for the phone's copy of the same network
     * (`qwen_3_4b.safetensors` is Klein 4B's and Z-Image's `llm.gguf`), by the file's own signature, never by where it lies.
     */
    fun part(phone: ComfyPhone, kind: PartKind, wanted: String): Pick<ComfyPart>? {
        val all = phone.parts(kind)
        match(wanted, all) { listOf(it.name) }?.let { return it }
        val sign = usual(kind, wanted) ?: return null
        fun with(s: String?) = all.firstOrNull { p -> p.unusable == null && p.files.any { it.sign == s } }?.let { Pick(it, it.name, false) }
        return with(sign) ?: with(ALSO[sign])
    }

    /** The network that [written] is the usual, published name of, as its signature; null for a name of its own. */
    fun usual(kind: PartKind, written: String): String? = (if (kind == PartKind.CLIP) OFFICIAL_CLIPS else OFFICIAL_VAES)[plain(written)]

    /** The kind of ControlNet a file name says, or null. */
    fun control(name: String): String? {
        val n = name.lowercase()
        return when {
            "canny" in n || "lineart" in n || "softedge" in n -> "canny".takeIf { "canny" in n }
            "depth" in n || "zoe" in n || "midas" in n -> "depth"
            "openpose" in n || "pose" in n || "dwpose" in n -> "openpose"
            else -> null
        }
    }

    // ---- the signatures of the networks the app's models are built on --------------------------------------------------

    /** ⚠ As [ComfyParts] writes them: the architecture, its blocks and its width for an encoder, the layout and latent channels for a VAE. */
    const val QWEN3_4B = "qwen3 36x2560"
    const val QWEN3_8B = "qwen3 36x4096"
    const val QWEN3_06B = "qwen3 28x1024"
    const val QWEN3VL_4B = "qwen3vl 36x2560"
    const val QWEN3VL_8B = "qwen3vl 36x4096"
    const val QWEN35_9B = "qwen35 32x4096"
    const val T5_XXL = "t5 24x4096"
    const val CLIP_L = "clip-l"
    const val VAE_FLUX1 = "ldm 16"
    const val VAE_FLUX2 = "ldm 32"
    const val VAE_WAN = "wan 16"
    /** ⚠ These the app says itself: the header of a video or music model's part does not tell it from another's ([ComfyParts]). */
    const val UMT5 = "umt5 24x4096"
    const val TAE_WAN21 = "wan 2.1 small"
    const val TAE_WAN22 = "wan 2.2 small"
    const val H3_VAE = "minimax h3 video"
    const val H3_SOUND = "minimax h3 audio"
    const val ACE_CLIP = "ace-step 1.5 text encoder"
    const val ACE_PLANNER = "ace-step 1.5 planner"
    const val ACE_VAE = "ace-step 1.5 audio"

    /** The small decoder the phone has where ComfyUI has the whole of it. */
    private val ALSO = mapOf(VAE_WAN to TAE_WAN21)

    private fun names(vararg v: Pair<String, String>) = v.associate { plain(it.first) to it.second }

    private val OFFICIAL_CLIPS = names(
        "qwen_3_4b.safetensors" to QWEN3_4B, "qwen_3_8b.safetensors" to QWEN3_8B,
        "qwen_3_06b_base.safetensors" to QWEN3_06B, "qwen_3_0.6b.safetensors" to QWEN3_06B,
        "qwen3vl_4b.safetensors" to QWEN3VL_4B, "qwen_3_vl_4b.safetensors" to QWEN3VL_4B,
        "qwen3vl_8b.safetensors" to QWEN3VL_8B, "qwen_3_vl_8b.safetensors" to QWEN3VL_8B,
        "qwen3.5_9b.safetensors" to QWEN35_9B, "qwen_3.5_9b.safetensors" to QWEN35_9B,
        // ⭐ MiniMax H3 Image reads its prompt through a 4B encoder here ([Family.H3IMAGE]), where ComfyUI has the 32B one.
        "qwen3vl_32b_minimax_h3.safetensors" to QWEN3VL_4B,
        "t5xxl.safetensors" to T5_XXL, "t5-v1_1-xxl-encoder.gguf" to T5_XXL, "clip_l.safetensors" to CLIP_L,
        "umt5_xxl.safetensors" to UMT5, "umt5-xxl-encoder.gguf" to UMT5, "umt5-xxl-enc.safetensors" to UMT5,
        "qwen_0.6b_ace15.safetensors" to ACE_CLIP, "qwen_1.7b_ace15.safetensors" to ACE_PLANNER, "qwen_4b_ace15.safetensors" to ACE_PLANNER,
    )

    private val OFFICIAL_VAES = names(
        "ae.safetensors" to VAE_FLUX1, "flux1-ae.safetensors" to VAE_FLUX1, "flux_ae.safetensors" to VAE_FLUX1, "z_image_vae.safetensors" to VAE_FLUX1,
        "flux2-vae.safetensors" to VAE_FLUX2, "flux2-vae_small.safetensors" to VAE_FLUX2, "flux2_ae.safetensors" to VAE_FLUX2, "full_encoder_small_decoder.safetensors" to VAE_FLUX2,
        "qwen_image_vae.safetensors" to VAE_WAN, "wan_2.1_vae.safetensors" to VAE_WAN,
        "wan2.2_vae.safetensors" to TAE_WAN22, "taew2_2.safetensors" to TAE_WAN22, "taew2_1.safetensors" to TAE_WAN21,
        "minimax_h3_video_vae.safetensors" to H3_VAE, "minimax_h3_audio_vae.safetensors" to H3_SOUND, "ace_1.5_vae.safetensors" to ACE_VAE,
    )

    private val OFFICIAL_UPSCALERS = mapOf(
        "upscaler_ultrasharp" to listOf("4x-UltraSharp.pth"),
        "upscaler_realistic" to listOf("4x-UltraSharpV2_Lite.pth"),
        "upscaler_remacri" to listOf("4x_foolhardy_Remacri.pth", "4x-Remacri.pth", "remacri_original.pt"),
        "upscaler_anime" to listOf("RealESRGAN_x4plus_anime_6B.pth"),
    )

    /** ⭐ The names the same checkpoints go by where they are published, when [plain] alone does not bring them together. */
    private val OFFICIAL_MODELS = mapOf(
        "flux2_klein_4b" to listOf("flux-2-klein-4b", "flux2-klein-distilled-4b"),
        "flux2_klein_9b" to listOf("flux-2-klein-9b"),
        "z_image_turbo" to listOf("z_image_turbo_bf16", "z-image-turbo"),
        "krea2_turbo" to listOf("krea2_turbo", "krea-2-turbo"),
        "flux1_dev" to listOf("flux1-dev", "flux_dev", "flux1-dev-fp8"),
        "flux3_klein" to listOf("flux3_image_klein_distilled", "flux-3-image-klein"),
        "anima_turbo_1_1" to listOf("anima-turbo-v1.1"),
        "anima_turbo_1_2b" to listOf("anima-turbo-v1.2b"),
        "qwen_image_2_1" to listOf("qwen_image_2.1"),
        "qwen_image_2_1_turbo" to listOf("qwen_image_2.1_turbo"),
        "minimax_h3_image" to listOf("minimax_h3_image"),
        "ideogram_4_turbo" to listOf("ideogram_4"),
        "fibo2_edit_turbo" to listOf("fibo2_edit_turbo"),
        "wan22_ti2v_turbo" to listOf("wan2.2_ti2v_5B", "wan2.2_ti2v_5b_turbo"),
        "wan22_fun5b_control" to listOf("wan2.2_fun_control_5B"),
        // ⭐ Two files in ComfyUI, its high noise expert and its low noise one: one model here, whichever is named.
        "wan22_i2v_a14b" to listOf("wan2.2_i2v_high_noise_14B", "wan2.2_i2v_low_noise_14B"),
        "minimax_h3_fast" to listOf("minimax_h3_fl2va"),
        "minimax_h3_ref" to listOf("minimax_h3_ref2va"),
        "acestep15_turbo" to listOf("acestep_v1.5_turbo"),
        "acestep15_xl_turbo" to listOf("acestep_v1.5_xl_turbo"),
    )
}

/**
 * ⭐⭐ ComfyUI's samplers and schedules as the engine's `scheduler` values ([ModelCatalog.schedulersFor]).
 *
 * | here | |
 * |---|---|
 * | the same method | taken, no word |
 * | a schedule the model's engine has no twin of (SD: `simple`, `beta`, `sgm_uniform`) | its normal one, and a note |
 * | a method the engine does not have | refused, naming the ones it has |
 */
internal object ComfySamplers {

    /** ComfyUI's order and names, only those the engine can run for some family. */
    private val SD = linkedMapOf(
        "euler" to "euler", "euler_ancestral" to "euler_a", "dpmpp_sde" to "dpmpp_sde", "dpmpp_sde_gpu" to "dpmpp_sde",
        "dpmpp_2m" to "dpm", "dpmpp_2m_sde" to "dpm_sde", "dpmpp_2m_sde_gpu" to "dpm_sde",
        "dpmpp_3m_sde" to "dpm3_sde", "dpmpp_3m_sde_gpu" to "dpm3_sde", "lcm" to "lcm", "ddim" to "euler",
    )
    private val DIT = linkedMapOf(
        "euler" to "euler", "euler_ancestral" to "euler_a", "heun" to "heun",
        "dpmpp_2m" to "dpm++2m", "dpmpp_2m_sde" to "dpm++2m_sde", "dpmpp_2m_sde_gpu" to "dpm++2m_sde",
        "lcm" to "lcm", "ipndm" to "ipndm", "res_multistep" to "res_multistep", "er_sde" to "er_sde", "ddim" to "euler",
    )
    private val SCHEDULES = linkedMapOf(
        "simple" to "_simple", "sgm_uniform" to "_sgm_uniform", "karras" to "_karras", "exponential" to "_exponential",
        "beta" to "_beta", "normal" to "", "linear_quadratic" to "_linear_quadratic",
        // ⭐ Not ComfyUI's own, but in many shared workflows (a custom pack adds them to KSampler's list), and the DiT engine has both.
        "beta57" to "_beta57", "bong_tangent" to "_bong_tangent",
    )

    /** The near one, for the sentence of a refusal. */
    private val NEAR = mapOf(
        "euler_cfg_pp" to "euler", "euler_ancestral_cfg_pp" to "euler_ancestral", "heunpp2" to "heun", "dpm_2" to "heun",
        "dpm_2_ancestral" to "euler_ancestral", "lms" to "dpmpp_2m", "dpm_fast" to "dpmpp_2m", "dpm_adaptive" to "dpmpp_2m",
        "dpmpp_2s_ancestral" to "euler_ancestral", "dpmpp_2m_cfg_pp" to "dpmpp_2m", "ddpm" to "euler_ancestral", "deis" to "dpmpp_2m",
        "ipndm_v" to "ipndm", "res_multistep_ancestral" to "res_multistep", "uni_pc" to "dpmpp_2m", "uni_pc_bh2" to "dpmpp_2m",
        "gradient_estimation" to "euler", "heun" to "dpmpp_2m", "ipndm" to "dpmpp_2m", "res_multistep" to "dpmpp_2m", "er_sde" to "dpmpp_2m_sde",
        "dpmpp_sde" to "dpmpp_2m_sde", "dpmpp_3m_sde" to "dpmpp_2m_sde",
    )

    private fun table(f: Family) = when {
        f == Family.ANIMA -> SD.filterKeys { it == "euler" || it == "euler_ancestral" }
        f.dit -> DIT
        else -> SD
    }

    /** ⭐ The sampler names that work with [f]: `ModelCatalog` is asked, so a family with fewer lists fewer. */
    fun samplers(f: Family): List<String> {
        val bases = ModelCatalog.schedulersFor(f).toSet()
        return table(f).filterValues { it in bases }.keys.toList()
    }

    fun samplers(families: Collection<Family>): List<String> {
        val all = families.flatMap { samplers(it) }.toSet()
        return (SD.keys + DIT.keys).distinct().filter { it in all }
    }

    /** ⭐ What a workflow says for a video model's own sampler: nothing to tell it then ([ComfyClips]). */
    fun ofClip(spec: ModelSpec): Set<String> = ComfyClips.profile(spec).let { p -> if (p.sound) setOf(p.sampler, "res_multistep") else setOf(p.sampler) }

    /** The samplers a video or music workflow is written with, for the lists of a phone that has such a model. */
    val CLIPS = listOf("euler", "lcm", "res_multistep", "uni_pc")

    /** ⭐ …and the two of ACE-Music V1 Flash, its own first. */
    val FLASH = listOf("ab3", "euler")

    val SCHEDULERS: List<String> = SCHEDULES.keys.toList() + "ddim_uniform"

    fun near(sampler: String, f: Family): String {
        val has = samplers(f)
        var s = sampler
        repeat(4) { if (s in has) return s; s = NEAR[s] ?: return has.firstOrNull() ?: "euler" }
        return if (s in has) s else has.firstOrNull() ?: "euler"
    }

    /** ⭐ What KSampler is set to for [spec]'s own sampler: sampler_name to scheduler, ComfyUI's names. */
    fun ofModel(spec: ModelSpec): Pair<String, String> {
        val (base, sfx) = ModelCatalog.splitScheduler(spec.scheduler)
        val sampler = table(spec.family).entries.firstOrNull { it.value == base }?.key ?: near("euler", spec.family)
        // ⭐ "simple" where the model names none, as the ready-made flows have it; "normal" where its engine has no such schedule.
        val schedule = SCHEDULES.entries.firstOrNull { it.value == sfx && sfx.isNotEmpty() }?.key
            ?: if (choose(spec.family, sampler, "simple")?.note == null) "simple" else "normal"
        return sampler to schedule
    }

    /** The engine's value for a sampler and schedule, with what to tell the caller. Null: this family has no such sampler. */
    class Choice(val scheduler: String, val note: String?)

    fun choose(f: Family, sampler: String, schedule: String): Choice? {
        val base = table(f)[sampler] ?: return null
        val values = ModelCatalog.schedulersFor(f)
        if (base !in values) return null
        val notes = ArrayList<String>()
        if (sampler == "ddim") notes += "ddim is run as euler, which takes the same steps"
        if (base == "lcm" && !f.dit && schedule == "sgm_uniform" && ModelCatalog.LCM_TRAILING in values) return Choice(ModelCatalog.LCM_TRAILING, null)
        val sfx = SCHEDULES[schedule]
        val joined = sfx?.let { ModelCatalog.joinScheduler(base, it) }
        if (joined != null && joined in values && (sfx.isEmpty() || joined != base)) return Choice(joined, notes.joinToString("; ").ifEmpty { null })
        // ⚠ LCM has its own steps in both engines, so no schedule is lost by it.
        if (base != "lcm" && !(schedule == "simple" && f == Family.ANIMA)) {
            notes += "this model's engine has no \"$schedule\" schedule: its normal one is used" +
                (if (ModelCatalog.joinScheduler(base, "_karras") in values) " (karras and exponential exist)" else "")
        }
        return Choice(base, notes.joinToString("; ").ifEmpty { null })
    }
}
