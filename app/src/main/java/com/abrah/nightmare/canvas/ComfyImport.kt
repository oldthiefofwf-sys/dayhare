package com.abrah.nightmare.canvas

import com.abrah.nightmare.Graph
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.Node
import com.abrah.nightmare.NodeCtx
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.Order
import com.abrah.nightmare.Port
import com.abrah.nightmare.Source
import com.abrah.nightmare.Value
import com.abrah.nightmare.api.ApiError
import com.abrah.nightmare.api.comfy.ComfyCanvas
import com.abrah.nightmare.api.comfy.ComfyCanvasNode
import com.abrah.nightmare.api.comfy.ComfyPhone
import com.abrah.nightmare.api.comfy.Planner
import com.abrah.nightmare.topoSort
import org.json.JSONArray
import org.json.JSONObject

/**
 * ⭐⭐ A ComfyUI workflow file on the canvas, from its page's own format ([ComfyWebForm]) or the API's. As ComfyUI opens one: whatever is not
 * here stays where it was, marked, and is listed. A node there is none of is a [MissingNode]; a model file that is not on the phone keeps
 * its name in the list it was chosen in. ⚠ Unlike [ComfyApiForm.read], which refuses an agent's workflow for one mistake: an agent writes it
 * again, a person who opens somebody's file wants to see it.
 */
internal object ComfyImport {
    /** A node of the opened flow, and the setting of it that is meant. */
    data class At(val node: String, val type: String, val key: String = "", val value: String = "")

    /** What to tell the person. */
    data class Report(
        /** Nodes there are none of here, by their class. */
        val nodes: List<String> = emptyList(),
        /** …and those it runs without: their branch is switched off. */
        val spare: List<String> = emptyList(),
        /** Model files the phone has not got. */
        val files: List<String> = emptyList(),
        /** Settings kept or left at the default because the phone cannot have them, and wires that fit nothing here. */
        val settings: List<At> = emptyList(),
        /** Load Image and Load Video nodes: their pictures are on another computer. */
        val pictures: List<At> = emptyList(),
        /** Nodes that were bypassed or muted. */
        val off: List<String> = emptyList(),
        val notes: Int = 0,
        /** The switch that lets it run without [nodes], and the way to put it. */
        val around: Pair<Node, Boolean>? = null,
        /** Nothing in it saves or shows a picture. */
        val endless: Boolean = false,
    ) {
        val clean get() = nodes.isEmpty() && spare.isEmpty() && files.isEmpty() && settings.isEmpty() && pictures.isEmpty() && off.isEmpty() && notes == 0 && !endless
    }

    class Read(val workflow: Workflow, val report: Report)

    /** Loaders of the packs that are ComfyUI's own by another name: the same settings, one more kind of file, which the phone reads anyway. */
    private val SAME = mapOf(
        "UnetLoaderGGUF" to "UNETLoader", "UnetLoaderGGUFAdvanced" to "UNETLoader", "CLIPLoaderGGUF" to "CLIPLoader", "DualCLIPLoaderGGUF" to "DualCLIPLoader",
        "VaeGGUF" to "VAELoader", "LoraLoader|pysssss" to "LoraLoader", "CheckpointLoader|pysssss" to "CheckpointLoaderSimple",
    )

    /** The canvas's node for a class of ComfyUI, and whether it is that very one. */
    fun typeOf(cls: String): Pair<ComfyCanvasNode, Boolean>? =
        ComfyCanvas.of(ComfyCanvas.PREFIX + cls)?.let { it to true } ?: SAME[cls]?.let { ComfyCanvas.of(ComfyCanvas.PREFIX + it) }?.let { it to false }

