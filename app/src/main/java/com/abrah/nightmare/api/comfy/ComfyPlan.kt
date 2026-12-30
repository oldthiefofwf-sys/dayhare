package com.abrah.nightmare.api.comfy

import org.json.JSONArray
import org.json.JSONObject

/** ⭐ Something wrong with a workflow, found before anything ran. [instead] is what to write in its place. */
class Problem(
    val node: String?, val cls: String?, val type: String, val message: String, val details: String,
    val input: String? = null, val instead: String? = null, val extra: Map<String, Any?> = emptyMap(),
)

/** ⭐ A setting that ran differently from how it was written, or not at all. */
class Note(val node: String, val cls: String, val input: String?, val text: String) {
    fun json(): JSONObject = JSONObject().put("node", node).put("class_type", cls).put("text", text).apply { if (input != null) put("input", input) }
}

/** The workflow is refused: [ComfyApi] answers 400 with it. */
class Refused(val type: String, message: String, val problems: List<Problem>) : Exception(message)

/** One input of a node, as `/object_info` lists it. */
class In(
    val name: String,
    /** ComfyUI's type name; `COMBO` for a list ([options]), `*` for anything, `IMAGE,MASK` for either. */
    val type: String,
    val required: Boolean = true,
    val default: Any? = null,
    val min: Double? = null, val max: Double? = null, val step: Double? = null,
    /** ⭐ What ComfyUI takes, where [min] and [max] are this phone's narrower range: a value between the two is brought to it with a note, never refused. */
    val takes: ClosedFloatingPointRange<Double>? = null,
    val multiline: Boolean = false,
    val tip: String? = null,
    /** The choices of a list, as they are on this phone now. */
    val options: ((ComfyPhone) -> List<String>)? = null,
    /** …or a list that is only shown, not checked: the pictures there are, where a name may also say its folder. */
    val shown: ((ComfyFiles) -> List<String>)? = null,
    /** ⭐ What a name that is not in [options] may still stand for: the listed name, or null. */
    val resolve: ((ComfyPhone, String) -> ComfyNames.Pick<*>?)? = null,
    /** A name that ComfyUI has and this phone's engine has not: what to use instead of it. */
    val near: ((ComfyPhone, String) -> String?)? = null,
    /** Read only when asked for: the branch of a switch that is not taken is never planned. */
    val lazy: Boolean = false,
    /** ⭐ Any number of these: `images.image0`, `images.image1`… */
    val grow: Grow? = null,
    /** ⭐ The inputs that come with each choice of a list, under `name.` ([dyn] by choice). */
    val dyn: Map<String, List<In>>? = null,
    /** ⭐ Takes what belongs to a clip or a song too ([Moving]). */
    val clips: Boolean = false,
    /** ⭐ ComfyUI has it and the phone's engine does not read it: no row on the canvas while it is as ComfyUI leaves it, and a note where it is not ([PlanNode.idle]). */
    val idle: Boolean = false,
    /** ⭐ A value that is there to be wired: its port is always on the canvas. */
    val port: Boolean = false,
) {
    class Grow(val prefix: String? = null, val names: List<String>? = null, val min: Int = 0, val max: Int = 100, val optional: Boolean = false)

    val literal: Boolean get() = type in setOf("INT", "FLOAT", "STRING", "BOOLEAN", "COMBO")
}

/** One node type: what `/object_info` says of it, and what it comes to. */
class NodeDef(
    val cls: String, val title: String, val category: String,
    val inputs: List<In>, val outputs: List<Pair<String, String>>,
    /** Ends a workflow: saves or shows. */
    val output: Boolean = false,
    /** What differs from ComfyUI's own, for the agent that reads `/object_info`. */
    val about: String = "",
    val plan: PlanNode.() -> List<Any?>,
)

/** What an output node leaves: the `outputs` entry of the history. */
class Saved(val ui: JSONObject)

/** ⭐ A node planned: its values, and its own turn when the workflow runs. */
class Planned(val id: String, val cls: String, val outs: List<Any?>, val run: ((Exec) -> Saved?)?)

