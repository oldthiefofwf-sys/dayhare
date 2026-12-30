package com.abrah.nightmare.api.comfy

import org.json.JSONArray
import org.json.JSONObject

/** ⭐ A node as `GET /object_info` tells it, with what is on this phone as its lists' choices. The chat's agent reads the same ([brief]). */
class ComfyInfo(private val phone: ComfyPhone, private val files: ComfyFiles? = null) {
    fun of(d: NodeDef): JSONObject {
        val required = JSONObject()
        val optional = JSONObject()
        for (i in d.inputs) (if (i.required) required else optional).put(i.name, input(i))
        fun names(r: Boolean) = JSONArray(d.inputs.filter { it.required == r }.map { it.name })
        return JSONObject()
            .put("input", JSONObject().put("required", required).apply { if (optional.length() > 0) put("optional", optional) })
            .put("input_order", JSONObject().put("required", names(true)).apply { if (optional.length() > 0) put("optional", names(false)) })
            .put("is_input_list", false).put("output", JSONArray(d.outputs.map { it.first })).put("output_is_list", JSONArray(d.outputs.map { false })).put("output_name", JSONArray(d.outputs.map { it.second }))
            .put("name", d.cls).put("display_name", d.title).put("description", d.about).put("python_module", "nodes").put("category", d.category).put("output_node", d.output)
            .put("has_intermediate_output", false).put("search_aliases", JSONArray())
    }

    private fun input(i: In): JSONArray {
        val o = JSONObject()
        i.default?.let { o.put("default", it) }
        fun number(v: Double): Any = if (i.type != "INT") v else if (v >= 1.8e19) java.math.BigInteger("18446744073709551615") else v.toLong()
        i.min?.let { o.put("min", number(it)) }
        i.max?.let { o.put("max", number(it)) }
        i.step?.let { o.put("step", number(it)) }
        if (i.multiline) o.put("multiline", true)
        if (i.lazy) o.put("lazy", true)
        if (i.idle) o.put("advanced", true)
        i.tip?.let { o.put("tooltip", it) }
        i.grow?.let { g ->
            val first = g.names?.first() ?: (g.prefix + "1")
            o.put("tooltip", "Any number, each written flat: \"${i.name}.$first\": [\"node id\", 0]")
            o.put("template", JSONObject().put("input", JSONObject().put(if (g.optional) "optional" else "required", JSONObject().put("image", JSONArray().put(i.type).put(JSONObject())))).put("min", g.min)
                .apply { if (g.names != null) put("names", JSONArray(g.names)) else { put("prefix", g.prefix); put("max", g.max) } })
            return JSONArray().put("COMFY_AUTOGROW_V3").put(o)
        }
        i.dyn?.let { d ->
            o.put("tooltip", "The inputs of the choice are written flat beside it, as \"${i.name}.<input>\"")
            o.put("options", JSONArray(d.map { (k, inputs) -> JSONObject().put("key", k).put("inputs", JSONObject().apply {
                for (r in listOf(true, false)) inputs.filter { it.required == r }.takeIf { it.isNotEmpty() || r }?.let { l -> put(if (r) "required" else "optional", JSONObject().apply { l.forEach { put(it.name, input(it)) } }) }
            }) }))
            return JSONArray().put("COMFY_DYNAMICCOMBO_V3").put(o)
        }
        val list = i.options?.invoke(phone) ?: files?.let { i.shown?.invoke(it) }
        return JSONArray().put(if (list != null) JSONArray(list) else i.type).put(o)
    }

    /** ⭐ …in the fewest words that are enough to write one: every token of it is read again with each message of the chat. */
    fun brief(d: NodeDef): JSONObject {
        val all = of(d)
        return JSONObject().put("inputs", all.getJSONObject("input")).put("outputs", JSONArray(d.outputs.mapIndexed { k, (type, name) -> "$k: $name ($type)" }))
            .apply { if (d.about.isNotEmpty()) put("about", d.about); if (d.output) put("ends_a_flow", true) }
    }
}