    /** ⭐ The model files a Run of [graph] needs and [phone] has not got, each with the node it is chosen on. ⚠ Off the main thread. */
    fun absent(graph: Graph, phone: ComfyPhone): List<At> {
        val used = ComfyCanvas.used(graph)
        return graph.nodes.filter { it.id in used }.flatMap { n ->
            val t = ComfyCanvas.of(n.type) ?: return@flatMap emptyList()
            t.settings(n).filter { it.input.type == "COMBO" && it.key !in n.inputs && ComfyCanvas.fixed(it.input) == null }.mapNotNull { s ->
                val v = n.params[s.key]?.ifBlank { null } ?: return@mapNotNull null
                try { ComfyApiForm.setting(t, n.id, s.key, v, phone, n.params::get); null } catch (_: ApiError) { At(n.id, n.type, s.key, v) }
            }
        }
    }

    private fun isApi(o: JSONObject) = o.keys().asSequence().any { !(o.opt(it) as? JSONObject)?.optString("class_type").isNullOrBlank() }

    fun isComfy(o: JSONObject): Boolean = Planner.isWebFormat(o) || isApi(o) || o.optJSONObject("prompt")?.let(::isApi) == true

    /** ⚠ Reads what is installed: off the main thread. */
    fun read(o: JSONObject, phone: ComfyPhone?): Read {
        val web = if (Planner.isWebFormat(o)) ComfyWebForm.read(o) else null
        val root = web?.nodes ?: o.optJSONObject("prompt")?.takeIf { !isApi(o) } ?: o
        val all = root.keys().asSequence().mapNotNull { id -> root.optJSONObject(id)?.takeIf { it.optString("class_type").isNotBlank() }?.let { id to it } }.toMap(LinkedHashMap())
        val known = LinkedHashMap<String, Pair<ComfyCanvasNode, JSONObject>>()
        for ((id, e) in all) typeOf(e.optString("class_type").removePrefix(ComfyCanvas.PREFIX))?.let { known[id] = it.first to (e.optJSONObject("inputs") ?: JSONObject()) }
        val names = HashMap(ComfyApiForm.named(known, root))
        for ((id, e) in all) if (id !in names) names[id] = ComfyApiForm.freeName(ComfyApiForm.titleIn(e) ?: ComfyApiForm.safeName(e.optString("class_type")).ifEmpty { "node" }, names.values)

        val files = ArrayList<At>()
        val settings = LinkedHashSet<At>()
        val pictures = ArrayList<At>()
        val nodes = all.map { (id, e) ->
            val name = names.getValue(id)
            val params = LinkedHashMap<String, String>()
            val wires = LinkedHashMap<String, Source>()
            fun wire(v: Any): Pair<String, Int>? = (v as? JSONArray)?.takeIf { it.length() == 2 && it.get(0).toString() in all && it.get(1) is Number }?.let { it.get(0).toString() to it.getInt(1) }
            fun source(w: Pair<String, Int>): Source? = known[w.first]?.let { (t, _) -> t.outputs.getOrNull(w.second)?.let { Source(names.getValue(w.first), it.name) } }
                ?: if (w.first in known) null else Source(names.getValue(w.first), MissingNode.outOf(all.getValue(w.first), w.second))

            val t = known[id]?.first
            if (t == null) {
                val said = e.optJSONObject("inputs") ?: JSONObject()
                for (k in said.keys()) wire(said.get(k))?.let(::source)?.let { wires[k] = it }
                return@map Node(name, ComfyCanvas.PREFIX + ComfyApiForm.safeName(e.optString("class_type")), emptyMap(), wires)
            }
            val said = known.getValue(id).second
            fun take(key: String, v: Any) {
                if (t.opens && key == t.opened) return
                if (key == ComfyCanvas.CONTROL) { if (v.toString() in ComfyCanvas.CONTROLS) params[key] = v.toString(); return }
                val slot = t.slots.firstOrNull { it.key == key }
                if (slot == null) { if (v is JSONObject) for (k in v.keys()) take("$key.$k", v.get(k)); return }
                val w = wire(v)
                if (w != null) {
                    val from = source(w)
                    val port = known[w.first]?.first?.outputs?.getOrNull(w.second)
                    val why = port?.let { connectionError(PortRef(w.first, it, false, Pt(0f, 0f)), PortRef(id, Port(key, slot.input.type), true, Pt(0f, 0f))) }
                    if (from == null || why != null) settings += At(name, t.name, key) else wires[key] = from
                    return
                }
                if (!slot.input.literal || v is JSONArray) return
                try {
                    params[key] = ComfyApiForm.setting(t, name, key, v, phone) { said.opt(it)?.toString() }
                } catch (_: ApiError) {
                    val s = v.toString()
                    if (slot.input.type != "COMBO") { settings += At(name, t.name, key, s); return }
                    // ⭐ As ComfyUI: the name stays in the list it was chosen in, and Run says what there is instead.
                    params[key] = s
                    if (ComfyCanvas.fixed(slot.input) == null) files += At(name, t.name, key, s) else settings += At(name, t.name, key, s)
                }
            }
            for (key in said.keys()) said.get(key).takeIf { it != JSONObject.NULL }?.let { take(key, it) }
            if (t.opens) pictures += At(name, t.name)
            Node(name, t.name, params, wires)
        }
        if (nodes.isEmpty()) throw WorkflowFormatError("the workflow has no nodes")
        val g = Graph(nodes)
        if (topoSort(g) !is Order.Ok) throw WorkflowFormatError("its wires run in a circle")
        // ⚠ By the class as the file writes it: the node on the canvas has it without the characters an id cannot hold.
        val classes = all.filterKeys { it !in known }.entries.associate { (id, e) -> names.getValue(id) to e.optString("class_type") }
        val needed = ComfyCanvas.missing(g).first.mapTo(HashSet()) { it.id }
        // ⭐ What a switch leaves out needs no file either. ⚠ With nothing to show there is no such thing as left out.
        val used = ComfyCanvas.used(g)
        fun List<At>.said() = filter { used.isEmpty() || it.node in used }.distinct()
        fun counted(of: List<String>) = of.groupingBy { it }.eachCount().map { (cls, n) -> if (n > 1) "$cls ×$n" else cls }
        return Read(
            ComfyApiForm.laidOut(g),
            Report(
                counted(classes.filterKeys { it in needed }.values.toList()), counted(classes.filterKeys { it !in needed }.values.toList()), files.said().map { it.value }.distinct(), settings.toList().said(), pictures.said(),
                web?.off.orEmpty(), web?.notes ?: 0, if (needed.isEmpty()) null else ComfyCanvas.wayAround(g), ComfyCanvas.endsNowhere(g, NODE_TYPES),
            ),
        )
    }
}

