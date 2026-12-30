package com.abrah.nightmare.api

import android.content.Context
import com.abrah.nightmare.BuildConfig
import com.abrah.nightmare.HarnessOps
import com.abrah.nightmare.RunLock
import org.json.JSONObject

/**
 * ⭐⭐⭐ **The Nightmare API** (`docs/AGENT-API.md` §3): the app's FLOWS over HTTP, run by the
 * same [HarnessOps.runWorkflow] as the Run button — the third front end on one command layer.
 *
 * | | |
 * |---|---|
 * | `GET /info` | identity, version, whether it is rendering — the one call with no token |
 * | `GET /models` | installed checkpoints: id, family, native size, recipe, features |
 * | `GET /flows` | the recipes, the saved flows and `current` (the canvas autosave) |
 * | `GET /flows/<id>` | a flow's nodes with every widget's schema — what [RunRequest] may set |
 * | `POST /run` | [RunRequest]; JSON at the end, or server-sent events with `"stream": true`, or the run's id with `"wait": 0` |
 * | `GET /runs`, `/runs/<id>`, `/runs/last` | [ApiRuns]: how far a run is, and what it made; `?wait=60` answers when it ends |
 * | `GET /results/<run>/<file>` | a result picture or clip |
 * | `POST /cancel` | stops the API's render, and its LoRA download |
 * | `GET /loras` | the installed LoRAs: file name, base model, note, trigger words |
 * | `GET /tools`, `POST /tools/<name>` | the chat's tools ([ApiTools]): LoRAs found, downloaded and deleted, a flow built node by node |
 * | `POST /describe` | [DescribeRequest]: a question about a picture, answered by the vision model (also `/vlm`) |
 * | `/sdapi/v1/…` | Automatic1111's txt2img, sd-models, options, samplers, progress ([A1111]) |
 * | `/prompt`, `/ws`, `/history`…, and all of it under `/comfy/` | ComfyUI's own API and workflows ([comfy.ComfyApi]) |
 *
 * ⚠ The HTTP shell only: every command is [ApiCore]'s, which the in-app agent calls too.
 * ⚠ Its own [HarnessOps] (and so its own picture store); the backend process is shared.
 */
class NightmareApi(private val ctx: Context) {

    /** ⚠ Filled in once [core] is there: its [HarnessOps] is made with the sink below first. */
    @Volatile private var said: (String) -> Unit = {}

    val core = ApiCore(
        ctx,
        HarnessOps(ctx, object : HarnessOps.Sink {
            override fun say(text: String, bad: Boolean) {
                if (bad) android.util.Log.w(TAG, text) else android.util.Log.i(TAG, text)
                // ⭐ While a model loads these are the only words there are.
                said(text)
            }
        }),
        holder = "api",
    ).also { said = it::said }

    /** ⭐ Automatic1111's calls ([A1111]), for apps that speak only that (Layla). */
    private val a1111 = A1111(core) { comfy.interrupt(); core.cancel() }

    /** ⭐ The chat's tools ([ApiTools]), on a canvas of the API's own. */
    private val tools = ApiTools(ctx, core, ApiCanvas(ctx, core.ops::nodeTypes))

    /** ⭐ ComfyUI's calls ([comfy.ComfyApi]), with an [ApiCore] of their own: the queue's pictures never push out a caller's of `/run`. */
    private val comfy = ApiCore(
        ctx,
        HarnessOps(ctx, object : HarnessOps.Sink {
            override fun say(text: String, bad: Boolean) {
                if (bad) android.util.Log.w(TAG, text) else android.util.Log.i(TAG, text)
            }
        }),
        holder = com.abrah.nightmare.api.comfy.PhoneComfy.HOLDER,
    ).let { own -> com.abrah.nightmare.api.comfy.ComfyApi(com.abrah.nightmare.api.comfy.PhoneComfy(ctx, own), com.abrah.nightmare.api.comfy.ComfyFiles(java.io.File(ctx.filesDir, "comfy"))) { work ->
        // The screen is usually off: awake from the first node to the last, the picture work between two renders too.
        com.abrah.nightmare.RunWakeLock.begin(ctx)
        try { work() } finally { com.abrah.nightmare.RunWakeLock.end() }
    } }

    fun handle(req: MiniHttp.Request, res: MiniHttp.Response) {
        try {
            if (corsPreflight(req, res, ApiSettings.cors(ctx))) return
            route(req, res)
        } catch (e: ApiError) {
            if (!res.started) res.json(e.code, e.json())
        }
    }

