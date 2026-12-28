package com.abrah.nightmare.canvas

import com.abrah.nightmare.api.comfy.ComfyCanvas
import com.abrah.nightmare.api.comfy.ComfyCanvasNode
import com.abrah.nightmare.api.comfy.In
import org.json.JSONArray
import org.json.JSONObject

/**
 * ⭐⭐ A workflow as ComfyUI's page saves it (`nodes`, `links`, `widgets_values`), turned into its API format, which [ComfyImport] puts on the
 * canvas (the user, 2026-12-28: "add it", for the flows people share are nearly all of this kind). Written from what the files hold, none
 * of ComfyUI's code.
 *
 * What only the page knows is worked out here, as an export does it: subgraphs are opened out (their nodes become `outer:inner`), a node
 * that is bypassed hands on what it is given, one that is muted is not there, and Reroute, Primitive and Set / Get are just wires.
 */
internal object ComfyWebForm {
    class Read(
        /** `{"id": {"class_type", "inputs", "_meta": {"title"}, "_out": [names]}}`. */
        val nodes: JSONObject,
        /** What was switched off, by title. */
        val off: List<String>,
        /** How many notes for people it had. */
        val notes: Int,
    )

    class TooBig : Exception("the workflow has too many nodes, or subgraphs inside each other too deep")

    private const val MUTED = 2
    private const val BYPASSED = 4
    private const val MOST = 2000
    private const val DEEP = 12

    private val NOTES = setOf("Note", "MarkdownNote")
    /** Buttons and labels of the page: they make nothing. */
    private val PAGE_ONLY = setOf(
        "Label (rgthree)", "Bookmark (rgthree)", "Fast Groups Muter (rgthree)", "Fast Groups Bypasser (rgthree)", "Fast Muter (rgthree)",
        "Fast Bypasser (rgthree)", "Fast Actions Button (rgthree)", "SetNode",
    )
    private val REROUTES = setOf("Reroute", "Reroute (rgthree)")
    private val WIRES = REROUTES + setOf("PrimitiveNode", "GetNode")
    private val SEEDS = setOf("seed", "noise_seed")
    /** Buttons and players of the page, listed among a node's settings. */
    private val QUIET = setOf("upload", "audioUI", "preview")

    private class Link(val from: String, val fromSlot: Int, val to: String, val toSlot: Int)

    /** Where a wire really comes from: a node's output, or a value that was written down. */
    private sealed interface From {
        class Wire(val id: String, val slot: Int) : From
        class Fixed(val value: Any) : From
    }

    /** One sheet: the workflow itself, or one use of a subgraph, as [self] on the sheet [outer]. */
    private class Sheet(
        val prefix: String, val nodes: List<JSONObject>, val links: Map<String, Link>, val def: JSONObject?, val outer: Sheet?, val self: JSONObject?,
        /** What the subgraph's node says for its own inputs, by name. */
        val said: Map<String, Any>,
        /** …and for the settings of the nodes in it, by node and setting. */
        val set: Map<Pair<String, String>, Any>,
        val depth: Int,
    ) {
        val byId = nodes.associateBy { it.idOf() }
        val entry = def?.optJSONObject("inputNode")?.opt("id")?.toString() ?: "-10"
        val exit = def?.optJSONObject("outputNode")?.opt("id")?.toString() ?: "-20"
        val inner = HashMap<String, Sheet>()
    }

    private fun JSONObject.idOf() = opt("id").toString()
    private fun JSONObject.type() = optString("type")
    private fun JSONObject.items(key: String): List<JSONObject> = optJSONArray(key)?.let { a -> List(a.length()) { a.optJSONObject(it) }.filterNotNull() }.orEmpty()
    private fun JSONObject.link(): String? = opt("link")?.takeIf { it != JSONObject.NULL }?.toString()
    private fun JSONObject.titleOf(): String = optString("title").trim().ifEmpty { type() }
    private fun JSONArray.all(): List<Any> = List(length()) { get(it) }

    /** ⚠ `[id, from, output, to, input, type]` on the sheet itself, objects in a subgraph and in the newer version of the format. */
    private fun links(a: JSONArray?): Map<String, Link> = a?.all().orEmpty().mapNotNull { l ->
        when (l) {
            is JSONArray -> if (l.length() < 5) null else l.get(0).toString() to Link(l.get(1).toString(), l.optInt(2), l.get(3).toString(), l.optInt(4))
            is JSONObject -> l.idOf() to Link(l.opt("origin_id").toString(), l.optInt("origin_slot"), l.opt("target_id").toString(), l.optInt("target_slot"))
            else -> null
        }
    }.toMap()

    fun read(root: JSONObject): Read = Reader(root).read()