/** The whole workflow planned: [nodes] in the order they run. */
class Plan(val nodes: List<Planned>, val notes: List<Note>, val outputs: List<String>)

private class NodeError(val problem: Problem) : Exception()

/** ⭐ One node while it is planned: its inputs, read and checked, and where its complaints go. */
class PlanNode internal constructor(val planner: Planner, val id: String, val def: NodeDef, private val inputs: JSONObject) {
    internal var run: ((Exec) -> Saved?)? = null

    /** What this node does on its turn, when it does more than hand on a value. */
    fun onRun(f: (Exec) -> Saved?) { run = f }

    fun note(text: String, input: String? = null) = planner.note(id, def.cls, input, text)

    fun fail(input: String?, why: String, instead: String? = null, type: String = "custom_validation_failed", extra: Map<String, Any?> = emptyMap()): Nothing =
        throw NodeError(Problem(id, def.cls, type, why, why, input, instead, extra))

    /** ⭐ One [note] for every setting the engine does not read that was set to something of its own ([In.idle]), each followed by [why]. */
    fun idle(why: String) {
        // ⚠ A choice that only brings settings of its own is told by those, not by itself.
        val set = def.inputs.flatMap { i -> if (i.dyn.isNullOrEmpty()) listOf(i.name to i) else i.dyn[str(i.name)].orEmpty().map { "${i.name}.${it.name}" to it } }
            .filter { (name, i) -> i.idle && !i.port && has(name) && any(name) != i.default }.map { it.first }
        if (set.isNotEmpty()) note("${set.joinToString()}: $why", set.first())
    }

    private val values = HashMap<String, Any?>()

    private fun spec(name: String): In = def.inputs.firstOrNull { it.name == name }
        // ⚠ Those of the choice first: one name can have another list with another choice (the quality of an mp3 and of an opus).
        ?: def.inputs.firstNotNullOfOrNull { i ->
            i.dyn?.takeIf { name.startsWith(i.name + ".") }?.let { d -> (d[str(i.name)].orEmpty() + d.values.flatten()).firstOrNull { "${i.name}.${it.name}" == name } }
        }
        ?: error("${def.cls} has no input $name")

    fun has(name: String): Boolean = inputs.has(name) && !inputs.isNull(name)

    /** The value of input [name]: its link followed, or its literal checked. Null when an optional one is not there. */
    fun any(name: String): Any? = values.getOrPut(name) { planner.read(this, inputs, spec(name), name) }

    fun int(name: String): Int = long(name).coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
    fun long(name: String): Long = when (val v = any(name)) { is Long -> v; is Double -> v.toLong(); is Boolean -> if (v) 1 else 0; else -> error("$name is not a number") }
    fun float(name: String): Double = when (val v = any(name)) { is Double -> v; is Long -> v.toDouble(); else -> error("$name is not a number") }
    fun str(name: String): String = any(name)?.toString().orEmpty()
    fun bool(name: String): Boolean = when (val v = any(name)) { is Boolean -> v; is Long -> v != 0L; is Double -> v != 0.0; is String -> v.isNotEmpty(); else -> false }
    fun image(name: String) = any(name) as ImageV
    fun imageOrNull(name: String) = any(name) as? ImageV
    fun mask(name: String) = any(name) as MaskV
    fun maskOrNull(name: String) = any(name) as? MaskV
    fun model(name: String = "model") = any(name) as ModelV
    fun clip(name: String = "clip") = any(name) as ClipV
    fun vae(name: String = "vae") = any(name) as VaeV
    fun vaeOrNull(name: String = "vae") = any(name) as? VaeV
    fun cond(name: String) = any(name) as CondV
    fun condOrNull(name: String) = any(name) as? CondV
    fun latent(name: String) = any(name) as LatentV

    /** The values of a [In.grow] input, in their order. */
    fun many(name: String): List<Any?> {
        val i = spec(name)
        return planner.grown(inputs, i).map { key -> values.getOrPut(key) { planner.read(this, inputs, In(key, i.type, required = false), key) } }.filterNotNull()
    }