    /**
     * ⭐ Does [req] carry the token? ONE check, made by [route] and, on the headers alone, by [MiniHttp] before it
     * reads a big body ([MiniHttp.OPEN_BODY]).
     */
    fun authorized(req: MiniHttp.Request): Boolean {
        val all = req.path.trim('/').split('/').filter { it.isNotEmpty() }
        val inPath = all.getOrNull(1)?.takeIf { all.first() == "t" }
        return ApiSettings.matches(ApiSettings.token(ctx), req.headers["authorization"], inPath ?: req.query["token"])
    }

    private fun route(req: MiniHttp.Request, res: MiniHttp.Response) {
        if (req.path == "/info" && req.method == "GET") return res.json(200, info().toString())
        val all = req.path.trim('/').split('/').filter { it.isNotEmpty() }
        // ⭐ `/t/<token>/…`: the token in the address, for an app with no header or password field that appends its
        // own paths to the address it was given (an A1111 client's `/sdapi/v1/txt2img`), where `?token=` would break.
        val inPath = all.getOrNull(1)?.takeIf { all.first() == "t" }
        val parts = if (inPath != null) all.drop(2) else all
        if (!authorized(req)) throw ApiError(401, "a token is needed: Settings → Advanced → API on the phone")
        if (a1111.handles(parts)) return a1111.route(req.method, parts, req::text, res)
        // ⭐ ComfyUI's. ⚠ `GET /models` alone stays this API's own list; ComfyUI's is `/comfy/models` or `/api/models`.
        comfy.mine(parts)?.let { return comfy.route(it, req, res) }
        // ⚠ A tester's Layla POSTed its txt2img body to "/" with a valid token (2026-10-19): the base URL as typed.
        if (req.method == "POST" && parts.isEmpty()) return a1111.route("POST", A1111.TXT2IMG, req::text, res)
        when {
            req.method == "GET" && parts == listOf("models") -> res.json(200, core.models().toString())
            req.method == "GET" && parts == listOf("flows") -> res.json(200, core.flows().toString())
            req.method == "GET" && parts.size == 2 && parts[0] == "flows" -> res.json(200, core.flowSchema(parts[1]).toString())
            req.method == "POST" && parts == listOf("run") -> run(RunRequest.parse(req.text()), res)
            req.method == "POST" && parts == listOf("cancel") -> {
                val download = tools.cancelDownload()
                val workflow = comfy.interrupt()
                res.json(200, core.cancel().apply { if (download || workflow) put("cancelled", true) }.toString())
            }
            req.method == "GET" && parts == listOf("runs") -> res.json(200, JSONObject().put("runs", runs.list()).toString())
            req.method == "GET" && parts.size == 2 && parts[0] == "runs" ->
                res.json(200, status(parts[1], req.query["wait"]?.let { ApiRuns.waitOf(JSONObject().put("wait", it)) } ?: 0, req.query["log"] !in setOf(null, "0", "false")).toString())
            req.method == "GET" && parts == listOf("loras") -> res.json(200, tools.call("list_loras").toString())
            req.method == "GET" && parts == listOf("tools") -> res.json(200, tools.list().toString())
            req.method == "POST" && parts.size == 2 && parts[0] == "tools" -> tool(parts[1], req.text(), res)
            req.method == "POST" && (parts == listOf("describe") || parts == listOf("vlm")) ->
                res.json(200, core.describe(DescribeRequest.parse(req.text())).toString())
            req.method == "GET" && parts.size == 3 && parts[0] == "results" -> {
                val f = core.resultFile(parts[1], parts[2])
                res.send(200, if (f.name.endsWith(".mp4")) "video/mp4" else "image/png", f.readBytes())
            }
            parts.isEmpty() || parts[0] !in setOf("models", "flows", "run", "runs", "cancel", "results", "loras", "tools", "describe", "vlm") ->
                throw ApiError(404, "no such endpoint: ${req.path}")
            else -> throw ApiError(405, "${req.method} is not allowed on ${req.path}")
        }
    }

    private fun info() = JSONObject()
        .put("app", "nightmare")
        .put("version", BuildConfig.VERSION_NAME)
        .put("api", API_VERSION)
        .put("comfyui", com.abrah.nightmare.api.comfy.ComfyApi.COMFY)
        .put("busy", RunLock.heldBy != null)

    private fun run(req: RunRequest, res: MiniHttp.Response) {
        // ⚠ Checked before the stream opens, so a refusal is a plain status, not an event.
        val prepared = core.prepare(req)
        if (req.wait != null) return answerStarted(core.start(prepared), req.wait, res)
        answerRun(req.stream, res, ::beat) { event -> core.run(prepared, event).answer }
    }

    private val runs: ApiRuns get() = core.runs!!