    private class Reader(root: JSONObject) {
        private val subgraphs = root.optJSONObject("definitions")?.items("subgraphs").orEmpty().associateBy { it.idOf() }
        private val sheet = Sheet("", root.items("nodes"), links(root.optJSONArray("links")), null, null, null, emptyMap(), emptyMap(), 0)
        private val out = JSONObject()
        private val off = ArrayList<String>()
        private var notes = 0

        fun read(): Read { put(sheet); return Read(out, off, notes) }

        private fun put(s: Sheet) {
            for (n in s.nodes) {
                val type = n.type()
                if (type in NOTES) { notes++; continue }
                if (type in PAGE_ONLY || type in WIRES) continue
                if (n.optInt("mode").let { it == MUTED || it == BYPASSED }) { off += n.titleOf(); continue }
                val sub = into(s, n)
                if (sub != null) { put(sub); continue }
                if (out.length() >= MOST) throw TooBig()
                out.put(s.prefix + n.idOf(), node(s, n))
            }
        }

        private fun node(s: Sheet, n: JSONObject): JSONObject {
            val inputs = LinkedHashMap(values(n))
            for ((at, v) in s.set) if (at.first == n.idOf()) inputs[at.second] = v
            for (i in n.items("inputs")) {
                val name = i.optString("name")
                val link = i.link() ?: continue
                when (val f = from(s, link, 0)) {
                    is From.Wire -> inputs[name] = JSONArray().put(f.id).put(f.slot)
                    is From.Fixed -> inputs[name] = f.value
                    // ⚠ Nothing comes: a setting keeps the value it has of its own.
                    null -> {}
                }
            }
            return JSONObject().put("class_type", n.type()).put("inputs", JSONObject().apply { inputs.forEach { (k, v) -> put(k, v) } })
                .put("_meta", JSONObject().put("title", if (n.optString("title").isBlank()) "" else n.titleOf()))
                .put("_out", JSONArray(n.items("outputs").map { it.optString("name") }))
        }

        // ---- wires ---------------------------------------------------------------------------------------------------------------

        private fun from(s: Sheet, link: String?, hops: Int): From? {
            val l = s.links[link ?: return null] ?: return null
            if (hops > 300) return null
            if (l.from == s.entry && s.def != null) {
                val name = s.def.items("inputs").getOrNull(l.fromSlot)?.optString("name") ?: return null
                s.self!!.items("inputs").firstOrNull { it.optString("name") == name }?.link()?.let { return from(s.outer!!, it, hops + 1) }
                return s.said[name]?.let { From.Fixed(it) }
            }
            return output(s, s.byId[l.from] ?: return null, l.fromSlot, hops + 1)
        }

        private fun output(s: Sheet, n: JSONObject, slot: Int, hops: Int): From? {
            when (n.optInt("mode")) { MUTED -> return null; BYPASSED -> return through(s, n, slot, hops) }
            val type = n.type()
            if (type in REROUTES) return from(s, n.items("inputs").firstOrNull()?.link(), hops)
            if (type == "PrimitiveNode") return n.optJSONArray("widgets_values")?.opt(0)?.takeIf { it != JSONObject.NULL }?.let { From.Fixed(it) }
            if (type == "GetNode") return got(s, n, hops)
            into(s, n)?.let { sub ->
                val l = sub.links.entries.firstOrNull { it.value.to == sub.exit && it.value.toSlot == slot } ?: return null
                return from(sub, l.key, hops)
            }
            return From.Wire(s.prefix + n.idOf(), slot)
        }

        /** ⭐ A bypassed node hands on the input of the output's own type: the one beside it, else the first that is wired. */
        private fun through(s: Sheet, n: JSONObject, slot: Int, hops: Int): From? {
            val want = n.items("outputs").getOrNull(slot)?.opt("type")?.toString() ?: return null
            val ins = n.items("inputs")
            fun fits(i: JSONObject) = i.opt("type")?.toString().let { it == want || it == "*" || want == "*" }
            val i = ins.getOrNull(slot)?.takeIf { fits(it) && it.link() != null } ?: ins.firstOrNull { fits(it) && it.link() != null }
            return from(s, i?.link(), hops)
        }

        /** Get and Set of one name are the two ends of a wire: on this sheet, or on one around it. */
        private fun got(s: Sheet, n: JSONObject, hops: Int): From? {
            val name = n.optJSONArray("widgets_values")?.opt(0)?.toString() ?: return null
            var at: Sheet? = s
            while (at != null) {
                val set = at.nodes.firstOrNull { it.type() == "SetNode" && it.optJSONArray("widgets_values")?.opt(0)?.toString() == name }
                if (set != null) return from(at, set.items("inputs").firstOrNull()?.link(), hops)
                at = at.outer
            }
            return null
        }

        // ---- subgraphs -------------------------------------------------------------------------------------------------------------