    /** What the workflow wrote for [name], before it was matched to a name here. */
    fun written(name: String): String = inputs.opt(name)?.toString().orEmpty()

    /** Whether the workflow gave [name], rather than its default standing in. */
    fun given(name: String) = has(name)
}

/**
 * ⭐⭐⭐ **A workflow in ComfyUI's API format, checked and planned as a whole before anything runs.**
 *
 * Every node an output needs is looked up, its links and values checked the way ComfyUI checks them, and then asked what it comes to
 * on this phone ([NodeDef.plan]). ⚠ ALL of what is wrong is collected, so a caller mends it in one go and not one 400 at a time; and
 * nothing is passed over in silence: an unknown node is a refusal, a setting with no equal is a [Note].
 */
class Planner(val phone: ComfyPhone, private val defs: Map<String, NodeDef>, private val prompt: JSONObject) {
    private val problems = ArrayList<Problem>()
    private val notes = LinkedHashMap<String, Note>()
    private val done = LinkedHashMap<String, Planned?>()
    private val open = LinkedHashSet<String>()

    /** What reads the files a workflow names; set by whoever keeps them. */
    var files: ComfyFiles? = null

    fun note(node: String, cls: String, input: String?, text: String) { notes["$node|$text"] = Note(node, cls, input, text) }

    /** …about [node], from another's planning. */
    fun noteAt(node: String, text: String, input: String?) = note(node, prompt.optJSONObject(node)?.optString("class_type").orEmpty(), input, text)

    fun failAt(node: String, why: String, instead: String?, type: String = "custom_validation_failed", extra: Map<String, Any?> = emptyMap()): Nothing =
        throw NodeError(Problem(node, prompt.optJSONObject(node)?.optString("class_type"), type, why, why, null, instead, extra))

    /** ⭐ Nodes this phone does not have, that something reads. Refused when the planning comes to one; a branch not taken may hold them. */
    private val absent = HashSet<String>()

    fun plan(): Plan {
        val ids = prompt.keys().asSequence().toList()
        if (ids.isEmpty()) throw Refused("prompt_no_outputs", "Prompt has no outputs", emptyList())
        if (isWebFormat(prompt)) throw Refused("invalid_prompt", WEB_FORMAT, emptyList())
        val outputs = ArrayList<String>()
        for (id in ids) {
            val n = prompt.optJSONObject(id)
            val cls = n?.opt("class_type") as? String
            when {
                n == null || cls == null -> problems += Problem(id, null, "missing_node_type", "Node ID '#$id' has no class_type.", "Node ID '#$id'",
                    instead = "every node as {\"class_type\": \"…\", \"inputs\": {…}}")
                // ⚠ One that nothing reads would have saved or shown something: that cannot be left out.
                defs[cls] == null -> if (ids.any { reads(it, id) }) absent += id else problems += unknown(id, cls)
                defs[cls]!!.output -> outputs += id
            }
        }
        if (outputs.isEmpty() && problems.isEmpty()) throw Refused("prompt_no_outputs", "Prompt has no outputs: end it with SaveImage or PreviewImage", emptyList())
        for (id in outputs) node(id)
        if (problems.isEmpty()) preflight()
        if (problems.isNotEmpty()) refuse()
        val skipped = ids.filter { it !in done }
        for (id in skipped) note(id, prompt.getJSONObject(id).getString("class_type"), null, "not run: no output node needs it" + (if (id in absent) " (this phone does not have it)" else ""))
        return Plan(done.values.filterNotNull(), notes.values.toList(), outputs)
    }

    private fun reads(id: String, from: String): Boolean = prompt.optJSONObject(id)?.optJSONObject("inputs")?.let { i -> i.keys().asSequence().any { k -> link(i.opt(k))?.first == from } } == true

    private fun unknown(id: String, cls: String): Problem {
        val hint = ComfyHints.of(cls, defs.keys)
        return Problem(id, cls, "missing_node_type", hint.why, "Node ID '#$id'", instead = hint.instead, extra = mapOf("node_title" to title(id)))
    }

