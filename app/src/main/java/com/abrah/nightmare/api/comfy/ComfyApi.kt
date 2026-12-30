package com.abrah.nightmare.api.comfy

import com.abrah.nightmare.api.ApiError
import com.abrah.nightmare.api.MiniHttp
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * ⭐⭐⭐ **ComfyUI's own HTTP API**, on the phone's engine: an agent or program written for ComfyUI sends its API-format workflow to
 * `POST /prompt` and reads the result where it always does.
 *
 * | | |
 * |---|---|
 * | `POST /prompt` | a workflow: checked whole, then queued; a 400 names every node that cannot run and what to write instead |
 * | `GET /ws` | the events of the run, over a WebSocket |
 * | `GET`/`POST /queue`, `/history`, `/history/<id>` | what waits, what was made; `clear` and `delete` |
 * | `GET /view`, `POST /upload/image`, `/upload/mask` | the pictures |
 * | `GET /object_info[/<class>]` | the nodes that work HERE, with this phone's models and LoRAs as their choices |
 * | `GET /system_stats`, `/features`, `/embeddings`, `/extensions`, `/api/models[/<folder>]`, `POST /interrupt`, `/free` | |
 *
 * Each is also under `/api/` as in ComfyUI, and under `/comfy/`, where nothing of Nightmare's own is in the way (`/models` alone is
 * Nightmare's list, `/comfy/models` ComfyUI's). ⚠ The token is asked for before any of it, as for every other call.
 */
class ComfyApi(private val phone: ComfyPhone, private val files: ComfyFiles, busy: (() -> Unit) -> Unit = { it() }) {

    private val sockets = ComfySockets { queue.status() }
    private val queue: ComfyQueue = ComfyQueue(phone, files, { e, d, to -> sockets.send(e, d, to) }, { png, to -> sockets.picture(png, to) }, busy)

    /** The call [parts] makes here, its prefix taken off, or null when it is not one of ours. */
    fun mine(parts: List<String>): List<String>? = when {
        parts.firstOrNull() == "comfy" -> parts.drop(1).let { if (it.firstOrNull() == "api") it.drop(1) else it }
        parts.firstOrNull() == "api" -> parts.drop(1)
        parts.firstOrNull() in ROOTS -> parts
        parts.firstOrNull() == "models" && parts.size > 1 -> parts
        else -> null
    }

    fun route(call: List<String>, req: MiniHttp.Request, res: MiniHttp.Response) {
        val get = req.method == "GET"
        val post = req.method == "POST"
        val at = call.firstOrNull().orEmpty()
        val more = call.getOrNull(1)
        fun ok(o: Any) = res.json(200, o.toString())
        when {
            call.isEmpty() && get -> ok(JSONObject().put("app", "nightmare").put("version", phone.version).put("comfyui_api", COMFY).put("nodes", "GET /object_info").put("run", "POST /prompt"))
            at == "ws" && get -> socket(req, res)
            at == "prompt" && get -> ok(queue.status())
            at == "prompt" && post -> prompt(req, res)
            at == "queue" && get -> ok(queue.queue())
            at == "queue" && post -> { body(req).let { b -> if (b.optBoolean("clear")) queue.drop(null); ids(b)?.let(queue::drop) }; empty(res) }
            at == "history" && get && more != null -> ok(queue.history(more))
            at == "history" && get -> ok(queue.history(req.query["max_items"]?.toIntOrNull(), req.query["offset"]?.toIntOrNull() ?: -1))
            at == "history" && post -> { body(req).let { b -> if (b.optBoolean("clear")) queue.forget(null); ids(b)?.let(queue::forget) }; empty(res) }
            at == "interrupt" && post -> { queue.interrupt(body(req).optString("prompt_id").ifBlank { null }); empty(res) }
            at == "free" && post -> { if (queue.remaining() == 0) phone.free(); empty(res) }
            at == "view" && get -> view(req, res)
            at == "upload" && post && (more == "image" || more == "mask") -> ok(upload(req, mask = more == "mask"))
            at == "object_info" && get -> ok(if (more != null) JSONObject().apply { ComfyNodes.ALL[more]?.let { put(more, info(it)) } } else JSONObject().apply { ComfyNodes.ALL.values.forEach { put(it.cls, info(it)) } })
            at == "system_stats" && get -> ok(stats())
            at == "features" && get -> ok(ComfySockets.FEATURES)
            (at == "embeddings" || at == "extensions") && get -> ok(JSONArray())
            at == "models" && get -> ok(models(more))
            at == "jobs" && get -> ok(if (more == null) jobs(req) else job(more) ?: throw ApiError(404, "no job $more"))
            at == "jobs" && post && call.getOrNull(2) == "cancel" -> { queue.drop(setOf(more!!)); ok(JSONObject().put("cancelled", queue.interrupt(more) || queue.state(more) == null)) }
            at in ROOTS || at == "models" || at == "jobs" -> throw ApiError(405, "${req.method} is not allowed on ${req.path}")
            else -> throw ApiError(404, "no such endpoint: ${req.path}. Of ComfyUI's API this phone has ${(ROOTS + "models").joinToString { "/$it" }}")
        }
    }

