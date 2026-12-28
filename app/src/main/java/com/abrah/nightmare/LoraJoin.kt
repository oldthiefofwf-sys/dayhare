package com.abrah.nightmare

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * ⭐⭐ Several DiT LoRAs written as ONE, so a render with more of them than the NPU's fast path takes still takes it.
 *
 * ⚠⚠ Why: the engine runs a layer and its LoRAs as one NPU operation (`dit/120`), and that operation holds at most
 * [FAST] LoRAs (`GGML_MUL_MAT_EX_MAX_LORA`), two on an fp8 file whose weights carry a scale (`dit/163`, `dit/176`). One
 * more and every layer goes back to separate products, each written out to memory and read back.
 *
 * ⭐ What it does is exact, not a merge of weights: a layer's change is `strength * alpha / rank * up * down`, and the sum
 * of two such products is one product of the downs stacked (rows) and the ups side by side (columns), each LoRA's own
 * factor folded into its ups. The rank is the sum of the ranks. Nothing is refitted and no rank is cut.
 *
 * ⚠ Only plain LoRAs: every tensor a 2-D down or up, or its alpha or scale. A LoKr, LoHa, DoRA, a middle matrix or a
 * convolution is left as its own file. ⚠ Only files that name the model's layers the same way ([sameNaming]): the engine
 * translates names, and two spellings of one layer in one file would leave it one of the two.
 *
 * ⚠ Written as `F16`: what the fast path reads, and what the engine makes of an `F32` LoRA anyway (`dit/132`).
 * ⚠ The strengths are in the file, so another strength writes another file; the plan therefore joins as FEW LoRAs as it
 * can ([plan]). In the app's cache, never in `_loras`: nothing lists it, and Android may clear it.
 */
object LoraJoin {

    /** ⭐ The most LoRAs one layer can have and stay on the NPU's fast path. */
    const val FAST = 3

    /** ⚠ On a weight with its own scale, the attention's one operation takes one fewer. */
    const val FAST_SCALED = 2

    /** ⚠ The NPU operation refuses a LoRA of a higher rank than this. */
    const val MAX_RANK = 1024

    /** The folder in the app's cache. */
    const val DIR = "lora-joined"

    /**
     * ⭐ Whether [spec] renders on the NPU operation this is for: a v75 to v81 chip whose HMX works, not the GPU, not the
     * 8 Gen 1 runner.
     */
    fun onFastPath(spec: ModelSpec, caps: DeviceProbe.Caps): Boolean = spec.isDit && caps.qualcomm && caps.arch in 75..81 &&
        !caps.ditNoHmx && !BackendProcess.launchedHexAnima && !DitGpu.runs(spec, caps)

    /** ⭐ How many LoRAs a layer of [dit] can have on the fast path: [FAST], or [FAST_SCALED] on an fp8 file with a scale per weight. */
    fun limitFor(dit: File?): Int {
        if (dit == null || !dit.name.endsWith(".safetensors")) return FAST
        val (_, header) = LoraClean.readHeader(dit) ?: return FAST
        return if (header.keys().asSequence().any { it.endsWith(".scale_weight") || it.endsWith(".weight_scale") }) FAST_SCALED else FAST
    }

    /** What a joined file is called before its hash: [label] cuts there. */
    private const val MARK = ".joined-"

    /** ⚠ The one an earlier render may still have loaded, and this one's. */
    private const val KEEP = 2

    /** ⚠ Bumped when the file written for the same LoRAs changes. */
    private const val VERSION = 1

    /** ⚠ Room left on the phone after the file is written. */
    private const val SPARE = 512L shl 20

    /** One tensor in a file: absolute place, `dtype` and shape. */
    internal class Slot(val dtype: String, val rows: Int, val cols: Int, val at: Long, val bytes: Long)

    /** One layer's LoRA; [factor] is what the engine multiplies it by at strength 1 (`.scale`, or alpha over rank). */
    internal class Layer(val down: Slot, val up: Slot, val factor: Double) {
        val rank get() = down.rows
        val inside get() = down.cols
        val outside get() = up.rows
    }

    /** A LoRA that can be joined. [patterns]: its layer names with the numbers taken out. [exact]: they are the model's own ([onModel]). */
    internal class Plain(val file: File, private val layers: Map<String, Layer>, val exact: Boolean = false) {
        val names: Set<String> get() = layers.keys
        val patterns: Set<String> = names.mapTo(HashSet()) { NUMBER.replace(it, "#") }

        fun rank(name: String) = layers[name]?.rank ?: 0
        fun shape(name: String) = layers[name]?.let { it.inside to it.outside }
        fun factor(name: String) = layers.getValue(name).factor
        fun down(r: RandomAccessFile, name: String) = floats(r, layers.getValue(name).down)
        fun up(r: RandomAccessFile, name: String) = floats(r, layers.getValue(name).up)