    private fun title(id: String): String? = prompt.optJSONObject(id)?.optJSONObject("_meta")?.optString("title")?.takeIf { it.isNotEmpty() }

    private fun refuse(): Nothing {
        val missing = problems.any { it.type == "missing_node_type" }
        val lines = problems.joinToString("\n") { p ->
            "* " + (p.cls?.let { "$it " } ?: "") + (p.node?.let { "#$it" } ?: "") + (p.input?.let { ", $it" } ?: "") + ": " + p.message.trimEnd('.') + "." +
                (p.instead?.let { " Use instead: $it." } ?: "")
        }
        throw Refused(if (missing) "missing_node_type" else "prompt_outputs_failed_validation",
            (if (missing) "Nodes this phone cannot run" else "Prompt outputs failed validation") + ", nothing was run:\n" + lines, problems)
    }

    /** Plans [id] and, through its inputs, everything it needs. Null when it, or something before it, failed. */
    private fun node(id: String): Planned? {
        if (id in done) return done[id]
        val raw = prompt.getJSONObject(id)
        val def = defs.getValue(raw.getString("class_type"))
        if (!open.add(id)) {
            problems += Problem(id, def.cls, "dependency_cycle", "Dependency cycle detected: " + (open.dropWhile { it != id } + id).joinToString(" -> "), "Node ID '#$id'")
            return null
        }
        try {
            val inputs = raw.optJSONObject("inputs") ?: JSONObject()
            val p = PlanNode(this, id, def, inputs)
            val before = problems.size
            check(p, inputs)
            val fine = problems.size == before && !broken(p)
            val planned = if (!fine) null else try {
                val outs = def.plan(p)
                if (outs.any { it === Broken }) null else Planned(id, def.cls, outs, p.run)
            } catch (e: NodeError) {
                if (e.problem.message.isNotEmpty()) problems += e.problem
                null
            } catch (e: Unfit) {
                problems += Problem(id, def.cls, "custom_validation_failed", e.message!!, e.message!!, instead = e.instead)
                null
            }
            // ⚠ After its inputs, so [done] is in the order things run.
            done[id] = planned
            return planned
        } finally {
            open.remove(id)
        }
    }

    /** Reads every input that is not lazy, so each of them complains, and says what was written that the node does not have. */
    private fun check(p: PlanNode, inputs: JSONObject) {
        val known = HashSet<String>()
        fun visit(i: In, name: String) {
            known += name
            if (i.grow != null) {
                val keys = grown(inputs, i)
                known += keys
                if (i.required && keys.size < i.grow.min) {
                    val first = i.grow.names?.first() ?: (i.grow.prefix + "0")
                    problems += Problem(p.id, p.def.cls, "required_input_missing", "Required input is missing: $name", name, name, "\"$name.$first\": [\"node id\", 0]")
                }
                for (k in keys) guarded { readInto(p, k, In(k, i.type, required = false)) }
                return
            }
            if (i.lazy) return
            guarded { p.any(name) }
            i.dyn?.let { d -> (p.takeIf { problemsFor(p.id, name).isEmpty() }?.any(name) as? String)?.let { d[it] }?.forEach { visit(it, "$name.${it.name}") } }
        }
        for (i in p.def.inputs) visit(i, i.name)
        for (k in inputs.keys()) {
            if (k in known || p.def.inputs.any { it.lazy && it.name == k }) continue
            if (k in QUIET || p.def.inputs.any { it.dyn != null && k.startsWith(it.name + ".") }) continue
            note(p.id, p.def.cls, k, "${p.def.cls} has no input \"$k\" (it has ${p.def.inputs.joinToString { it.name }}): it was ignored")
        }
    }

    private fun readInto(p: PlanNode, key: String, i: In) { read(p, inputsOf(p.id), i, key) }
    private fun inputsOf(id: String) = prompt.getJSONObject(id).optJSONObject("inputs") ?: JSONObject()
    private fun problemsFor(id: String, input: String) = problems.filter { it.node == id && it.input == input }
    private inline fun guarded(f: () -> Unit) = try { f() } catch (e: NodeError) { if (e.problem.message.isNotEmpty()) problems += e.problem else Unit }

