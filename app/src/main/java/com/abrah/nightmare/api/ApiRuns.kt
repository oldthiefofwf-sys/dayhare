package com.abrah.nightmare.api

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * ⭐⭐⭐ **What became of the API's work** (`GET /runs/<id>`): every render, and a LoRA download started with `wait`, by its id,
 * while it goes on and after it ends.
 *
 * ⚠⚠ Why (an agent on the phone itself, 2026-12-26): a big picture took longer than its HTTP client waits. The render went on
 * and was saved, but the id of the run was in the answer that never arrived, so the agent sent the same request again and was
 * told 409 until it gave up. Now the id can come first (`"wait": 0`), a 409 names the run that is busy, and a caller that
 * lost its answer finds the run here ([last]).
 *
 * ⚠ In the app's own files as well ([dir]): Android may end the app between two calls. A record that says it is still going
 * when it is read back belongs to a process that is gone, and says so.
 * ⚠ Thread-safe: the render writes while the server's threads read and wait.
 */
class ApiRuns(private val dir: File, why: (Long) -> String? = { null }, private val clock: () -> Long = System::currentTimeMillis) {

    private class Run(val id: String, val kind: String, val startedAt: Long) {
        var state = STARTING
        var flow: String? = null
        var about: String? = null
        var stage: String? = null
        var node: String? = null
        var step = 0L
        var total = 0L
        /** Where the time per step is counted from: the first step seen of this node. */
        var from = 0L
        var fromAt = 0L
        var stepAt = 0L
        var endedAt = 0L
        val warnings = ArrayList<String>()
        val head = ArrayList<String>()
        val tail = ArrayDeque<String>()
        var dropped = 0
        var answer: JSONObject? = null
        val over get() = state !in GOING
    }

    private val lock = Object()
    /** Oldest first. */
    private val runs = LinkedHashMap<String, Run>()
    /** ⚠ Ended by another process: only its file's words are left. */
    private val past = LinkedHashMap<String, JSONObject>()
    /** The callers waiting in [await], the longest first. */
    private val waiting = ArrayDeque<Any>()

    init {
        dir.listFiles().orEmpty().filter { it.name.endsWith(".json") }
            .mapNotNull { f -> runCatching { JSONObject(f.readText()) }.getOrNull()?.let { f to it } }
            .sortedBy { (_, j) -> j.optLong("started_at") }
            .forEach { (f, j) ->
                val id = f.name.removeSuffix(".json")
                if (j.optString("state") in GOING) {
                    val because = why(j.optLong("started_at"))?.let { " ($it)" }.orEmpty()
                    j.put("state", ERROR).put("error", "the app was closed while this ran$because. Start it again")
                    listOf("stage", "next").forEach { j.remove(it) }
                    runCatching { f.writeText(j.toString()) }
                }
                past[id] = j
            }
    }

    /** ⭐ Work [id] has begun. [kind]: [RENDER] or [DOWNLOAD]; [about]: a render's prompt, a download's LoRA. */
    fun begin(id: String, kind: String, flow: String?, about: String?) = synchronized(lock) {
        val r = Run(id, kind, clock())
        r.flow = flow
        r.about = about?.let { if (it.length > ABOUT) it.take(ABOUT) + "…" else it }
        r.stage = if (kind == RENDER) "loading the model" else null
        runs[id] = r
        save(r)
        for (old in (past.keys + runs.keys).toList().dropLast(KEEP)) {
            if (runs[old]?.over == false) continue
            past.remove(old)
            runs.remove(old)
            File(dir, "$old.json").delete()
        }
    }