        /**
         * ⭐ With its layers under one prefix, when every one of them is a layer of the model by the model's own name ([modules]):
         * nothing is translated then, so two different names are two different layers. Itself when even one is not.
         */
        fun onModel(modules: Set<String>): Plain {
            val out = LinkedHashMap<String, Layer>()
            for ((name, layer) in layers) {
                val bare = STEMS.firstOrNull { name.startsWith(it) }?.let { name.removePrefix(it) } ?: return this
                if (bare !in modules || out.put(STEMS[0] + bare, layer) != null) return this
            }
            return Plain(file, out, exact = true)
        }
    }

    /** ⚠ The engine reads all three as the same place. */
    private val STEMS = listOf("diffusion_model.", "model.diffusion_model.", "transformer.")

    /** [file] read (header and alphas only), or null when it is another kind of LoRA. */
    internal fun plain(file: File): Plain? =
        runCatching { layersOf(file) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { Plain(file, it) }

    private val NUMBER = Regex("[0-9]+")
    private val DOWN = listOf(".lora_down.weight", ".lora_A.weight", ".lora_A.default.weight", ".lora.down.weight")
    private val UP = listOf(".lora_up.weight", ".lora_B.weight", ".lora_B.default.weight", ".lora.up.weight")

    private fun layersOf(file: File): Map<String, Layer>? {
        val (headerLen, header) = LoraClean.readHeader(file) ?: return null
        val downs = HashMap<String, Slot>()
        val ups = HashMap<String, Slot>()
        val alphas = HashMap<String, Slot>()
        val scales = HashMap<String, Slot>()
        val start = 8L + headerLen
        val end = file.length()
        for (key in header.keys()) {
            if (key == "__metadata__") continue
            val t = header.getJSONObject(key)
            val shape = t.getJSONArray("shape")
            val at = t.getJSONArray("data_offsets")
            val from = start + at.getLong(0)
            val bytes = at.getLong(1) - at.getLong(0)
            val dtype = t.getString("dtype")
            val width = WIDTH[dtype] ?: return null
            if (from < start || bytes < 0 || from + bytes > end) return null
            fun put(into: HashMap<String, Slot>, suffix: String, slot: Slot): Boolean = into.put(key.removeSuffix(suffix), slot) == null
            fun matrix(): Slot? {
                if (shape.length() != 2) return null
                val (r, c) = shape.getInt(0) to shape.getInt(1)
                return Slot(dtype, r, c, from, bytes).takeIf { r > 0 && c > 0 && r.toLong() * c * width == bytes }
            }
            fun scalar(): Slot? = Slot(dtype, 1, 1, from, bytes).takeIf { bytes == width.toLong() }
            val down = DOWN.firstOrNull { key.endsWith(it) }
            val up = UP.firstOrNull { key.endsWith(it) }
            // ⚠ Any other name is something this file format's plain LoRA does not have: the file stays whole.
            val fresh = when {
                down != null -> put(downs, down, matrix() ?: return null)
                up != null -> put(ups, up, matrix() ?: return null)
                key.endsWith(".alpha") -> put(alphas, ".alpha", scalar() ?: return null)
                key.endsWith(".scale") -> put(scales, ".scale", scalar() ?: return null)
                else -> return null
            }
            if (!fresh) return null
        }
        if (downs.keys != ups.keys) return null
        // ⚠ An alpha of no layer says the file holds something this did not understand.
        if (!downs.keys.containsAll(alphas.keys) || !downs.keys.containsAll(scales.keys)) return null
        return RandomAccessFile(file, "r").use { r ->
            downs.mapValues { (name, d) ->
                val u = ups.getValue(name)
                if (d.rows != u.cols) return null
                val factor = scales[name]?.let { floats(r, it)[0].toDouble() }
                    ?: alphas[name]?.let { floats(r, it)[0].toDouble() / d.rows } ?: 1.0
                if (!factor.isFinite()) return null
                Layer(d, u, factor)
            }
        }
    }

    /**
     * ⭐ Whether the layer names of [all] are one spelling: all of them the model's own names, or every file's kinds of layer
     * among those of the one that covers most. ⚠ `transformer_blocks.0.attn.to_q` beside `double_blocks.0.img_attn.qkv` are one
     * layer twice; so are the `q` and the `qkv` of a fused layer, which both count as the model's own ([LoraKohya.modulesFromTensors]).
     */
    private fun sameNaming(all: List<Plain>): Boolean {
        if (all.all { it.exact }) {
            val names = all.flatMapTo(HashSet()) { it.names }
            return names.none { n ->
                val leaf = n.substringAfterLast('.')
                "qkv" in leaf && listOf("q", "k", "v").any { n.dropLast(leaf.length) + leaf.replace("qkv", it) in names }
            }
        }
        val widest = all.maxBy { it.patterns.size }.patterns
        return all.all { widest.containsAll(it.patterns) }
    }

    /** Whether [all] can be one file: one spelling, the same layer the same size, and no rank past [MAX_RANK]. */
    internal fun fit(all: List<Plain>): Boolean = sameNaming(all) && all.flatMapTo(HashSet()) { it.names }.all { name ->
        all.mapNotNull { it.shape(name) }.distinct().size == 1 && all.sumOf { it.rank(name) } <= MAX_RANK
    }

    /**
     * ⭐ Which of [loras] to join so that no more than [slots] are left, or null when no such set fits. As few as do it,
     * and of those the smallest files: the rest keep their strength free to change without a new file.
     */
    internal fun plan(loras: List<Plain?>, slots: Int): List<Int>? {
        val take = loras.size - slots + 1
        if (slots < 1 || take < 2) return null
        val can = loras.indices.filter { loras[it] != null }
        // ⚠ Nobody stacks this many; the choice below grows fast.
        if (can.size > 12) return null
        return choose(can, take).filter { set -> fit(set.map { loras[it]!! }) }
            .minByOrNull { set -> set.sumOf { loras[it]!!.file.length() } }
    }

    private fun choose(from: List<Int>, n: Int): List<List<Int>> = when {
        n == 0 -> listOf(emptyList())
        from.size < n -> emptyList()
        else -> choose(from.drop(1), n - 1).map { listOf(from[0]) + it } + choose(from.drop(1), n)
    }

    /** ⭐ What a joined file holds, for a person: `ink+glow`. Any other name is given back as it is. */
    fun label(name: String): String = name.substringBefore(MARK)

    /**
     * ⭐ [loras] (file, strength) with enough of them joined that [slots] are left. [Joined.of] names what went into the one
     * file; empty when nothing was joined, and then [Joined.why] says why. [modules]: the model's own layer names
     * ([LoraKohya.modulesOf]). ⚠ Blocking, seconds for a new combination.
     */
    class Joined(val loras: List<Pair<String, Double>>, val of: List<String>, val why: String? = null, val made: Boolean = false)

    @Synchronized
    fun join(loras: List<Pair<String, Double>>, slots: Int, dir: File, modules: Set<String> = emptySet()): Joined {
        fun no(why: String) = Joined(loras, emptyList(), why)
        val read = loras.map { (path, _) -> plain(File(path))?.onModel(modules) }
        val set = plan(read, slots) ?: return no("some are not plain LoRAs, or name the model's layers another way")
        val parts = set.map { read[it]!! to loras[it].second }
        val out = File(dir, nameOf(parts))
        val made = !out.isFile
        if (made) {
            dir.mkdirs()
            dir.listFiles().orEmpty().filter { it.name.endsWith(PART) }.forEach { it.delete() }
            val needs = parts.sumOf { it.first.file.length() }
            if (dir.usableSpace < needs + SPARE) return no("there is no room for the joined file")
            try {
                write(parts, out)
            } catch (e: IOException) {
                return no(e.message ?: "the joined file could not be written")
            }
        }
        out.setLastModified(System.currentTimeMillis())
        dir.listFiles().orEmpty().filter { it.isFile && it != out }.sortedByDescending { it.lastModified() }.drop(KEEP - 1).forEach { it.delete() }
        val names = parts.map { it.first.file.nameWithoutExtension }
        return Joined(listOf(out.absolutePath to 1.0) + loras.filterIndexed { i, _ -> i !in set }, names, made = made)
    }

    private const val PART = ".part"

    /** ⚠ No blank in it: the engine's log is read up to one ([LoraPartial]). */
    private fun nameOf(parts: List<Pair<Plain, Double>>): String {
        val sha = java.security.MessageDigest.getInstance("SHA-1")
        sha.update("$VERSION".toByteArray())
        for ((p, w) in parts) sha.update("|${p.file.absolutePath}|${p.file.length()}|${p.file.lastModified()}|$w".toByteArray())
        val hash = sha.digest().take(6).joinToString("") { "%02x".format(it) }
        val label = parts.joinToString("+") { it.first.file.nameWithoutExtension.replace(Regex("[^\\p{L}\\p{N}_-]+"), "_").take(24) }
        return "$label$MARK$hash.safetensors"
    }

    /** ⭐ [parts] (LoRA, strength) as one LoRA at strength 1, in [out]. Throws [IOException] and leaves nothing when it cannot. */
    internal fun write(parts: List<Pair<Plain, Double>>, out: File) {
        val names = parts.flatMapTo(sortedSetOf()) { it.first.names }
        val header = JSONObject()
        var at = 0L
        fun slot(name: String, dtype: String, shape: JSONArray, bytes: Long) {
            header.put(name, JSONObject().put("dtype", dtype).put("shape", shape).put("data_offsets", JSONArray().put(at).put(at + bytes)))
            at += bytes
        }
        for (name in names) {
            val (inside, outside) = parts.firstNotNullOf { it.first.shape(name) }
            val rank = parts.sumOf { it.first.rank(name) }
            slot("$name.alpha", "F32", JSONArray(), 4)
            slot("$name.lora_down.weight", "F16", JSONArray().put(rank).put(inside), 2L * rank * inside)
            slot("$name.lora_up.weight", "F16", JSONArray().put(outside).put(rank), 2L * outside * rank)
        }
        var json = header.toString().toByteArray()
        val pad = (8 - json.size % 8) % 8
        if (pad > 0) json += ByteArray(pad) { ' '.code.toByte() }

        val part = File(out.parentFile, out.name + PART)
        val open = parts.map { RandomAccessFile(it.first.file, "r") }
        try {
            part.outputStream().buffered(1 shl 20).use { dst ->
                dst.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(json.size.toLong()).array())
                dst.write(json)
                for (name in names) {
                    val here = parts.indices.filter { parts[it].first.rank(name) > 0 }
                    val rank = here.sumOf { parts[it].first.rank(name) }
                    val outside = parts[here[0]].first.shape(name)!!.second
                    val own = here.map { parts[it].first.factor(name) * parts[it].second }
                    // ⚠ The largest factor stays outside, in the alpha: folded in, a small one would push the ups under what F16 holds.
                    val shared = own.maxOf { kotlin.math.abs(it) }
                    dst.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putFloat((shared * rank).toFloat()).array())
                    for (i in here) dst.write(halves(parts[i].first.down(open[i], name), name))
                    val row = ByteBuffer.allocate(2 * outside * rank).order(ByteOrder.LITTLE_ENDIAN)
                    var column = 0
                    here.forEachIndexed { k, i ->
                        val r = parts[i].first.rank(name)
                        val f = if (shared == 0.0) 1f else (own[k] / shared).toFloat()
                        val up = parts[i].first.up(open[i], name)
                        if (f != 1f) for (j in up.indices) up[j] *= f
                        for (o in 0 until outside) for (c in 0 until r) row.putShort(2 * (o * rank + column + c), half(up[o * r + c], name))
                        column += r
                    }
                    dst.write(row.array())
                }
            }
            if (!part.renameTo(out)) throw IOException("the joined file could not be put in place")
        } catch (e: Throwable) {
            part.delete()
            throw e
        } finally {
            open.forEach { runCatching { it.close() } }
        }
    }

    private val WIDTH = mapOf("F32" to 4, "F16" to 2, "BF16" to 2)
    private val HALVES by lazy { FloatArray(1 shl 16) { TemplateLora.halfToFloat(it.toShort()) } }

    private fun floats(r: RandomAccessFile, s: Slot): FloatArray {
        // ⚠ A layer of a real LoRA is a few MB; a table that says more is not believed with the app's memory.
        if (s.bytes > (256L shl 20)) throw IOException("a layer of the LoRA is too large")
        val raw = ByteArray(s.bytes.toInt())
        r.seek(s.at)
        r.readFully(raw)
        val b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        return when (s.dtype) {
            "F32" -> FloatArray(raw.size / 4).also { b.asFloatBuffer().get(it) }
            "F16" -> { val h = b.asShortBuffer(); FloatArray(raw.size / 2) { HALVES[h.get(it).toInt() and 0xFFFF] } }
            else -> { val h = b.asShortBuffer(); FloatArray(raw.size / 2) { Float.fromBits((h.get(it).toInt() and 0xFFFF) shl 16) } }
        }
    }

    private fun halves(v: FloatArray, name: String): ByteArray {
        val b = ByteBuffer.allocate(v.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in v.indices) b.putShort(2 * i, half(v[i], name))
        return b.array()
    }

    /** ⭐ [v] as `F16`, to the nearest (ties to even). ⚠ One it cannot hold (an infinity, a NaN, past 65504) stops the join. */
    internal fun half(v: Float, name: String = ""): Short {
        val bits = v.toRawBits()
        val sign = (bits ushr 16) and 0x8000
        val a = bits and 0x7FFFFFFF
        // 65520 and up rounds to infinity.
        if (a >= 0x477FF000) throw IOException("$name holds a value F16 cannot")
        if (a < 0x38800000) {
            // Under 2^-14: a multiple of 2^-24. ⚠ Adding 0.5 lets the float's own rounding do it: 0.5's last bit is 2^-24.
            return (sign or ((Float.fromBits(a) + 0.5f).toRawBits() - 0x3F000000)).toShort()
        }
        val r = a - 0x38000000
        return (sign or ((r + 0xFFF + ((r ushr 13) and 1)) ushr 13)).toShort()
    }
}
