package com.abrah.nightmare.canvas

import com.abrah.nightmare.Graph
import com.abrah.nightmare.Node
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.Order
import com.abrah.nightmare.Port
import com.abrah.nightmare.Source
import com.abrah.nightmare.agent.PickedForAgent
import com.abrah.nightmare.api.ApiError
import com.abrah.nightmare.api.checked
import com.abrah.nightmare.api.comfy.ComfyCanvas
import com.abrah.nightmare.api.comfy.ComfyCanvasNode
import com.abrah.nightmare.api.comfy.ComfyHints
import com.abrah.nightmare.api.comfy.ComfyPhone
import com.abrah.nightmare.topoSort
import org.json.JSONArray
import org.json.JSONObject

/**
 * ⭐⭐ The canvas as ComfyUI's API format has it, `{"id": {"class_type": …, "inputs": {…}}}`, and a workflow of that format on the canvas.
 * It is how the chat's agent reads and writes a flow (the user, 2026-12-27: "let the agent build flows in ComfyUI's standard format"):
 * the one format every model has seen thousands of.
 *
 * ⚠ Here ids are the nodes' names on the canvas ("KSampler"), as a person reads them: [read] says what each of the workflow's own became.
 */
internal object ComfyApiForm {
    fun of(g: Graph): JSONObject = JSONObject().apply { for (n in g.nodes) ComfyCanvas.of(n.type)?.let { put(n.id, it.apiForm(n, g)) } }

    class Read(
        val workflow: Workflow,
        /** The workflow's own ids, and what the nodes are called here. */
        val ids: Map<String, String>,
        /** Load Image nodes and the picture each was given: `attachment:1`, a result's url. */
        val pictures: Map<String, String>,
        val notes: List<String>,
    )

    /**
     * [o] as a flow. ⚠ Everything that is wrong is said at once, in one [ApiError], and nothing is made of a workflow with a mistake in it.
     * [old]: the canvas it takes the place of, whose picked pictures a marker stands for ([PickedForAgent]). [phone]: what is installed.
     */
    fun read(o: JSONObject, old: Graph, phone: ComfyPhone?): Read {
        val root = o.optJSONObject("prompt")?.takeIf { !o.has("class_type") } ?: o
        if (root.opt("nodes") is JSONArray) throw ApiError(400, "that is the ComfyUI editor's own format. Send the API format: {\"1\": {\"class_type\": \"KSampler\", \"inputs\": {…}}, …}")
        val bad = ArrayList<String>()
        val notes = ArrayList<String>()
        val given = LinkedHashMap<String, Pair<ComfyCanvasNode, JSONObject>>()
        val have = ComfyCanvas.TYPES.map { it.def.cls }.toSet()
        for (id in root.keys()) {
            val e = root.optJSONObject(id)
            val cls = e?.optString("class_type").orEmpty().removePrefix(ComfyCanvas.PREFIX)
            if (cls.isBlank()) { bad += "#$id has no class_type"; continue }
            val t = ComfyCanvas.of(ComfyCanvas.PREFIX + cls)
            if (t == null) ComfyHints.of(cls, have).let { bad += "#$id: ${it.why}. Use: ${it.instead}".replace("GET /object_info", "list_nodes") }
            else given[id] = t to (e!!.optJSONObject("inputs") ?: JSONObject())
        }
        if (given.isEmpty() && bad.isEmpty()) bad += "the workflow has no nodes"

        val names = named(given, root)
        val pictures = LinkedHashMap<String, String>()
        val nodes = given.map { (id, e) ->
            val (t, said) = e
            val params = LinkedHashMap<String, String>()
            val wires = LinkedHashMap<String, Source>()
            fun take(key: String, v: Any) {
                if (t.opensVideo && key == t.opened) { video(names.getValue(id), v.toString(), t, old, params, notes); return }
                if (t.opensPicture && key == "image") return picture(names.getValue(id), v.toString(), t, old, params, pictures, notes)
                if (key == ComfyCanvas.CONTROL) { if (v.toString() in ComfyCanvas.CONTROLS) params[key] = v.toString(); return }
                val slot = t.slots.firstOrNull { it.key == key }
                if (slot == null) {
                    // ⭐ `"images": {"image0": ["1", 0]}`, as some write the inputs there can be any number of.
                    if (v is JSONObject && t.slots.any { it.key.startsWith("$key.") }) { for (k in v.keys()) take("$key.$k", v.get(k)); return }
                    notes += "#$id ${t.def.cls} has no input \"$key\", so it was left out. It has ${t.slots.joinToString { it.key }}"
                    return
                }
                val wire = (v as? JSONArray)?.takeIf { it.length() == 2 }
                when {
                    wire != null -> source(given, id, key, slot.input.type, wire, bad)?.let { (from, port) -> wires[key] = Source(names.getValue(from), port) }
                    !slot.input.literal -> bad += "#$id ${t.def.cls}: \"$key\" takes a wire, [\"node id\", output number], of type ${slot.input.type}"
                    else -> try {
                        params[key] = setting(t, "#$id ${t.def.cls}", key, v, phone) { said.opt(it)?.toString() }
                    } catch (e: ApiError) {
                        bad += e.message.orEmpty()
                    }
                }
            }
            for (key in said.keys()) said.get(key).takeIf { it != JSONObject.NULL }?.let { take(key, it) }
            for (i in t.def.inputs) if (i.required && !i.literal && i.grow == null && i.name !in wires && !said.has(i.name)) bad += "#$id ${t.def.cls} needs \"${i.name}\" (${i.type})"
            Node(names.getValue(id), t.name, params, wires)
        }
        if (bad.isNotEmpty()) throw ApiError(400, "the workflow was not put on the canvas:\n" + bad.distinct().joinToString("\n") { "- $it" })
        val g = Graph(nodes)
        if (topoSort(g) !is Order.Ok) throw ApiError(400, "the workflow was not put on the canvas: its wires run in a circle")
        if (ComfyCanvas.endsNowhere(g, NODE_TYPES)) notes += "it has no node that shows or saves a picture: add a SaveImage"
        return Read(laidOut(g), names, pictures, notes)
    }