    /** Whether something this node reads failed before it. */
    private fun broken(p: PlanNode): Boolean {
        val inputs = inputsOf(p.id)
        return inputs.keys().asSequence().any { k ->
            val i = p.def.inputs.firstOrNull { it.name == k }
            i?.lazy != true && link(inputs.opt(k))?.let { (from, _) -> from in done && done[from] == null } == true
        }
    }

    fun grown(inputs: JSONObject, i: In): List<String> {
        val g = i.grow!!
        return inputs.keys().asSequence().filter { it.startsWith(i.name + ".") && !inputs.isNull(it) }.mapNotNull { k ->
            val tail = k.substring(i.name.length + 1)
            val at = g.names?.indexOf(tail)?.takeIf { it >= 0 } ?: g.prefix?.let { tail.removePrefix(it).takeIf { r -> tail.startsWith(it) }?.toIntOrNull() }
            at?.let { it to k }
        }.sortedBy { it.first }.map { it.second }.toList()
    }

    /** `["12", 0]`: the node and output an input is wired to, or null for a value. */
    private fun link(v: Any?): Pair<String, Int>? {
        val a = v as? JSONArray ?: return null
        if (a.length() != 2) return null
        val from = when (val f = a.opt(0)) { is String -> f; is Int, is Long -> f.toString(); else -> return null }
        val slot = (a.opt(1) as? Number)?.toInt() ?: return null
        return from to slot
    }

    internal fun read(p: PlanNode, inputs: JSONObject, i: In, name: String): Any? {
        var raw = inputs.opt(name)
        fun bad(type: String, message: String, instead: String? = null, details: String = name): Nothing =
            throw NodeError(Problem(p.id, p.def.cls, type, message, details, name, instead))
        if (raw == null || raw == JSONObject.NULL) {
            if (i.required && i.default == null) bad("required_input_missing", "Required input is missing: $name", need(i, name))
            // ⚠ ComfyUI refuses a required value that is left out even where it has a default. An agent that leaves one out means the
            // default, so it is taken, and said.
            if (i.required && i.type != "*") note(p.id, p.def.cls, name, "\"$name\" was not given: ${i.default} is used")
            return i.default
        }
        link(raw)?.let { (from, slot) ->
            val source = prompt.optJSONObject(from) ?: bad("bad_linked_input", "Bad linked input: there is no node \"$from\"", "one of the workflow's nodes: ${prompt.keys().asSequence().joinToString()}")
            if (from in absent) {
                val known = problems.any { it.node == from }
                throw NodeError(if (known) Problem(p.id, p.def.cls, "", "", "") else unknown(from, source.getString("class_type")))
            }
            // Its class is no text at all: said already.
            val def = defs[source.opt("class_type") as? String] ?: throw NodeError(Problem(p.id, p.def.cls, "", "", ""))
            if (slot !in def.outputs.indices) bad("bad_linked_input", "Bad linked input: ${def.cls} #$from has no output $slot",
                def.outputs.withIndex().joinToString { (k, o) -> "[\"$from\", $k] is ${o.second}" }.ifEmpty { "a node with an output" })
            val said = def.outputs[slot].first
            if (!fits(said, i)) bad("return_type_mismatch", "Return type mismatch between linked nodes: $name, received_type($said) mismatch input_type(${i.type})",
                (def.outputs.withIndex().firstOrNull { fits(it.value.first, i) }?.let { "[\"$from\", ${it.index}], ${def.cls}'s ${it.value.second}" } ?: "a node that gives ${i.type}"),
                "$name, received_type($said) mismatch input_type(${i.type})")
            val v = (node(from) ?: throw NodeError(Problem(p.id, p.def.cls, "", "", ""))).outs[slot]
            // ⚠ ComfyUI has one type for pictures and a clip's frames, and one for every model and latent; here a node has to know what to do with them.
            if (v is Moving && !i.clips && i.type != "*") bad("return_type_mismatch", "$name takes no " + when (v) {
                is FramesV -> "frames of a clip"
                is SongModelV -> "music model"
                else -> "latent of a clip or a song"
            }, when (v) {
                is FramesV -> "CreateVideo with these frames, or a picture"
                is SongModelV -> "KSampler with ${if (v.song.flash) ComfyClips.FLASH_LATENT else ComfyClips.SONG_LATENT}, or a picture model"
                else -> "a sampler or VAEDecode with this latent, or a picture's latent"
            })
            val real = typeOf(v)
            if (said == "*" && !fits(real, i)) bad("return_type_mismatch", "Return type mismatch between linked nodes: $name, received_type($real) mismatch input_type(${i.type})", "a node that gives ${i.type}")
            return if (i.literal && v != null && v !is ScoreV) literal(p, i, name, v) else v
        }
        // Some editors wrap a list value so it is not taken for a link.
        (raw as? JSONObject)?.takeIf { it.has("__value__") }?.let { raw = it.opt("__value__") }
        if (!i.literal && i.type != "*") bad("invalid_input_type", "$name is a link to a node that gives ${i.type}, not a value", need(i, name))
        return if (i.type == "*") plainValue(raw) else literal(p, i, name, raw!!)
    }