    /** ⭐ `GET /runs/<id>` and the tool `run_status`: [id] (or `last`) as it stands, at its end or after [wait] seconds. */
    private fun status(id: String, wait: Int, log: Boolean): JSONObject {
        val run = if (id == "last") runs.last ?: throw ApiError(404, "nothing has run yet") else id
        if (wait > 0) runs.await(run, wait * 1000L)
        return runs.json(run, log) ?: throw ApiError(404, "no run \"$run\". GET /runs lists them; the newest ${ApiRuns.KEEP} are kept")
    }

    /** ⭐ The answer to `"wait"`: the run as `GET /runs/<id>` has it, 202 while it goes on. */
    private fun answerStarted(id: String, wait: Int, res: MiniHttp.Response) {
        val now = status(id, wait, log = false).put("status", "/runs/$id")
        res.json(if (now.has("next")) 202 else if (now.has("error")) 500 else 200, now.toString())
    }

    private fun beat(): String = runs.current?.let { "still working on $it: ${runs.brief(it)}" } ?: "still working"

    /** ⭐ The API is being switched off ([ApiService]). */
    fun stop() {
        core.stop()
        // ⭐ The workflows: what waits is dropped, what runs is stopped, the WebSockets end. ⚠ Off the main thread, for the sockets.
        Thread({ comfy.close() }, "nm-comfy-close").start()
    }

    /** ⭐ `POST /tools/<name>`: the tool's params as the body, and `"stream": true` for its events, as `/run` has. */
    private fun tool(name: String, body: String, res: MiniHttp.Response) {
        val args = try {
            JSONObject(body.ifBlank { "{}" })
        } catch (e: org.json.JSONException) {
            throw ApiError(400, "the body is not JSON: ${e.message}")
        }
        val stream = args.optBoolean("stream", false)
        args.remove("stream")
        if (name == ApiTools.STATUS) {
            return res.json(200, status(args.optString("run").ifBlank { "last" }, ApiRuns.waitOf(args) ?: 0, args.optBoolean("log", false)).toString())
        }
        val wait = ApiRuns.waitOf(args)
        args.remove("wait")
        if (wait != null) {
            if (stream) throw ApiError(400, "give \"stream\" or \"wait\", not both")
            return answerStarted(tools.start(name, args), wait, res)
        }
        val work = tools.prepare(name, args)
        answerRun(stream, res, ::beat, render = work)
    }

    companion object {
        const val API_VERSION = 1

        /** ⭐ How often a stream says that it is alive. */
        const val BEAT_MS = 10_000L
        private const val TAG = "NmApi"

        /**
         * ⭐ A `/run`'s answer: JSON at the end, or the events then `done` or `error`.
         * ⚠ local-api-5: only an [ApiError] became an `error` event. A full disk while the results were saved, or any
         * other throw, ended a stream with no last event and no reason. Without a stream it is still a 500 ([MiniHttp]).
         */
        internal fun answerRun(
            stream: Boolean, res: MiniHttp.Response, beat: () -> String = { "still working" }, everyMs: Long = BEAT_MS,
            render: ((String, JSONObject) -> Unit) -> JSONObject,
        ) {
            val sse = if (stream) res.sse() else null
            // ⭐ A model loads for a minute with nothing to say, and a step of a big picture takes as long: a line all the same.
            val beats = sse?.let { s ->
                Thread({
                    try {
                        while (!s.gone) {
                            Thread.sleep(everyMs)
                            s.comment(beat())
                        }
                    } catch (e: InterruptedException) { /* the answer is out */ }
                }, "nm-api-beat").apply { isDaemon = true; start() }
            }
            val answer = try {
                render { name, data -> sse?.event(name, data.toString()) }
            } catch (e: Throwable) {
                if (sse == null) throw e
                (e as? ApiError)?.let { JSONObject(it.json()) } ?: JSONObject().put("error", e.message ?: e.javaClass.simpleName)
            } finally {
                beats?.interrupt()
            }
            if (sse != null) sse.event(if (answer.has("error")) "error" else "done", answer.toString())
            else res.json(if (answer.has("error")) 500 else 200, answer.toString())
        }

        /**
         * ⭐ "Allow browser pages" ([ApiSettings.cors]): the CORS headers on this answer, and true when [req] was a
         * preflight, answered here with 204 before the token check (a browser sends no `Authorization` with it).
         * Off: nothing changes, and an `OPTIONS` meets the token check like any call.
         */
        fun corsPreflight(req: MiniHttp.Request, res: MiniHttp.Response, cors: Boolean): Boolean {
            if (!cors) return false
            res.extra.putAll(ApiSettings.CORS_HEADERS)
            if (req.method != "OPTIONS") return false
            res.send(204, "text/plain", ByteArray(0))
            return true
        }
    }
}