        /** The sheet behind [n], where it is a subgraph's node. */
        private fun into(s: Sheet, n: JSONObject): Sheet? {
            val def = subgraphs[n.type()] ?: return null
            return s.inner.getOrPut(n.idOf()) {
                if (s.depth >= DEEP) throw TooBig()
                val said = LinkedHashMap<String, Any>()
                val set = LinkedHashMap<Pair<String, String>, Any>()
                val v = n.optJSONArray("widgets_values")?.all().orEmpty()
                val shown = n.optJSONObject("properties")?.optJSONArray("proxyWidgets")?.all().orEmpty().mapNotNull { p -> (p as? JSONArray)?.takeIf { it.length() >= 2 }?.let { it.get(0).toString() to it.get(1).toString() } }
                    .filterNot { it.second.startsWith("$$") }
                // ⚠ Only where there is a value for each: a file may leave them all to the nodes inside.
                if (shown.isNotEmpty()) {
                    if (v.size == shown.size) for ((at, x) in shown.zip(v)) if (x != JSONObject.NULL) { if (at.first == "-1") said[at.second] = x else set[at] = x }
                } else {
                    val own = def.items("inputs").filter { isSetting(def, it, 0) }.map { it.optString("name") }
                    if (v.size == own.size) for ((name, x) in own.zip(v)) if (x != JSONObject.NULL) said[name] = x
                }
                // What the sheet around says for this node's settings is for the nodes in it.
                for ((at, x) in s.set) if (at.first == n.idOf()) said[at.second] = x
                Sheet("${s.prefix}${n.idOf()}:", def.items("nodes"), links(def.optJSONArray("links")), def, s, n, said, set, s.depth + 1)
            }
        }

        /** Whether an input of a subgraph is a setting, by what it is wired to inside. */
        private fun isSetting(def: JSONObject, input: JSONObject, depth: Int): Boolean {
            if (depth > DEEP) return false
            val slot = def.items("inputs").indexOfFirst { it.optString("name") == input.optString("name") }
            val entry = def.optJSONObject("inputNode")?.opt("id")?.toString() ?: "-10"
            // ⚠ Any of its wires: a prompt goes into a switch and into a text box, and only the second is a setting.
            return links(def.optJSONArray("links")).values.any { l ->
                if (l.from != entry || l.fromSlot != slot) return@any false
                val n = def.items("nodes").firstOrNull { it.idOf() == l.to } ?: return@any false
                val at = n.items("inputs").getOrNull(l.toSlot) ?: return@any false
                at.has("widget") || subgraphs[n.type()]?.let { sub -> sub.items("inputs").firstOrNull { it.optString("name") == at.optString("name") }?.let { isSetting(sub, it, depth + 1) } } == true
            }
        }

        // ---- settings --------------------------------------------------------------------------------------------------------------

        /** ⭐ The settings of [n] by name. The file has them as a bare list; its newer kind says beside it what each is. */
        private fun values(n: JSONObject): Map<String, Any> {
            val v = when (val w = n.opt("widgets_values")) {
                is JSONObject -> return w.keys().asSequence().filter { w.get(it) != JSONObject.NULL }.associateWith { w.get(it) }
                is JSONArray -> w.all()
                else -> return emptyMap()
            }
            val names = n.items("inputs").filter { it.has("widget") }.map { it.optJSONObject("widget")?.optString("name").orEmpty().ifEmpty { it.optString("name") } }
            // ⚠ The node's own list of settings first: the file's names are now and then in another order than its values, and the older
            // kind names only the settings that were made into ports.
            val own = ComfyImport.typeOf(n.type())?.first?.let { t -> Line(v).apply { own(t) } }
            if (own != null && own.done && names.all { it in own.out || it in QUIET }) return own.out
            return Line(v).apply { names.forEach(::take) }.takeIf { names.isNotEmpty() && it.done }?.out ?: own?.out.orEmpty()
        }
    }

    /** A list of values being given their names. */
    private class Line(val v: List<Any>) {
        val out = LinkedHashMap<String, Any>()
        private var k = 0
        val done get() = k == v.size

        fun take(name: String) {
            val x = v.getOrNull(k++) ?: return
            if (x != JSONObject.NULL) out[name] = x
            // ⭐ The knob beside a seed is no input of the node, and is in the list all the same.
            if (name.substringAfterLast('.') in SEEDS && v.getOrNull(k) in ComfyCanvas.CONTROLS) out[ComfyCanvas.CONTROL] = v[k++]
        }

        fun own(t: ComfyCanvasNode) = t.def.inputs.forEach { own("", it) }

        private fun own(under: String, i: In) {
            if (!i.literal) return
            take(under + i.name)
            i.dyn?.get(out[under + i.name]?.toString())?.forEach { own("$under${i.name}.", it) }
        }
    }
}