    private fun need(i: In, name: String) = if (i.literal) i.options?.invoke(phone)?.let { o -> o.take(20).joinToString { "\"$it\"" } } ?: "a value of type ${i.type}"
        else "\"$name\": [\"node id\", output index] of a node that gives ${i.type}"

    private fun plainValue(v: Any?): Any? = when (v) { is Int -> v.toLong(); is Float -> v.toDouble(); is JSONObject, is JSONArray -> v.toString(); else -> v }

    private fun fits(got: String, i: In): Boolean = i.type == "*" || got == "*" || got in i.type.split(',') ||
        (i.type == "COMBO" && got == "STRING") || (got in NUMBERS && i.type in NUMBERS) || got == "COMBO" && i.type == "STRING"

    /** ⭐ A value as [i] takes it: converted, in its range, in its list; or a refusal that names what would be. */
    private fun literal(p: PlanNode, i: In, name: String, raw: Any): Any {
        fun bad(type: String, message: String, instead: String? = null, details: String = name, extra: Map<String, Any?> = emptyMap()): Nothing =
            throw NodeError(Problem(p.id, p.def.cls, type, message, details, name, instead, extra))
        val v: Any = when (i.type) {
            "INT" -> whole(raw) ?: bad("invalid_input_type", "Failed to convert an input value to a INT value: $name, $raw", "a whole number")
            "FLOAT" -> (when (raw) { is Number -> raw.toDouble(); is String -> raw.trim().toDoubleOrNull(); is Boolean -> if (raw) 1.0 else 0.0; else -> null })
                ?.takeIf { it.isFinite() } ?: bad("invalid_input_type", "Failed to convert an input value to a FLOAT value: $name, $raw", "a number")
            "BOOLEAN" -> when (raw) { is Boolean -> raw; is Number -> raw.toDouble() != 0.0; is String -> !(raw.isEmpty() || raw.equals("false", true)); else -> bad("invalid_input_type", "$name is not true or false: $raw", "true or false") }
            "STRING" -> if (raw is JSONObject || raw is JSONArray) bad("invalid_input_type", "$name is a text, not ${if (raw is JSONArray) "a list" else "an object"}", "a text") else raw.toString()
            else -> raw.toString()
        }
        if (i.type == "INT" || i.type == "FLOAT") {
            val d = (v as Number).toDouble()
            if (i.min != null && d < (i.takes?.start ?: i.min)) bad("value_smaller_than_min", "Value $v smaller than min of ${show(i.min)}: $name", "at least ${show(i.min)}")
            if (i.max != null && d > (i.takes?.endInclusive ?: i.max)) bad("value_bigger_than_max", "Value $v bigger than max of ${show(i.max)}: $name", "at most ${show(i.max)}")
        }
        val list = i.options?.invoke(phone) ?: return v
        if (v as String in list) return v
        val pick = i.resolve?.invoke(phone, v)
        if (pick != null) {
            if (!pick.exact) note(p.id, p.def.cls, name, "\"$v\" is taken for \"${pick.name}\"")
            return pick.name
        }
        list.singleOrNull { it.equals(v, ignoreCase = true) }?.let { return it }
        val near = i.near?.invoke(phone, v)
        bad(
            "value_not_in_list", "Value not in list: $name: '$v'" + (if (list.isEmpty()) ": nothing of this kind is on the phone" else ""),
            near ?: if (list.isEmpty()) "install one in the app first" else "one of: " + list.take(60).joinToString { "\"$it\"" } + (if (list.size > 60) ", … (GET /object_info/${p.def.cls} lists all)" else ""),
            "$name: '$v' not in ${if (list.size > 20) "(list of length ${list.size})" else list.joinToString(prefix = "[", postfix = "]") { "'$it'" }}",
            mapOf("received_value" to v, "allowed" to list.take(200)),
        )
    }

