package com.abrah.nightmare.api.comfy

import android.content.Context
import com.abrah.nightmare.CustomModels
import com.abrah.nightmare.Family
import com.abrah.nightmare.GgufHeader
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.ModelSpec
import com.abrah.nightmare.music.MusicModel
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap

/**
 * ⭐⭐⭐ Text encoders and VAEs as files of their own: what the phone has, what each one IS, and which a model reads.
 *
 * The engine is launched with a model FOLDER and opens fixed names in it (`llm.gguf`, `vae.safetensors`, `vae_decoder.bin`…). So a
 * part is swapped by launching from a folder of links in which those names point elsewhere ([com.abrah.nightmare.SharedFiles.launchDir],
 * `ContextKey.parts`), and nothing in the model's own folder changes.
 *
 * ⚠⚠ A wrong part does not fail: it renders noise, or ends the engine. So a file only takes the place of one with the same [sign],
 * read from the file itself (architecture, blocks and width of an encoder; layout and latent channels of a VAE), never from its name.
 *
 * ⭐ Loose files go in two folders beside the models, `_text_encoders` (.gguf, or CLIP-L's .safetensors) and `_vae` (.safetensors), as `_loras` does.
 */
internal object ComfyParts {
    const val CLIP_DIR = "_text_encoders"
    const val VAE_DIR = "_vae"
    private const val LLM = "llm.gguf"
    private const val VAE = "vae.safetensors"

    /** The names an SD 1.5 or SDXL folder holds its parts under; a model has some of each. */
    private val SD_CLIP = listOf(
        "clip.bin", "clip.mnn", "clip.mnn.weight", "clip_v2.mnn", "clip_v2.mnn.weight", "pos_emb.bin", "token_emb.bin",
        "clip_2.bin", "clip_2.mnn", "clip_2.mnn.weight", "pos_emb_2.bin", "token_emb_2.bin",
    )
    private val SD_VAE = listOf("vae_decoder.bin", "vae_decoder.mnn", "vae_encoder.bin", "vae_encoder.mnn", "vae.bin")

    /** ⭐ [kind] of [spec], file by file, or null when it has none of its own (Iris renders pixels) or its files are not there. */
    fun of(ctx: Context, spec: ModelSpec, kind: PartKind): ComfyPart? {
        val dir = spec.dir(ctx)
        fun find(name: String): File? = spec.partFile(dir, name)
            ?: File(File(dir.parentFile, CustomModels.DIT_SHARED), name).takeIf { it.isFile && name !in spec.readsFromParts }
        val files = if (ComfyClips.isVideo(spec)) {
            slots(spec, kind).mapNotNull { (slot, sign) -> find(slot)?.let { PartFile(slot, it.absolutePath, sign ?: sign(it)) } }
        } else if (spec.isDit) {
            (if (kind == PartKind.VAE) listOf(VAE) else listOf(ModelCatalog.FLUX1_CLIP_L.takeIf { spec.family == Family.FLUX1 }, LLM)).filterNotNull()
                .mapNotNull { slot -> find(slot)?.let { PartFile(slot, it.absolutePath, sign(it)) } }
        } else {
            (if (kind == PartKind.VAE) SD_VAE else SD_CLIP).mapNotNull { n -> File(dir, n).takeIf { it.isFile } }
                .map { PartFile(it.name, it.absolutePath, "${spec.family.label} ${it.name}") }
        }
        if (files.isEmpty()) return null
        val name = when {
            !spec.isDit -> spec.id + (if (kind == PartKind.VAE) "/vae" else "/clip")
            files.size == 1 -> name(spec, files.single())
            else -> files.joinToString("+") { name(spec, it) }
        }
        return ComfyPart(name, kind, files, files.joinToString(" + ") { it.sign })
    }

    /** ⭐ The files a video model keeps its parts in, with what each is; null: its header says it. ⚠ Wan's umT5 reads as FLUX.1's T5 there. */
    private fun slots(spec: ModelSpec, kind: PartKind): List<Pair<String, String?>> = when {
        kind == PartKind.CLIP -> if (ComfyClips.profile(spec).sound) listOf(LLM to null) else listOf("umt5.gguf" to ComfyNames.UMT5)
        ComfyClips.profile(spec).sound -> listOf("vae.gguf" to ComfyNames.H3_VAE, "audio_vae.safetensors" to ComfyNames.H3_SOUND)
        spec.id == ModelCatalog.WAN22.id || spec.id == ModelCatalog.WAN22_FUN.id -> listOf("tae.safetensors" to ComfyNames.TAE_WAN22)
        else -> listOf("tae.safetensors" to ComfyNames.TAE_WAN21)
    }

