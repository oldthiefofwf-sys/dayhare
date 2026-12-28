package com.abrah.nightmare.api

import com.abrah.nightmare.Graph
import com.abrah.nightmare.LoraSpec
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.ModelSpec
import com.abrah.nightmare.Node
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.Order
import com.abrah.nightmare.SelectedModel
import com.abrah.nightmare.Source
import com.abrah.nightmare.api.comfy.ComfyCanvas
import com.abrah.nightmare.api.comfy.ComfyCanvasNode
import com.abrah.nightmare.api.comfy.ComfySamplers
import com.abrah.nightmare.canvas.comfyPointedAt
import com.abrah.nightmare.canvas.comfyPromptKey
import com.abrah.nightmare.canvas.comfyPrompts
import com.abrah.nightmare.topoSort

/**
 * ⭐ `/run`'s and the chat's shortcuts (`prompt`, `steps`, `loras`…) on a flow of ComfyUI's nodes: each goes to the node ComfyUI has for it.
 * ⚠ Pure. What nothing in the flow takes is refused by name, as [applyOverrides] does: a caller cannot see a setting that was dropped.
 */
internal object ComfyOverrides {
    private fun Node.isComfy(vararg cls: String) = cls.any { type == ComfyCanvas.PREFIX + it }

    fun model(g: Graph, spec: ModelSpec): Graph = comfyPointedAt(g, spec).entries.fold(g) { c, (id, p) -> c.withParams(id, p) }

    /** The model the flow's loader names; the selected one where nothing is chosen, as the list starts there. Null: it loads none. */
    fun modelOf(g: Graph): ModelSpec? {
        val n = g.nodes.firstOrNull { it.isComfy("UNETLoader", "CheckpointLoaderSimple") } ?: return null
        val said = n.params["unet_name"]?.ifBlank { null } ?: n.params["ckpt_name"]?.ifBlank { null } ?: return SelectedModel.spec
        return ModelCatalog.byId(said)
    }

    /** Null: it has no text node a sampler reads. */
    fun prompts(g: Graph, prompt: String?, negative: String?): Graph? {
        val (yes, no) = comfyPrompts(g)
        if (yes == null && no == null) return null
        if (prompt != null && yes == null) throw ApiError(400, "no CLIPTextEncode of this flow is a sampler's positive")
        if (negative != null && no == null) throw ApiError(400, "this flow has no negative prompt of its own (at cfg 1 the model reads none)")
        var out = g
        if (prompt != null) out = out.withParam(yes!!.id, comfyPromptKey(yes), prompt)
        if (negative != null) out = out.withParam(no!!.id, comfyPromptKey(no), negative)
        return out
    }

    /** [g] with the shortcut [k] set to [v]; null when none of its nodes has it. */
    fun knob(g: Graph, types: Map<String, NodeType>, k: String, v: String): Graph? {
        fun having(key: String) = g.nodes.filter { n -> ComfyCanvas.of(n.type)?.input(key)?.literal == true && key !in n.inputs }
        fun set(to: List<Node>, key: String, value: String): Graph? =
            to.ifEmpty { null }?.fold(g) { c, n -> c.withParam(n.id, key, checked(types.getValue(n.type), n.id, key, value)) }
        return when (k) {
            "seed" -> {
                // ⭐ 0 is "another every run" to every other flow of the app; a seed that is given stays.
                val rolls = v.trim().toDoubleOrNull()?.let { it <= 0 } == true
                val takers = g.nodes.filter { n -> ComfyCanvas.of(n.type)?.seedInput?.let { it !in n.inputs } == true }
                takers.ifEmpty { null }?.fold(g) { c, n ->
                    val key = ComfyCanvas.of(n.type)!!.seedInput!!
                    val seed = if (rolls) (1 + (Math.random() * (Int.MAX_VALUE - 1)).toLong()).toString() else checked(types.getValue(n.type), n.id, key, v)
                    c.withParams(n.id, mapOf(key to seed, ComfyCanvas.CONTROL to if (rolls) "randomize" else "fixed"))
                }
            }
            "steps", "cfg" -> set(having(k), k, v)
            // ⚠ With two passes, the one that redraws: the first starts from nothing and would leave noise.
            "denoise" -> having(k).let { all -> set(all.filter { n -> (n.params[k]?.toDoubleOrNull() ?: 1.0) < 1.0 }.ifEmpty { all.takeLast(1) }, k, v) }
            "scheduler" -> {
                // ⚠ KSampler's own list of samplers goes by the models installed; here any the engine has will do, and the run says if THIS model lacks it.
                val samplers = ComfySamplers.samplers(com.abrah.nightmare.Family.entries)
                fun listed(key: String) = having(key).filter { n -> v in if (key == "sampler_name") samplers else ComfyCanvas.of(n.type)!!.input(key)!!.let(ComfyCanvas::fixed).orEmpty() }
                set(listed("scheduler"), "scheduler", v) ?: set(listed("sampler_name"), "sampler_name", v)
                    ?: having("scheduler").firstOrNull()?.let { n -> throw ApiError(400, "\"scheduler\" on \"${n.id}\" must be one of ${ComfyCanvas.fixed(ComfyCanvas.of(n.type)!!.input("scheduler")!!).orEmpty().joinToString()}") }
            }
            "width", "height" -> set(having(k).filter(::sizes), k, v)
            "aspect" -> {
                val (a, b) = v.split(':', '/', 'x').mapNotNull { it.trim().toDoubleOrNull() }.takeIf { it.size == 2 } ?: throw ApiError(400, "\"aspect\" is written 3:4")
                val at = having("width").filter(::sizes).ifEmpty { return null }
                at.fold(g) { c, n ->
                    fun now(key: String) = (n.params[key] ?: ComfyCanvas.of(n.type)!!.widgets.first { it.name == key }.default)?.toLongOrNull() ?: 1024L
                    val (w, h) = shapeOf(a, b, now("width") * now("height")) ?: throw ApiError(400, "\"aspect\" is written 3:4")
                    c.withParams(n.id, mapOf("width" to w.toString(), "height" to h.toString()))
                }
            }
            "loras" -> loras(g, LoraSpec.parse(v))
            else -> null
        }
    }