    private fun show(d: Double) = if (d == Math.rint(d) && kotlin.math.abs(d) < 1e15) d.toLong().toString() else d.toString()

    /** ⚠ A seed may be any unsigned 64-bit number, which JSON readers hand over as a double or a BigInteger past 2^63. */
    private fun whole(raw: Any): Long? = when (raw) {
        is Int -> raw.toLong(); is Long -> raw; is Boolean -> if (raw) 1 else 0
        is java.math.BigInteger -> raw.toLong()
        is Double -> if (!raw.isFinite()) null else java.math.BigDecimal(raw).toBigInteger().toLong()
        is Number -> raw.toLong()
        is String -> raw.trim().let { s -> s.toLongOrNull() ?: s.toULongOrNull()?.toLong() ?: s.toDoubleOrNull()?.takeIf { it.isFinite() && it == Math.rint(it) }?.toLong() }
        else -> null
    }

    /** ⭐ What can only be known from the pictures but needs no render: a mask that marks nothing is refused now, not after minutes. */
    private fun preflight() {
        val x = Exec(phone, object : RenderEvents {})
        for (n in done.values.filterNotNull()) for (o in n.outs) {
            val job = (o as? SampledLatent)?.job ?: continue
            val m = job.mask ?: continue
            if (needsRender(m.node, HashSet())) continue
            val why = try {
                if (m.get(x).any { Pixels.isEmpty(it) }) ComfySample.EMPTY_MASK else null
            } catch (e: Exception) {
                "the mask cannot be made: ${e.message}"
            }
            if (why != null) problems += Problem(m.node, prompt.getJSONObject(m.node).getString("class_type"), "custom_validation_failed", why, why, "mask")
        }
    }

    private fun needsRender(id: String, seen: HashSet<String>): Boolean {
        if (!seen.add(id)) return false
        val n = done[id] ?: return false
        if (n.outs.any { it is SampledLatent || it is SampledClip } || n.cls == "ImageUpscaleWithModel") return true
        val inputs = inputsOf(id)
        return inputs.keys().asSequence().any { k -> link(inputs.opt(k))?.let { (from, _) -> needsRender(from, seen) } == true }
    }

    companion object {
        private val NUMBERS = setOf("INT", "FLOAT", "BOOLEAN")

        /** Inputs only the web page reads: written into a workflow by its export, with nothing to say about them. */
        private val QUIET = setOf("control_after_generate", "upload", "preview", "speak_and_recognation", "videopreview", "audioUI", "choose file to upload")

        /** ⚠ The editor's own save: a list of nodes with positions, whose values have no names. */
        fun isWebFormat(o: JSONObject): Boolean = o.opt("nodes") is JSONArray && (o.has("links") || o.has("last_node_id") || o.has("version"))

        const val WEB_FORMAT = "This is a workflow as ComfyUI's editor saves it (nodes, links, widgets_values). It names no inputs, so it cannot be run without " +
            "guessing. Send the API format: in ComfyUI, Workflow > Export (API), or write {\"node id\": {\"class_type\": \"…\", \"inputs\": {…}}} directly"
    }
}