    /** ⭐ One event of [id]'s run, as the stream has it ([ApiCore.run]). */
    fun note(id: String, name: String, data: JSONObject): Unit = synchronized(lock) {
        val r = runs[id]?.takeIf { !it.over } ?: return
        when (name) {
            "node" -> {
                r.state = RUNNING
                r.node = data.optString("node")
                r.stage = data.optString("type")
                r.step = 0
                r.total = 0
                line(r, "${r.node}: ${r.stage}")
            }
            "progress" -> {
                r.state = RUNNING
                if (r.kind == DOWNLOAD) {
                    r.stage = data.optString("phase").ifEmpty { null }
                    r.step = data.optLong("done")
                    r.total = data.optLong("total")
                    return
                }
                val step = data.optLong("step")
                val now = clock()
                // ⚠ Another node, or a second pass of the same one, starts the count again.
                if (r.total != data.optLong("total") || step < r.step || r.step == 0L) { r.from = step; r.fromAt = now }
                r.step = step
                r.total = data.optLong("total")
                r.stepAt = now
            }
            "done_node" -> {
                line(r, "${data.optString("node")}: ${data.optString("outcome")} in ${data.optLong("ms")} ms ${data.optString("detail")}".trim())
                r.step = 0
                r.total = 0
            }
            "log", "stage" -> line(r, data.optString("text"))
            // ⚠ A warning was a line of the log a moment ago.
            "warn" -> { r.warnings += data.optString("text"); line(r, data.optString("text")) }
        }
    }

    private fun line(r: Run, text: String) {
        val t = withoutPaths(text).trim().take(LINE)
        if (t.isEmpty() || t == (r.tail.lastOrNull() ?: r.head.lastOrNull())) return
        if (r.head.size < LOG) { r.head += t; return }
        r.tail.addLast(t)
        if (r.tail.size > LOG) { r.tail.removeFirst(); r.dropped++ }
    }

    /** ⭐ [id] has ended with [answer], which is what the caller that waits for it gets. */
    fun end(id: String, answer: JSONObject): Unit = synchronized(lock) {
        val r = runs[id]?.takeIf { !it.over } ?: return
        r.endedAt = clock()
        r.answer = answer
        r.state = when {
            !answer.has("error") -> DONE
            answer.optString("error") == "cancelled" -> CANCELLED
            else -> ERROR
        }
        r.stage = null
        save(r)
        lock.notifyAll()
    }

    private fun save(r: Run) {
        runCatching {
            dir.mkdirs()
            File(dir, "${r.id}.json").writeText(told(r, log = true).toString())
        }
    }

    /** ⭐ The render going on now, or null. */
    val current: String? get() = synchronized(lock) { runs.values.lastOrNull { it.kind == RENDER && !it.over }?.id }

    /** ⭐ The newest render, going on or over: what a caller that never got its answer asks for. */
    val last: String? get() = synchronized(lock) {
        runs.values.lastOrNull { it.kind == RENDER }?.id ?: past.entries.lastOrNull { it.value.optString("kind") == RENDER }?.key
    }

    /** ⭐ [id] as it stands ([log]: with its log, which an ended one with an error always has), or null when nothing has that id. */
    fun json(id: String, log: Boolean = false): JSONObject? = synchronized(lock) {
        runs[id]?.let { return told(it, log || it.state == ERROR) }
        past[id]?.let { JSONObject(it.toString()).apply { if (!log && optString("state") != ERROR) remove("log") } }
    }

    /** ⭐ `GET /runs`: the newest first, without logs. */
    fun list(): JSONArray = synchronized(lock) {
        val out = JSONArray()
        for (id in (past.keys + runs.keys).toList().asReversed()) out.put(json(id)!!.apply { remove("log") })
        out
    }

    /** ⭐ One line on [id] for a client that is only listening: what it does, and for how long. */
    fun brief(id: String): String = synchronized(lock) {
        val r = runs[id] ?: return "working"
        val doing = if (r.total > 0) "step ${r.step} of ${r.total}" else r.stage ?: r.state
        "$doing, ${(clock() - r.startedAt) / 1000} s"
    }