    private fun sizes(n: Node) = n.isComfy("EmptyLatentImage", "EmptySD3LatentImage", "EmptyFlux2LatentImage", "Flux2Scheduler", "EmptyHunyuanLatentVideo", "Wan22ImageToVideoLatent", "WanImageToVideo", "Wan22FunControlToVideo", "MiniMaxH3ImageToVideo", "MiniMaxH3ReferenceToVideo")

    /**
     * ⭐ [g] with exactly [want] between its model loader and what reads the model: the Load LoRA nodes that are there are set first, more
     * come after them, and one too many goes, its wires joined. Null: it loads no model.
     */
    fun loras(g: Graph, want: List<LoraSpec.Entry>): Graph? {
        val loader = g.nodes.firstOrNull { it.isComfy("UNETLoader", "CheckpointLoaderSimple") } ?: return null
        val had = ((topoSort(g) as? Order.Ok)?.nodes ?: g.nodes).filter { it.isComfy("LoraLoaderModelOnly", "LoraLoader") }
        var out = g
        for ((n, w) in had.zip(want)) {
            val strength = LoraSpec.number(w.strength)
            out = out.withParams(n.id, mapOf("lora_name" to w.name, "strength_model" to strength) + if (n.isComfy("LoraLoader")) mapOf("strength_clip" to strength) else emptyMap())
        }
        for (n in had.drop(want.size)) out = without(out, n.id)
        var last = Source(had.getOrNull(minOf(had.size, want.size) - 1)?.id ?: loader.id, "MODEL")
        for (w in want.drop(had.size)) {
            val id = out.freeId("Load LoRA")
            val from = last
            out = out.copy(nodes = out.nodes.map { n -> n.copy(inputs = n.inputs.mapValues { (_, s) -> if (s.node == from.node && (s.port ?: "MODEL") == "MODEL") Source(id, "MODEL") else s }) } +
                Node(id, ComfyCanvas.PREFIX + "LoraLoaderModelOnly", mapOf("lora_name" to w.name, "strength_model" to LoraSpec.number(w.strength)), mapOf("model" to from)))
            last = Source(id, "MODEL")
        }
        return out
    }

    /** [g] less the LoRA node [id]: what read it reads what it read. */
    private fun without(g: Graph, id: String): Graph {
        val n = g.byId[id] ?: return g
        fun past(s: Source) = if (s.node != id) s else n.inputs[if (s.port == "CLIP") "clip" else "model"]
        return g.copy(nodes = g.nodes.filter { it.id != id }.map { m -> m.copy(inputs = m.inputs.mapNotNull { (k, s) -> past(s)?.let { k to it } }.toMap()) })
    }
}
