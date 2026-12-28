package com.abrah.nightmare.api

import android.content.Context
import com.abrah.nightmare.LoraSources
import com.abrah.nightmare.ModelInstaller
import com.abrah.nightmare.agent.AgentTools
import com.abrah.nightmare.agent.CanvasHost
import org.json.JSONArray
import org.json.JSONObject

/**
 * ⭐⭐⭐ **The chat's tools over HTTP** (`GET /tools`, `POST /tools/<name>`): what the in-app agent can do, another agent on the
 * person's network can. ONE implementation, [AgentTools]; what differs is only what has to:
 *
 * | the chat | the API |
 * |---|---|
 * | the canvas on the screen | a canvas of its own ([ApiCanvas]), flow id `api` |
 * | a question in the chat before a delete, a replace or a big download | the same question on the phone ([PhoneAsk]) |
 * | "unsaved changes: save or discard?" | the caller says `unsaved`: nothing of the person's is on that canvas |
 * | `run` presses the app's Run | `run` is `/run` on `api`, with its events, warnings and cancel |
 * | an attached picture | `images`, base64, as `/run` takes them |
 * | LoRAs for the canvas's model | …or for the installed `model` the call names |
 *
 * ⚠ The answers hide where the person's picked files are ([com.abrah.nightmare.agent.PickedForAgent]), as the chat's do: this
 * caller's model is most likely an outside provider's too.
 */