    /** Stops what runs. True when something did. */
    fun interrupt(): Boolean = queue.interrupt(null)

    fun close() { queue.close(); sockets.close() }

    private fun empty(res: MiniHttp.Response) = res.send(200, "text/plain; charset=utf-8", ByteArray(0))

    private fun body(req: MiniHttp.Request): JSONObject = try {
        req.text().trim().let { if (it.isEmpty() || it == "null") JSONObject() else JSONObject(it) }
    } catch (e: JSONException) {
        throw ApiError(400, "the body is not JSON: ${e.message}")
    }

    private fun ids(b: JSONObject): Set<String>? = b.optJSONArray("delete")?.let { a -> (0 until a.length()).map { a.get(it).toString() }.toSet() }

    // ---- a workflow ----------------------------------------------------------------------------------------------------

    private fun refusal(type: String, message: String, problems: List<Problem> = emptyList(), outputs: List<String> = emptyList()): String {
        val nodes = JSONObject()
        for ((id, list) in problems.filter { it.node != null }.groupBy { it.node!! }) {
            nodes.put(id, JSONObject().put("class_type", list.first().cls ?: JSONObject.NULL).put("dependent_outputs", JSONArray(outputs)).put("errors", JSONArray(list.map { p ->
                JSONObject().put("type", p.type).put("message", p.message).put("details", p.details).put("extra_info", JSONObject().apply {
                    p.input?.let { put("input_name", it) }
                    p.instead?.let { put("use_instead", it) }
                    p.extra.forEach { (k, v) -> if (v != null) put(k, if (v is Collection<*>) JSONArray(v) else v) }
                })
            })))
        }
        val first = problems.firstOrNull()
        return JSONObject().put("error", JSONObject().put("type", type).put("message", message).put("details", first?.details.orEmpty())
            .put("extra_info", JSONObject().apply { if (type == "missing_node_type" && first != null) { put("node_id", first.node); put("class_type", first.cls ?: JSONObject.NULL); put("node_title", first.extra["node_title"] ?: first.cls ?: JSONObject.NULL) } }))
            .put("node_errors", nodes).toString()
    }

    private fun prompt(req: MiniHttp.Request, res: MiniHttp.Response) {
        val b = try {
            JSONObject(req.text())
        } catch (e: JSONException) {
            return res.json(400, refusal("invalid_prompt", "the body is not JSON: ${e.message}"))
        }
        // ⭐ An agent often sends the workflow itself, with no "prompt" around it. It cannot be anything else.
        val bare = !b.has("prompt") && b.keys().asSequence().any { (b.opt(it) as? JSONObject)?.has("class_type") == true }
        val graph = if (bare) b else b.optJSONObject("prompt")
        if (graph == null) {
            val why = if (Planner.isWebFormat(b) || b.optJSONObject("workflow")?.let { Planner.isWebFormat(it) } == true) Planner.WEB_FORMAT
                else "No prompt provided: send {\"prompt\": {\"1\": {\"class_type\": \"…\", \"inputs\": {…}}, …}}"
            return res.json(400, refusal("no_prompt", why))
        }
        val extra = b.optJSONObject("extra_data")?.takeIf { !bare } ?: JSONObject()
        val client = (if (bare) "" else b.optString("client_id")).ifBlank { extra.optString("client_id") }.ifBlank { null }
        val id = (if (bare) "" else b.optString("prompt_id")).ifBlank { null }
        if (id != null && !id.matches(Regex("[A-Za-z0-9_-]{1,64}"))) return res.json(400, refusal("invalid_prompt_id", "prompt_id must be a valid UUID"))
        val planner = Planner(phone, ComfyNodes.ALL, graph).also { it.files = files }
        val plan = try {
            planner.plan()
        } catch (e: Refused) {
            return res.json(400, refusal(e.type, e.message.orEmpty(), e.problems, graph.keys().asSequence().filter { ComfyNodes.ALL[graph.optJSONObject(it)?.optString("class_type")]?.output == true }.toList()))
        }
        val notes = JSONArray(plan.notes.map { it.json() })
        // ⭐ Ours: the check without the run.
        if (!bare && b.optBoolean("check_only")) return res.json(200, JSONObject().put("valid", true).put("node_errors", JSONObject()).put("notes", notes).toString())
        if (client != null) extra.put("client_id", client)
        val item = queue.add(graph, extra, client, id, if (bare || !b.has("number")) null else b.optDouble("number").takeIf { it.isFinite() }, !bare && b.optBoolean("front"), plan)
        res.json(200, JSONObject().put("prompt_id", item.id).put("number", item.json().get(0)).put("node_errors", JSONObject()).put("notes", notes).toString())
    }