    private fun picture(node: String, v: String, t: ComfyCanvasNode, old: Graph, params: MutableMap<String, String>, pictures: MutableMap<String, String>, notes: MutableList<String>) {
        if (isPicture(v)) { pictures[node] = v; return }
        val picked = old.nodes.filter { ComfyCanvas.of(it.type)?.opensPicture == true && !it.params[ComfyCanvas.URI].isNullOrBlank() }
        val same = if (PickedForAgent.isMarker(v)) picked.firstOrNull { it.id == node } ?: picked.singleOrNull() else null
        if (same != null) params += same.params
        else notes += "\"$node\" (${t.def.cls}) has no picture yet: give it one with set_params input_images, or the person picks one on the node"
    }

    /** ⭐ Load Video keeps what the person picked on it; a new one waits for them. */
    private fun video(node: String, v: String, t: ComfyCanvasNode, old: Graph, params: MutableMap<String, String>, notes: MutableList<String>) {
        val picked = old.nodes.filter { ComfyCanvas.of(it.type)?.opensVideo == true && !it.params[ComfyCanvas.URI].isNullOrBlank() }
        val same = if (PickedForAgent.isMarker(v)) picked.firstOrNull { it.id == node } ?: picked.singleOrNull() else null
        if (same != null) params += same.params else notes += "\"$node\" (${t.def.cls}) has no video yet: the person picks one on the node"
    }

    /** ⭐ What a Load Image may be given in words: a picture attached in the chat, or a result. ⚠ Never a file of the phone's. */
    fun isPicture(v: String): Boolean = v.startsWith("attachment:") || v.startsWith("/results/")

    /** The node and the output port a wire comes from, or null with why not in [bad]. */
    private fun source(given: Map<String, Pair<ComfyCanvasNode, JSONObject>>, id: String, key: String, wants: String, wire: JSONArray, bad: MutableList<String>): Pair<String, String>? {
        val from = wire.get(0).toString()
        val t = given[from]?.first
        if (t == null) { bad += "#$id: \"$key\" is wired to #$from, which is not in the workflow"; return null }
        val port = outputOf(t, wire.get(1).toString())
        if (port == null) { bad += "#$id: \"$key\" reads output ${wire.get(1)} of #$from ${t.def.cls}, which has ${told(t)}"; return null }
        val why = connectionError(PortRef(from, port, false, Pt(0f, 0f)), PortRef(id, Port(key, wants), true, Pt(0f, 0f)))
        if (why != null && from != id) { bad += "#$id: \"$key\" takes $wants, and output ${wire.get(1)} of #$from ${t.def.cls} gives ${port.type}. It has ${told(t)}"; return null }
        return from to port.name
    }

    /** ⭐ An output by its number, as ComfyUI has it, or by its name. */
    fun outputOf(t: com.abrah.nightmare.NodeType, said: String): Port? =
        t.outputs.firstOrNull { it.name == said } ?: said.toDoubleOrNull()?.toInt()?.let { t.outputs.getOrNull(it) }