class ApiTools(
    private val ctx: Context,
    private val core: ApiCore,
    private val canvas: ApiCanvas,
    private val askPhone: (question: String, options: List<String>) -> String = PhoneAsk(ctx)::ask,
) {
    init {
        core.ownCanvas = { canvas.workflow() }
    }

    /** ⭐ `GET /tools`: each tool as a function schema (the `tools` array of a chat completion takes it as it is). */
    fun list(): JSONObject {
        val specs = tools(canvas, { _, o -> o.last() }).specs
        for (i in 0 until specs.length()) {
            val f = specs.getJSONObject(i).getJSONObject("function")
            val name = f.getString("name")
            ABOUT[name]?.let { f.put("description", it) }
            val props = f.getJSONObject("parameters").getJSONObject("properties")
            MORE[name]?.forEach { (k, v) -> props.put(k, JSONObject(v.toString())) }
        }
        // ⭐ The API's own, for a caller that lets its model use these tools: `wait` on a run is of no use without it.
        specs.put(JSONObject().put("type", "function").put("function", JSONObject().put("name", STATUS)
            .put("description", "How a render (or a download) started with 'wait' stands: state (starting, running, done, error, cancelled), step and total, and once it is done the result urls. Also finds a run whose answer never arrived: without 'run' it is the newest one.")
            .put("parameters", JSONObject().put("type", "object").put("properties", JSONObject()
                .put("run", str("The run's id. Default: the newest render"))
                .put("wait", JSONObject().put("type", "integer").put("description", "Answer when it ends, or after this many seconds with where it stands (up to ${ApiRuns.MAX_WAIT_S}). Below your own client's time limit"))
                .put("log", JSONObject().put("type", "boolean").put("description", "With the run's log lines, to see why it is slow or failed")))
                .put("required", JSONArray()))))
        return JSONObject().put("tools", specs)
    }

    /**
     * ⭐ [name] called with [args], ready to go: what it returns does the work and gives the answer. ⚠ In two steps, as `/run`:
     * a refusal that is known now is a plain status, before any stream opens. Throws [ApiError].
     */
    fun prepare(name: String, args: JSONObject): (event: (String, JSONObject) -> Unit) -> JSONObject {
        refusals(name, args)
        return when (name) {
            "run" -> {
                val prepared = prepareRun(args);
                { event -> core.run(prepared, event).answer }
            }
            "download_lora" -> { event -> canvas.fetching { call(tools(downloading(event), askPhone), name, args) } }
            "set_params" -> { _ -> synchronized(editing) { setParams(args) } }
            in EDITS -> { _ -> synchronized(editing) { call(tools(canvas, unsaved(args)), name, args) } }
            else -> { _ -> call(tools(canvas, askPhone), name, args) }
        }
    }

    /** ⚠ Known before any work: no such tool, or a request nothing here does. */
    private fun refusals(name: String, args: JSONObject) {
        if (name !in names) throw ApiError(404, "no tool \"$name\". GET /tools lists them")
        // ⚠ Not over the pictures: megabytes of base64 say nothing to a rule about words.
        val words = args.keys().asSequence().filter { it != "images" && it != "videos" }.toList().toTypedArray()
        AgentTools.refusal(JSONObject(args, words))?.let { throw ApiError(403, it) }
    }

    /**
     * ⭐ [name] started with nobody waiting for its end: the id [ApiRuns] has it under. A render, or a LoRA download; every other
     * tool answers at once, or waits for a tap on the phone. Throws [ApiError], as [prepare] does.
     */
    fun start(name: String, args: JSONObject): String = when (name) {
        "run" -> { refusals(name, args); core.start(prepareRun(args)) }
        "download_lora" -> {
            val work = prepare(name, args)
            core.background(listOf("id", "version").mapNotNull { k -> args.optString(k).takeIf { it.isNotBlank() } }.joinToString(" "), work)
        }
        else -> { refusals(name, args); throw ApiError(400, "\"wait\" is for run and download_lora") }
    }

    private fun prepareRun(args: JSONObject): ApiCore.Prepared =
        core.prepare(RunRequest.parse(JSONObject(args.toString()).put("flow", ApiCore.API_CANVAS).toString()))

    /** [prepare]d and done, with no one watching. */
    fun call(name: String, args: JSONObject = JSONObject()): JSONObject = prepare(name, args)({ _, _ -> })

    /** ⭐ `POST /cancel` for a LoRA download. True when there was one. */
    fun cancelDownload(): Boolean = canvas.stopFetching()

    /** ⚠ Reads the canvas, works out the new flow, then writes it: two calls at once would lose one's edit. */
    private val editing = Any()

    private val names: Set<String> by lazy {
        val s = tools(canvas, askPhone).specs
        (0 until s.length()).map { s.getJSONObject(it).getJSONObject("function").getString("name") }.toSet()
    }

    private fun tools(host: CanvasHost, ask: (String, List<String>) -> String, pictures: Map<String, String> = emptyMap()) =
        AgentTools(ctx, core, host, ask, attachments = { pictures }, stopped = { canvas.stopped })

    private fun call(tools: AgentTools, name: String, args: JSONObject): JSONObject {
        val r = tools.call(name, args)
        if (!r.ok) throw ApiError(r.code, r.json.optString("error"))
        return r.json
    }

    /** ⭐ The answer to "save the unsaved changes first?" is the caller's own: the canvas is its scratch, never the person's work. */
    private fun unsaved(args: JSONObject): (String, List<String>) -> String = { question, options ->
        if (AgentTools.DISCARD !in options) askPhone(question, options)
        else when (val v = args.optString("unsaved")) {
            "save" -> AgentTools.SAVE
            "discard" -> AgentTools.DISCARD
            "" -> throw ApiError(409, "the API's canvas has unsaved changes. Send \"unsaved\": \"discard\" to drop them, or \"save\" to keep them as a saved flow first")
            else -> throw ApiError(400, "\"unsaved\" is \"save\" or \"discard\", not \"$v\"")
        }
    }

    /**
     * ⭐ `images` (`{nodeId: base64}`) go in as the chat's attached pictures do: [AgentTools] copies each into the flow's own files.
     * ⭐ Then the frame rule `/run` has ([frameShaped]); in the app the crop editor keeps it.
     */
    private fun setParams(args: JSONObject): JSONObject {
        val sent = JSONObject(args.toString())
        val images = sent.optJSONObject("images") ?: JSONObject()
        sent.remove("images")
        val id = "t" + java.lang.Long.toString(System.nanoTime(), 36)
        try {
            val pictures = HashMap<String, String>()
            if (images.length() > 0) {
                val inputs = sent.optJSONObject("input_images") ?: JSONObject().also { sent.put("input_images", it) }
                for (node in images.keys()) {
                    val ref = "attachment:" + (pictures.size + 1)
                    // ⚠ Named by its place: two node ids can come to one file name ([ApiCore.fileStem]).
                    pictures[ref] = core.upload(id, "p" + pictures.size, images.getString(node))
                    inputs.put(node, ref)
                }
            }
            val said = call(tools(canvas, askPhone, pictures), "set_params", sent)
            sent.remove("input_images")
            val req = RunRequest.parse(sent.put("flow", "current").toString())
            canvas.edit { s -> s.copy(workflow = s.workflow.copy(graph = frameShaped(s.workflow.graph, canvas.types, req, core::photoSize))) }
            return said
        } finally {
            core.dropUploads(id)
        }
    }

    /** The canvas with a download that says how far it is, as `progress` events. */
    private fun downloading(event: (String, JSONObject) -> Unit): CanvasHost = object : CanvasHost by canvas {
        override fun downloadLora(label: String, version: LoraSources.Version): String? =
            canvas.download(label, version) { p: ModelInstaller.Progress ->
                event("progress", JSONObject().put("phase", p.phase).put("done", p.done).put("total", p.total))
            }
    }

    companion object {
        /** ⭐ The one tool the chat has not: [ApiRuns] for a caller that has only tools. */
        const val STATUS = "run_status"

        private val EDITS = setOf("new_flow", "set_workflow", "add_node", "connect", "disconnect", "remove_node")

        /** ⭐ What a tool says of itself where the API's differs from the chat's. */
        private val ABOUT = mapOf(
            "list_models" to "The checkpoints and video models installed on this phone: id, family, native size, recommended steps / cfg / scheduler, features (lora, cn = ControlNet, ip = IP-Adapter), takes_loras, and lora_base (the LoRAs that fit are those with this base in list_loras).",
            "list_flows" to "The flows that can be opened: recipes (comfy_parts, comfy_lora, comfy_i2i, comfy_inpaint, comfy_controlnet, comfy_upscale, comfy_edit, comfy_cutout, comfy_character for pictures, comfy_t2v, comfy_i2v, comfy_h3_ref, comfy_t2v14, comfy_motion for video, comfy_music for a song, of ComfyUI's nodes; those with legacy true are the older ones of the app's own nodes), saved flows (saved:<name>), current (a copy of what is on the phone's own canvas) and api (this API's canvas).",
            "get_canvas" to "The flow on the API's canvas now (not the one on the phone's screen): its name, whether it has unsaved edits, and every node (id, type, wires, params, and the widgets it accepts with types, ranges and options). ComfyUI's nodes are also in 'workflow', in its API format. A param value in brackets like \"(a picked picture)\" means a file is set there; leave that param out when you change others. Call before editing.",
            "set_workflow" to "Replace the API's canvas with a workflow in ComfyUI's API format. It is checked whole: with a mistake in it nothing changes and every mistake is listed. With unsaved edits on the canvas, say what becomes of them in 'unsaved'. clip_name, vae_name and lora_name may be left out: the loader takes the model's own. LoadImage's image: a result url, or leave it out and send the picture with set_params images.",
            "new_flow" to "Replace the API's canvas with a recipe, a saved flow or a copy of the phone's own canvas (current). With unsaved edits there, say what becomes of them in 'unsaved'. Optionally switch its model.",
            "set_params" to "Change the flow on the API's canvas. Shortcuts apply to every sampler that has the setting; 'params' sets any widget of a node by id; 'model' switches every sampler to that model with its recommended settings.",
            "save_flow" to "Save the API's canvas as a flow the person can open in the app. Under the name given, else a free one. Replacing a saved flow is asked about on the phone: the call waits up to ${PhoneAsk.WAIT_MS / 1000} s for a tap.",
            "run" to "Render the flow on the API's canvas. Returns the result urls (GET them), the warnings (a LoRA that was skipped is one) and any error. Takes seconds (SD 1.5) to minutes (SDXL, FLUX.2, a big picture, video): give 'wait' and follow it with $STATUS. Never send it again because an answer did not come: the render goes on; ask $STATUS.",
            "list_loras" to "The LoRA files installed on the phone: name (use it in 'loras'), base (the model family it was trained for), note, and trigger (the words to put in the prompt).",
            "search_loras" to "Search LoRAs online (CivitAI, else Hugging Face) that fit a model. Returns ids and versions for download_lora.",
            "download_lora" to "Download a LoRA found by search_loras onto the phone, and wait for it. One of ${AgentTools.ASK_ABOVE_MB} MB or more is asked about on the phone first.",
            "delete_lora" to "Delete an installed LoRA file. The person is asked on the phone first: the call waits up to ${PhoneAsk.WAIT_MS / 1000} s for a tap.",
        )

        private fun str(d: String) = JSONObject().put("type", "string").put("description", d)
        private val MODEL = "model" to str("An installed model's id from list_models: LoRAs of its family. Default: the model on the API's canvas")

        private val WAIT = "wait" to JSONObject().put("type", "integer").put("description",
            "Seconds to wait for the end; then the answer has the run's id and state, and $STATUS follows it. 0 answers at once. Keep it below your own client's time limit. Without it the answer comes at the end, however long that is")

        private val UNSAVED = "unsaved" to str("What becomes of unsaved edits on the API's canvas: discard, or save (as a saved flow, under a free name)").put("enum", JSONArray(listOf("discard", "save")))

        /** ⭐ The params only the API's tools take. */
        private val MORE = mapOf(
            "new_flow" to mapOf(UNSAVED),
            "set_workflow" to mapOf(UNSAVED),
            "set_params" to mapOf(
                "input_images" to JSONObject().put("type", "object").put("description", "{imageNodeId: resultUrl}. Put an earlier result (/results/<run>/<file>) into an image node"),
                "images" to JSONObject().put("type", "object").put("description", "{imageNodeId: base64}. Put a picture of yours into an image node"),
            ),
            "search_loras" to mapOf(MODEL),
            "download_lora" to mapOf(MODEL, WAIT),
            "run" to mapOf(WAIT),
        )
    }
}