/**
 * ⭐ A node of an opened workflow that there is none of here, as the canvas draws it: its name, and the ports its wires are on. ⚠ Never in
 * the table of types: only [layout] makes one, so Run still refuses the flow by the node's name.
 */
internal class MissingNode(node: Node, workflow: Workflow) : NodeType {
    override val name = node.type
    override val version = "0"
    override val category = CATEGORY
    override val inputs = node.inputs.keys.map { Port(it, "*") }
    override val outputs = workflow.graph.nodes.flatMap { n -> n.inputs.values.filter { it.node == node.id }.map { it.port.orEmpty() } }.distinct().sorted().map { Port(it, "*") }
    override fun titleFor(node: Node) = node.type.removePrefix(ComfyCanvas.PREFIX)
    override fun contextKey(node: Node): com.abrah.nightmare.ContextKey? = null
    override suspend fun run(ctx: NodeCtx, node: Node, inputs: Map<String, Value>): Value = throw IllegalStateException("there is no node ${node.type} here")

    companion object {
        const val CATEGORY = "missing"

        /** The name of output [slot] of [e], as the file has it. */
        fun outOf(e: JSONObject, slot: Int): String {
            val names = e.optJSONArray("_out")?.let { a -> List(a.length()) { a.optString(it) } }.orEmpty()
            val own = names.getOrNull(slot)?.replace(Source.SEP, ' ')?.trim().orEmpty().ifEmpty { "output" }
            return if (names.count { it == names.getOrNull(slot) } == 1) own else "$own ${slot + 1}"
        }
    }
}