    /** ⭐ What the music models read ([com.abrah.nightmare.music.MusicModel]): the text encoder and the planner, or the VAE. */
    fun song(ctx: Context, kind: PartKind): ComfyPart? {
        val files = (if (kind == PartKind.CLIP) listOf(MusicModel.ENCODER to ComfyNames.ACE_CLIP, MusicModel.PLANNER to ComfyNames.ACE_PLANNER) else listOf(MusicModel.VAE to ComfyNames.ACE_VAE))
            .map { (name, sign) -> PartFile(name, File(MusicModel.dir(ctx), name).absolutePath, sign) }.filter { File(it.path).isFile }
        return if (files.isEmpty()) null else ComfyPart(files.joinToString("+") { it.slot }, kind, files, files.joinToString(" + ") { it.sign })
    }

    /** Each file of [p] as an entry of the lists. */
    fun apart(p: ComfyPart): List<ComfyPart> = p.files.map { ComfyPart(it.slot, p.kind, listOf(it), it.sign) }

    /** ⭐ Every one on the phone, as the loaders list them: one entry a file, however many models read it. */
    fun all(ctx: Context, models: List<ModelSpec>, kind: PartKind): List<ComfyPart> {
        val out = LinkedHashMap<String, ComfyPart>()
        val seen = HashSet<String>()
        fun add(name: String, files: List<PartFile>, owner: String?, why: String? = null) {
            if (!files.all { seen.add(File(it.path).let { f -> runCatching { f.canonicalPath }.getOrDefault(f.path) }) }) return
            val there = out[name]
            // ⚠ Klein 4B's and Z-Image's encoder is the same file twice: one entry. Another size is another file.
            if (there != null && there.files.map { File(it.path).length() } == files.map { File(it.path).length() }) return
            val as_ = if (there == null) name else "${owner ?: "file"}/$name"
            out[as_] = ComfyPart(as_, kind, files, files.joinToString(" + ") { it.sign }, why)
        }
        // ⭐ The files of their own first: an SD model's parts are of use to its own family alone.
        for (s in models.sortedByDescending { it.isDit }) {
            val p = of(ctx, s, kind) ?: continue
            if (s.isDit) for (f in p.files) add(name(s, f), listOf(f), s.id, if (kind == PartKind.CLIP && f.sign != ComfyNames.UMT5) unusable(File(f.path)) else null)
            else add(p.name, p.files, s.id)
        }
        val loose = File(ModelCatalog.root(ctx), if (kind == PartKind.VAE) VAE_DIR else CLIP_DIR)
        for (f in loose.listFiles().orEmpty().filter { it.isFile && it.extension.lowercase() in setOf("gguf", "safetensors") }.sortedBy { it.name.lowercase() }) {
            val sign = sign(f)
            val slot = if (kind == PartKind.VAE) VAE else if (sign == ComfyNames.CLIP_L) ModelCatalog.FLUX1_CLIP_L else LLM
            add(f.name, listOf(PartFile(slot, f.absolutePath, sign)), null, if (kind == PartKind.CLIP) unusable(f) else null)
        }
        return out.values.toList()
    }

    /** ⭐ What a model's own file is called here: the name it was published under, or its network's usual one where that says nothing. */
    private fun name(spec: ModelSpec, f: PartFile): String {
        val file = File(f.path)
        val published = spec.active.firstOrNull { it.name == f.slot }?.takeIf { it.bytes == file.length() }?.url?.substringAfterLast('/')
        if (published != null && published != f.slot) return published
        val usual = USUAL[f.sign] ?: return "${spec.id}/${f.slot}"
        return usual + "." + file.extension
    }

    private val USUAL = mapOf(
        ComfyNames.QWEN3_4B to "qwen_3_4b", ComfyNames.QWEN3_8B to "qwen_3_8b", ComfyNames.QWEN3_06B to "qwen_3_06b_base",
        ComfyNames.QWEN3VL_4B to "qwen3vl_4b", ComfyNames.QWEN3VL_8B to "qwen3vl_8b", ComfyNames.QWEN35_9B to "qwen3.5_9b",
        ComfyNames.T5_XXL to "t5xxl", ComfyNames.CLIP_L to "clip_l",
        ComfyNames.VAE_FLUX1 to "ae", ComfyNames.VAE_FLUX2 to "flux2-vae", ComfyNames.VAE_WAN to "qwen_image_vae",
    )

    /** Why the engine cannot read [f] as a text encoder, or null. ⚠ `BackendProcess.start` refuses the same file, minutes later. */
    private fun unusable(f: File): String? {
        val sign = sign(f)
        if (sign == ComfyNames.CLIP_L) return null
        if (!isGguf(f)) return "${f.name} is not a GGUF: the phone's NPU reads text encoders as Q4_0 or Q8_0 GGUF files"
        if (sign == ComfyNames.T5_XXL) return null
        val bad = GgufHeader.unrunnableBlockTypes(f)
        return if (bad.isEmpty()) null else "${f.name} uses ${bad.sorted().joinToString()}, which the phone's NPU cannot run: use a Q4_0 or Q8_0 one"
    }

    // ---- what a file is ------------------------------------------------------------------------------------------------

    private val signs = ConcurrentHashMap<String, String>()

    /** ⭐ What [f] is, read from its header once for as long as the file is the same. */
    fun sign(f: File): String = signs.getOrPut("${f.path}:${f.length()}:${f.lastModified()}") { read(f) }