    private fun told(t: ComfyCanvasNode) = t.outputs.withIndex().joinToString { (k, p) -> "$k = ${p.name}" }.ifEmpty { "none" }

    /** [v] for the setting [key], as the canvas keeps it; [said] is what the node's other settings are. ⚠ A name of a list is written as the list has it, or refused with what there is. */
    fun setting(t: ComfyCanvasNode, who: String, key: String, v: Any, phone: ComfyPhone?, said: (String) -> String? = { null }): String {
        val i = t.input(key, said)!!
        val s = if (v is Double && i.type == "INT" && v == Math.rint(v)) v.toLong().toString() else v.toString()
        if (i.type != "COMBO" || s.isBlank()) return checked(t, who, key, s)
        val all = phone?.let { ComfyCanvas.choices(it, i) } ?: ComfyCanvas.fixed(i) ?: return s
        if (s in all) return s
        phone?.let { p -> i.resolve?.invoke(p, s) }?.let { return it.name }
        val near = phone?.let { p -> i.near?.invoke(p, s) }?.let { ". Use $it" }.orEmpty()
        throw ApiError(400, "$who: \"$key\" cannot be \"$s\"$near. " + if (all.isEmpty()) "Nothing of that kind is installed on this phone" else "There is ${all.take(30).joinToString { "\"$it\"" }}")
    }

    // ---- names and places ---------------------------------------------------------------------------------------------------

    /** ⭐ What each node is called: the title it came with, the two prompts by what they are wired to, else what its class is called. */
    internal fun named(given: Map<String, Pair<ComfyCanvasNode, JSONObject>>, root: JSONObject): Map<String, String> {
        val role = HashMap<String, String>()
        fun link(id: String, key: String): String? = (given[id]?.second?.opt(key) as? JSONArray)?.opt(0)?.toString()
        fun text(from: String?, negative: Boolean): String? {
            var at = from
            repeat(8) {
                val t = given[at ?: return null]?.first ?: return null
                if (t.def.cls == "CLIPTextEncode") return at
                if (t.def.cls == "ConditioningZeroOut") return null
                at = (if (negative) link(at!!, "negative") else null) ?: link(at!!, "conditioning") ?: link(at!!, "positive")
            }
            return null
        }
        for (id in given.keys) {
            (text(link(id, "positive"), false) ?: text(link(id, "conditioning"), false))?.let { role.putIfAbsent(it, "Positive") }
        }
        for (id in given.keys) text(link(id, "negative"), true)?.let { role.putIfAbsent(it, "Negative") }
        val out = LinkedHashMap<String, String>()
        for ((id, e) in given) {
            val t = e.first
            val title = root.optJSONObject(id)?.let(::titleIn)?.takeIf { it != t.def.title }
            out[id] = freeName(title ?: role[id] ?: t.defaultId, out.values)
        }
        return out
    }

    /** ⚠ An id names files and ports, so without the characters those keep for themselves. */
    internal fun safeName(s: String): String = s.replace('/', '-').replace('\\', '-').replace(':', ' ').filterNot { it.isISOControl() }.trim()

    internal fun titleIn(e: JSONObject): String? = safeName(e.optJSONObject("_meta")?.optString("title").orEmpty()).takeIf { it.isNotEmpty() && it != "." && it != ".." }

    internal fun freeName(base: String, taken: Collection<String>): String {
        var name = base
        var k = 2
        while (name in taken) name = "${base}_${k++}"
        return name
    }

    /** ⭐ Left to right by how far each node is from where the flow begins, so every wire runs forward. */
    fun laidOut(g: Graph): Workflow {
        val order = (topoSort(g) as Order.Ok).nodes
        val depth = HashMap<String, Int>()
        for (n in order) depth[n.id] = n.inputs.values.maxOfOrNull { (depth[it.node] ?: 0) + 1 } ?: 0
        fun rank(n: Node) = ComfyCanvas.of(n.type).let { t -> if (t == null) 1 else if (t.opens) 2 else if ("loaders" in t.def.category) 0 else 1 }
        val sheet = FlowSheet()
        g.nodes.groupBy { depth.getValue(it.id) }.toSortedMap().values.forEach { c -> sheet.column(*c.sortedBy(::rank).toTypedArray()) }
        // ⚠ The nodes in the order they came in: that is what a list of them shows.
        return Workflow(g, sheet.workflow().positions)
    }
}
