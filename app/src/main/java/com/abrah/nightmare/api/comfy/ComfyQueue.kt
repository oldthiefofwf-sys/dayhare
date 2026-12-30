package com.abrah.nightmare.api.comfy

import com.abrah.nightmare.api.ApiError
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * ⭐⭐ ComfyUI's queue: workflows wait their turn, one runs at a time, and what each made stays in the history. [say] carries the events
 * to the WebSocket, to the client that sent the workflow, or to every one when it named none.
 *
 * ⚠ A workflow is planned when it is SENT, so what cannot run is refused at once and never queued ([ComfyApi]).
 */
class ComfyQueue(
    private val phone: ComfyPhone,
    private val files: ComfyFiles,
    private val say: (event: String, data: JSONObject, client: String?) -> Unit,
    private val push: (ByteArray, client: String?) -> Unit,
    /** Around the work of one workflow: the phone kept awake. */
    private val busy: (() -> Unit) -> Unit = { it() },
) {
    class Item(val number: Double, val id: String, val prompt: JSONObject, val extra: JSONObject, val client: String?, val plan: Plan) {
        internal fun light() = Item(number, id, prompt, extra, client, Plan(emptyList(), plan.notes, plan.outputs))

        /** `[number, prompt_id, prompt, extra_data, outputs_to_execute]`, as `/queue` and the history give it. */
        fun json(): JSONArray = JSONArray().put(if (number == Math.rint(number)) number.toLong() else number).put(id).put(prompt).put(extra).put(JSONArray(plan.outputs))
    }

    class Done(val item: Item, val outputs: JSONObject, val status: JSONObject, val meta: JSONObject) {
        fun json(): JSONObject = JSONObject().put("prompt", item.json()).put("outputs", outputs).put("status", status).put("meta", meta)
            .put("notes", JSONArray(item.plan.notes.map { it.json() }))
    }

    private val lock = Object()
    private val waiting = ArrayList<Item>()
    private var running: Item? = null
    private val history = LinkedHashMap<String, Done>()
    private var counter = 0L
    private var closed = false
    @Volatile private var stop = false
    /** The node at work, for a client that connects again half way. */
    @Volatile var current: Pair<String, JSONObject>? = null
        private set

    private val worker = Thread(::work, "nm-comfy").apply { isDaemon = true; start() }

    private fun now() = System.currentTimeMillis()
    fun remaining(): Int = synchronized(lock) { waiting.size + if (running != null) 1 else 0 }
    fun status(): JSONObject = JSONObject().put("exec_info", JSONObject().put("queue_remaining", remaining()))
    private fun tellStatus() = say("status", JSONObject().put("status", status()), null)

    fun add(prompt: JSONObject, extra: JSONObject, client: String?, id: String?, number: Double?, front: Boolean, plan: Plan): Item {
        val item = synchronized(lock) {
            if (closed) throw ApiError(503, "the API is being switched off")
            if (waiting.size >= WAITING_MAX) throw ApiError(429, "$WAITING_MAX workflows are waiting already. Try again when one is done")
            val pid = id ?: UUID.randomUUID().toString()
            if (pid in history || waiting.any { it.id == pid } || running?.id == pid) throw ApiError(400, "the prompt_id $pid was used already")
            val n = number ?: (counter++).toDouble().let { if (front) -it else it }
            extra.put("create_time", now())
            Item(n, pid, prompt, extra, client, plan).also { new ->
                waiting.add(waiting.indexOfFirst { it.number > new.number }.takeIf { it >= 0 } ?: waiting.size, new)
                lock.notifyAll()
            }
        }
        tellStatus()
        return item
    }

    fun queue(): JSONObject = synchronized(lock) {
        JSONObject().put("queue_running", JSONArray(listOfNotNull(running).map { it.json() })).put("queue_pending", JSONArray(waiting.map { it.json() }))
    }

    fun drop(ids: Set<String>?) {
        synchronized(lock) { if (ids == null) waiting.clear() else waiting.removeAll { it.id in ids } }
        tellStatus()
    }

    /** ⭐ Stops the workflow at work, when it is [id] or no id was given. */
    fun interrupt(id: String?): Boolean {
        synchronized(lock) {
            val r = running ?: return false
            if (id != null && r.id != id) return false
            stop = true
        }
        phone.stop()
        return true
    }

    fun history(max: Int?, offset: Int): JSONObject = synchronized(lock) {
        val all = history.entries.toList()
        val from = if (offset < 0) maxOf(0, all.size - (max ?: all.size)) else offset
        JSONObject().apply { all.drop(from).take(max ?: Int.MAX_VALUE).forEach { put(it.key, it.value.json()) } }
    }

    fun history(id: String): JSONObject = synchronized(lock) { JSONObject().apply { history[id]?.let { put(id, it.json()) } } }

    fun forget(ids: Set<String>?) = synchronized(lock) { if (ids == null) history.clear() else ids.forEach { history.remove(it) } }

    /** Where [id] stands, in one word: `pending`, `in_progress`, `completed`, `failed`, `cancelled`, or null. */
    fun state(id: String): String? = synchronized(lock) {
        when {
            running?.id == id -> "in_progress"
            waiting.any { it.id == id } -> "pending"
            else -> history[id]?.let { d -> when { d.status.optBoolean("completed") -> "completed"; d.status.optBoolean("interrupted") -> "cancelled"; else -> "failed" } }
        }
    }

    fun jobs(): List<Pair<Item, Done?>> = synchronized(lock) { listOfNotNull(running).map { it to null } + waiting.map { it to null } + history.values.reversed().map { it.item to it } }

    fun close() {
        synchronized(lock) { closed = true; waiting.clear(); lock.notifyAll() }
        interrupt(null)
        worker.interrupt()
    }

    private fun work() {
        while (true) {
            val item = synchronized(lock) {
                while (waiting.isEmpty() && !closed) try { lock.wait() } catch (e: InterruptedException) { if (closed) return }
                if (closed) return
                waiting.removeAt(0).also { running = it; stop = false }
            }
            val done = try {
                var d: Done? = null
                busy { d = run(item) }
                // ⚠ The plan holds every picture it made: the history keeps the workflow and what was said, not those.
                d!!.let { Done(item.light(), it.outputs, it.status, it.meta) }
            } catch (e: Throwable) {
                // ⚠ Whatever it is, the next workflow has its turn.
                Done(item.light(), JSONObject(), JSONObject().put("status_str", "error").put("completed", false).put("messages", JSONArray()), JSONObject())
            }
            synchronized(lock) {
                history[item.id] = done
                while (history.size > HISTORY_MAX) history.remove(history.keys.first())
                running = null
                current = null
            }
            tellStatus()
            say("executing", JSONObject().put("node", JSONObject.NULL).put("prompt_id", item.id), item.client)
        }
    }

    private fun run(item: Item): Done {
        val messages = JSONArray()
        val outputs = JSONObject()
        val meta = JSONObject()
        val states = LinkedHashMap<String, JSONObject>()
        val executed = ArrayList<String>()
        fun event(name: String, data: JSONObject, keep: Boolean = false) {
            data.put("prompt_id", item.id)
            if (keep) messages.put(JSONArray().put(name).put(JSONObject(data.toString()).put("timestamp", now())))
            say(name, if (keep) data.put("timestamp", now()) else data, item.client)
        }
        fun progress(id: String, value: Int, max: Int, state: String) {
            states[id] = JSONObject().put("value", value.toDouble()).put("max", max.toDouble()).put("state", state).put("node_id", id).put("prompt_id", item.id)
                .put("display_node_id", id).put("parent_node_id", JSONObject.NULL).put("real_node_id", id)
            event("progress_state", JSONObject().put("nodes", JSONObject().apply { states.forEach { (k, v) -> put(k, JSONObject(v.toString())) } }))
        }
        var at: Planned? = null
        val warnings = LinkedHashSet<String>()
        val on = object : RenderEvents {
            override val stopped get() = stop
            override fun warn(text: String) { warnings += text }
            override fun progress(step: Int, total: Int) {
                val n = at ?: return
                // ⚠ A phase without a count: as "0 of 0" it emptied a client's bar.
                if (total <= 0) return
                event("progress", JSONObject().put("value", step).put("max", total).put("node", n.id))
                progress(n.id, step, total, "running")
            }
        }
        val x = Exec(phone, on, files, item.prompt.toString()) { png -> push(png, item.client) }
        fun ended(status: String, completed: Boolean, extra: JSONObject.() -> Unit = {}) =
            Done(item, outputs, JSONObject().put("status_str", status).put("completed", completed).put("messages", messages).apply(extra), meta)
        event("execution_start", JSONObject(), keep = true)
        event("execution_cached", JSONObject().put("nodes", JSONArray()), keep = true)
        try {
            for (n in item.plan.nodes) {
                if (stop) throw ComfyStopped()
                at = n
                val e = JSONObject().put("node", n.id).put("display_node", n.id)
                event("executing", e)
                current = (item.client ?: "") to JSONObject(e.toString())
                progress(n.id, 0, 1, "running")
                val saved = n.run?.let { f -> try { f(x) } catch (t: ComfyStopped) { throw t } catch (t: NodeFailed) { throw t } catch (t: Throwable) { throw NodeFailed(n.id, t) } }
                if (saved != null) {
                    if (saved.ui.length() > 0) {
                        outputs.put(n.id, saved.ui)
                        meta.put(n.id, JSONObject().put("node_id", n.id).put("display_node", n.id).put("parent_node", JSONObject.NULL).put("real_node_id", n.id))
                    }
                    event("executed", JSONObject().put("node", n.id).put("display_node", n.id).put("output", if (saved.ui.length() > 0) JSONObject(saved.ui.toString()) else JSONObject.NULL))
                }
                progress(n.id, 1, 1, "finished")
                executed += n.id
            }
            event("execution_success", JSONObject(), keep = true)
            return ended("success", true) { if (warnings.isNotEmpty()) put("warnings", JSONArray(warnings)) }
        } catch (e: ComfyStopped) {
            event("execution_interrupted", JSONObject().put("node_id", at?.id ?: JSONObject.NULL).put("node_type", at?.cls ?: JSONObject.NULL).put("executed", JSONArray(executed)), keep = true)
            return ended("error", false) { put("interrupted", true) }
        } catch (e: NodeFailed) {
            val failed = item.plan.nodes.firstOrNull { it.id == e.node } ?: at
            val cause = e.cause ?: e
            event(
                "execution_error",
                JSONObject().put("node_id", failed?.id ?: e.node).put("node_type", failed?.cls ?: "").put("executed", JSONArray(executed))
                    .put("exception_message", e.message + "\n").put("exception_type", cause.javaClass.simpleName)
                    .put("traceback", JSONArray(listOf("${failed?.cls} #${failed?.id}: ${e.message}\n")))
                    .put("current_inputs", item.prompt.optJSONObject(e.node)?.optJSONObject("inputs") ?: JSONObject()).put("current_outputs", JSONArray(executed)),
                keep = true,
            )
            return ended("error", false) { if (warnings.isNotEmpty()) put("warnings", JSONArray(warnings)) }
        }
    }

    companion object {
        const val WAITING_MAX = 50
        const val HISTORY_MAX = 100
    }
}