    private val alike = ConcurrentHashMap<String, Boolean>()

    /**
     * ⭐ Whether [a] and [b] are one file twice (Klein 4B and Z-Image each keep Qwen3-4B): the same length, and the same bytes at
     * [LOOKS] places. ⚠ The length alone is not enough: a finetune in the same format has the original's.
     */
    fun same(a: File, b: File): Boolean {
        if (a.path == b.path) return true
        if (a.length() != b.length()) return false
        return alike.getOrPut("${a.path}:${a.lastModified()}|${b.path}:${b.lastModified()}") {
            runCatching {
                a.canonicalPath == b.canonicalPath || RandomAccessFile(a, "r").use { x -> RandomAccessFile(b, "r").use { y ->
                    val p = ByteArray(LOOK_BYTES)
                    val q = ByteArray(LOOK_BYTES)
                    (0 until LOOKS).all { i ->
                        val at = (x.length() - LOOK_BYTES).coerceAtLeast(0) * i / (LOOKS - 1)
                        fun RandomAccessFile.fill(to: ByteArray) { seek(at); var n = 0; while (n < to.size) { val r = read(to, n, to.size - n); if (r < 0) break; n += r } }
                        x.fill(p); y.fill(q); p.contentEquals(q)
                    }
                } }
            }.getOrDefault(false)
        }
    }

    private const val LOOKS = 24
    private const val LOOK_BYTES = 1 shl 16

    private fun isGguf(f: File) = runCatching { f.inputStream().use { s -> ByteArray(4).also { s.read(it) } }.contentEquals("GGUF".toByteArray()) }.getOrDefault(false)

    internal fun read(f: File): String = runCatching { if (isGguf(f)) gguf(f) else safetensors(f) }.getOrNull() ?: "an unknown file"

    /** `<architecture> <blocks>x<width>`. ⚠ They come before the vocabulary, so the first part of the file has them. */
    private fun gguf(f: File): String {
        val head = RandomAccessFile(f, "r").use { r -> ByteArray(minOf(r.length(), 4L shl 20).toInt()).also { r.readFully(it) } }
        val b = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
        b.position(4 + 4 + 8)
        var arch: String? = null
        var blocks: Long? = null
        var width: Long? = null
        for (i in 0 until b.long) {
            val key = GgufHeader.readString(b)
            when (val type = b.int) {
                8 -> GgufHeader.readString(b).let { if (key == "general.architecture") arch = it }
                4, 5 -> (b.int.toLong() and 0xFFFFFFFFL).let { if (key.endsWith(".block_count")) blocks = it else if (key.endsWith(".embedding_length")) width = it }
                10, 11 -> b.long.let { if (key.endsWith(".block_count")) blocks = it else if (key.endsWith(".embedding_length")) width = it }
                else -> GgufHeader.skipValue(b, type)
            }
            if (arch != null && blocks != null && width != null) break
        }
        return "${arch!!.removeSuffix("encoder")} ${blocks!!}x${width!!}"
    }

    private fun safetensors(f: File): String? {
        val json = RandomAccessFile(f, "r").use { r ->
            val n = java.lang.Long.reverseBytes(r.readLong())
            if (n !in 2..(32L shl 20) || n > r.length() - 8) return null
            JSONObject(String(ByteArray(n.toInt()).also { r.readFully(it) }, Charsets.UTF_8))
        }
        fun shape(end: String): List<Long>? {
            val k = json.keys().asSequence().filter { it == end || it.endsWith(".$end") }.minByOrNull { it.length } ?: return null
            return json.getJSONObject(k).getJSONArray("shape").let { a -> (0 until a.length()).map { a.getLong(it) } }
        }
        // ⚠ The latent channels are what a VAE is for: a decoder with fewer channels of its own (FLUX.2's small one) reads the same latents.
        shape("decoder.conv_in.weight")?.let { return "ldm ${it[1]}" }
        shape("decoder.conv1.weight")?.let { return "wan ${it[1]}" }
        shape("text_model.embeddings.token_embedding.weight")?.let { return if (it[1] == 768L) ComfyNames.CLIP_L else "clip ${it[1]}" }
        shape("model.embed_tokens.weight")?.let { return "a safetensors language model of width ${it[1]}" }
        shape("encoder.block.0.layer.0.SelfAttention.q.weight")?.let { return "a safetensors t5 of width ${it[1]}" }
        return null
    }

    // ---- a swap as one string, for the launch's key ----------------------------------------------------------------------

    /** ⚠ Pure: slot to path as `ContextKey.parts` carries it; null for none. The order is the slots', so equal swaps are equal strings. */
    fun write(parts: Map<String, String>): String? = parts.toSortedMap().entries.joinToString("\n") { "${it.key}=${it.value}" }.ifEmpty { null }

    fun parse(s: String?): Map<String, File> =
        s.orEmpty().lines().filter { '=' in it }.associate { it.substringBefore('=') to File(it.substringAfter('=')) }
}