    private fun socket(req: MiniHttp.Request, res: MiniHttp.Response) {
        val headers = sockets.accept(req.headers) ?: throw ApiError(400, "this address is a WebSocket: open it with ws://")
        if (!sockets.reserve()) throw ApiError(503, "${ComfySockets.MAX} WebSockets are open already")
        try {
            res.upgrade(headers) { input, out, sock -> sockets.serve(input, out, sock, req.query["clientId"]) { id -> queue.current?.takeIf { it.first == id }?.second } }
        } catch (e: java.io.IOException) {
            sockets.release()
            throw e
        }
    }

    // ---- pictures ------------------------------------------------------------------------------------------------------

    private fun view(req: MiniHttp.Request, res: MiniHttp.Response) {
        val name = req.query["filename"]?.takeIf { it.isNotBlank() } ?: throw ApiError(400, "filename is missing")
        val said = Regex("""^(.*?)\s*\[(input|output|temp)]$""").find(name)
        val type = said?.groupValues?.get(2) ?: req.query["type"]?.ifBlank { null } ?: "output"
        val f = files.file(said?.groupValues?.get(1) ?: name, req.query["subfolder"].orEmpty(), type)
        if (!f.isFile) throw ApiError(404, "no such file: $name in $type")
        res.extra["Content-Disposition"] = "filename=\"${f.name.replace("\"", "").filter { it.code in 32..126 }}\""
        req.query["preview"]?.let { p ->
            val format = p.substringBefore(';').lowercase().takeIf { it == "webp" || it == "jpeg" } ?: "webp"
            val quality = p.substringAfter(';', "90").toIntOrNull()?.coerceIn(1, 100) ?: 90
            return res.send(200, "image/$format", phone.encode(phone.decode(f).let { if (format == "jpeg") Pixels.opaque(it) else it }, format, quality))
        }
        when (req.query["channel"]) {
            "rgb" -> return res.send(200, "image/png", phone.encode(Pixels.opaque(phone.decode(f)), "png"))
            "a" -> return res.send(200, "image/png", phone.encode(phone.decode(f).let { p -> Pixels.withAlpha(Pixels.solid(p.w, p.h, 0), Pixels.channel(p, 24)) }, "png"))
        }
        res.send(200, MIME[f.extension.lowercase()] ?: "application/octet-stream", f.readBytes())
    }

    private fun upload(req: MiniHttp.Request, mask: Boolean): JSONObject {
        val form = ComfyForm.parse(req.headers["content-type"], req.body) ?: throw ApiError(400, "send the picture as multipart/form-data, in the field \"image\"")
        val image = form.files["image"] ?: throw ApiError(400, "no picture in the field \"image\"")
        val over = form.fields["overwrite"]?.lowercase() in setOf("true", "1")
        val type = form.fields["type"]?.ifBlank { null } ?: "input"
        var bytes = image.bytes
        if (mask) {
            // The page's mask editor: the original's colours with the mask as their transparency.
            val ref = form.fields["original_ref"]?.let { runCatching { JSONObject(it) }.getOrNull() }
            val original = ref?.let { files.file(it.optString("filename"), it.optString("subfolder"), it.optString("type").ifBlank { "output" }) }?.takeIf { it.isFile }
                ?: throw ApiError(404, "original_ref names no picture on the phone")
            val drawn = files.dir("temp").let { d -> java.io.File(d, "mask-upload.png").apply { writeBytes(bytes) } }
            bytes = try { phone.encode(Pixels.withAlpha(phone.decode(original), Pixels.channel(phone.decode(drawn), 24)), "png") } finally { drawn.delete() }
        }
        val e = files.upload(bytes, image.name, form.fields["subfolder"].orEmpty(), type, over)
        // ⭐ A video too, for LoadVideo: ComfyUI's page sends both to this one address.
        if (files.file(e.filename, e.subfolder, e.type).let { phone.sizeOf(it) == null && phone.film(it) == null }) {
            files.file(e.filename, e.subfolder, e.type).delete()
            throw ApiError(400, "\"${image.name}\" is not a picture or video this phone can read. Send a PNG, JPEG or WebP, or an MP4")
        }
        return JSONObject().put("name", e.filename).put("subfolder", e.subfolder).put("type", e.type)
    }

    // ---- what there is -------------------------------------------------------------------------------------------------

    internal fun info(d: NodeDef): JSONObject = ComfyInfo(phone, files).of(d)

    private fun models(folder: String?): Any {
        val of = linkedMapOf(
            "checkpoints" to { phone.models().map { it.id } + phone.songModels().filter { it.flash }.map { it.name } }, "diffusion_models" to { (phone.models().filter { it.isDit } + phone.videoModels()).map { it.id } + phone.songModels().filter { !it.flash }.map { it.name } },
            "text_encoders" to { phone.parts(PartKind.CLIP).map { it.name } }, "vae" to { phone.parts(PartKind.VAE).map { it.name } }, "loras" to { phone.loras() },
            "controlnet" to { phone.models().flatMap { phone.controls(it) }.distinct() }, "upscale_models" to { phone.upscalers().map { it.id } }, "embeddings" to { emptyList<String>() },
        )
        if (folder == null) return JSONArray(of.keys)
        return JSONArray((of[mapOf("unet" to "diffusion_models", "clip" to "text_encoders")[folder] ?: folder] ?: throw ApiError(404, "no such folder: $folder. There are ${of.keys.joinToString()}"))())
    }

    private fun stats(): JSONObject {
        val (total, free) = phone.ram()
        return JSONObject().put("system", JSONObject().put("os", "android").put("ram_total", total).put("ram_free", free).put("comfyui_version", COMFY).put("nightmare_version", phone.version)
            .put("python_version", "none").put("pytorch_version", "none").put("embedded_python", false).put("argv", JSONArray()))
            .put("devices", JSONArray().put(JSONObject().put("name", phone.device).put("type", "npu").put("index", 0).put("vram_total", total).put("vram_free", free).put("torch_vram_total", 0).put("torch_vram_free", 0)))
    }

    private fun entry(item: ComfyQueue.Item, done: ComfyQueue.Done?) = JSONObject().put("id", item.id).put("status", queue.state(item.id) ?: "completed").put("priority", item.json().get(0))
        .put("create_time", item.extra.optLong("create_time")).put("outputs_count", done?.outputs?.let { o -> o.keys().asSequence().sumOf { k -> o.getJSONObject(k).let { u -> (u.optJSONArray("images")?.length() ?: 0) + (u.optJSONArray("audio")?.length() ?: 0) } } } ?: 0)

    private fun jobs(req: MiniHttp.Request): JSONObject {
        val want = req.query["status"]?.split(',')?.filter { it.isNotBlank() }?.toSet()
        val all = queue.jobs().map { (i, d) -> entry(i, d) }.filter { want == null || it.getString("status") in want }
        val offset = req.query["offset"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        val limit = req.query["limit"]?.toIntOrNull()?.coerceAtLeast(1) ?: 100
        return JSONObject().put("jobs", JSONArray(all.drop(offset).take(limit))).put("pagination", JSONObject().put("offset", offset).put("limit", limit).put("total", all.size).put("has_more", all.size > offset + limit))
    }

    private fun job(id: String): JSONObject? = queue.jobs().firstOrNull { it.first.id == id }?.let { (i, d) -> entry(i, d).apply { d?.let { put("outputs", it.outputs); put("execution_status", it.status) } } }

    companion object {
        /** The version whose API this follows. */
        const val COMFY = "0.50.0"
        val ROOTS = setOf("prompt", "queue", "history", "interrupt", "free", "view", "upload", "object_info", "system_stats", "features", "embeddings", "extensions", "ws")
        private val MIME = mapOf("png" to "image/png", "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "webp" to "image/webp", "gif" to "image/gif",
            "mp4" to "video/mp4", "m4v" to "video/mp4", "mov" to "video/quicktime", "webm" to "video/webm", "mkv" to "video/x-matroska", "m4a" to "audio/mp4", "flac" to "audio/flac", "mp3" to "audio/mpeg", "opus" to "audio/ogg")
    }
}