    /**
     * ⭐ Waits until [id] is over, [ms] at most. ⚠ At most [WAITERS] at once: each holds one of the server's few threads, and a
     * client that gave up keeps its place until its time is out. The one that waited longest is let go for a new one.
     */
    fun await(id: String, ms: Long): Unit = synchronized(lock) {
        val me = Any()
        waiting.addLast(me)
        while (waiting.size > WAITERS) waiting.removeFirst()
        lock.notifyAll()
        try {
            val end = System.nanoTime() + ms * 1_000_000
            while (me in waiting && runs[id]?.over == false) {
                val left = (end - System.nanoTime()) / 1_000_000
                if (left <= 0) return
                lock.wait(left)
            }
        } finally {
            waiting.remove(me)
        }
    }

    private fun told(r: Run, log: Boolean): JSONObject {
        val o = JSONObject().put("run", r.id).put("kind", r.kind).put("state", r.state)
        r.flow?.let { o.put("flow", it) }
        r.about?.let { o.put(if (r.kind == RENDER) "prompt" else "what", it) }
        o.put("started_at", r.startedAt).put("elapsed_ms", (if (r.over) r.endedAt else clock()) - r.startedAt)
        if (!r.over) {
            r.stage?.let { o.put("stage", it) }
            if (r.kind == DOWNLOAD) {
                if (r.total > 0) o.put("done_bytes", r.step).put("total_bytes", r.total)
            } else if (r.total > 0) {
                o.put("node", r.node ?: "").put("step", r.step).put("total", r.total)
                if (r.step > r.from) {
                    val each = (r.stepAt - r.fromAt) / (r.step - r.from)
                    o.put("step_ms", each).put("eta_ms", each * (r.total - r.step))
                }
            }
            o.put("next", "GET /runs/${r.id}?wait=60")
        }
        o.put("warnings", JSONArray(r.warnings))
        r.answer?.let { a ->
            if (r.kind == DOWNLOAD) {
                if (a.has("error")) o.put("error", a.get("error")) else o.put("result", a)
            } else for (k in a.keys()) if (k != "warnings") o.put(k, a.get(k))
        }
        if (log) {
            val lines = JSONArray(r.head)
            if (r.dropped > 0) lines.put("… ${r.dropped} lines left out …")
            r.tail.forEach { lines.put(it) }
            o.put("log", lines)
        }
        return o
    }

    companion object {
        const val RENDER = "run"
        const val DOWNLOAD = "download"

        const val STARTING = "starting"
        const val RUNNING = "running"
        const val DONE = "done"
        const val ERROR = "error"
        const val CANCELLED = "cancelled"
        private val GOING = setOf(STARTING, RUNNING)

        /** ⚠ More than the results that are kept ([ApiCore.KEEP_RUNS]): one that failed or was stopped has a record and no picture. */
        const val KEEP = 30
        const val WAITERS = 2
        /** The first and the last lines of a log. */
        private const val LOG = 20
        private const val LINE = 300
        private const val ABOUT = 120

        /** ⭐ The longest one call waits. */
        const val MAX_WAIT_S = 300

        /**
         * ⭐ `"wait"` in a request's body: null for the end of the work (what a call without it does, and `true`), or the seconds
         * after which the answer comes with the run's id and state; `false` is 0. Throws a 400 on anything else.
         */
        fun waitOf(o: JSONObject): Int? = when (val w = o.opt("wait")) {
            null, JSONObject.NULL, true -> null
            false -> 0
            else -> (w as? Number ?: w.toString().toDoubleOrNull())?.toDouble()?.takeIf { it >= 0 }?.toInt()?.coerceAtMost(MAX_WAIT_S)
                ?: throw ApiError(400, "\"wait\" is a number of seconds (0 answers at once), not \"$w\"")
        }

        /** ⚠ A line of the app's own log on its way to a caller: a file by its name, never where it is on the phone. */
        fun withoutPaths(text: String): String = PATH.replace(text) { it.value.trimEnd('/').substringAfterLast('/') }
        private val PATH = Regex("(?:file://)?/(?:storage|data|sdcard|mnt|system|vendor)/[^\\s\"'),;]*")
    }
}
