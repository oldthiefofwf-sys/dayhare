package com.abrah.nightmare.api

import android.content.Context
import android.graphics.Bitmap
import com.abrah.nightmare.DownloadNotice
import com.abrah.nightmare.Graph
import com.abrah.nightmare.LoraInstall
import com.abrah.nightmare.LoraLibrary
import com.abrah.nightmare.LoraSources
import com.abrah.nightmare.ModelInstaller
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.Prefs
import com.abrah.nightmare.RunWakeLock
import com.abrah.nightmare.agent.CanvasHost
import com.abrah.nightmare.canvas.CanvasState
import com.abrah.nightmare.canvas.Workflow
import com.abrah.nightmare.canvas.WorkflowStore
import com.abrah.nightmare.canvas.defaultWorkflow
import com.abrah.nightmare.canvas.freeFlowName
import java.io.File

/**
 * ⭐⭐ The Local API's OWN canvas: what the chat's canvas tools edit when a client calls them ([ApiTools]).
 *
 * ⚠⚠ Never the canvas on the phone's screen: the person may be drawing on it, or have the app closed. A client opens a copy
 * of theirs (`new_flow` with `current`), and `save_flow` puts what it built into Saved flows, where they open it.
 *
 * Kept in `filesDir/api/`, so a client's flow outlives a restart of the service. ⚠ `PickedFiles.sweep` reads that folder: a
 * flow opened here may name a picture the person picked.
 */
class ApiCanvas(
    private val ctx: Context,
    private val nodeTypes: () -> Map<String, NodeType>,
) : CanvasHost {

    private val kept = WorkflowStore(File(ctx.filesDir, "api"))
    private val flows get() = WorkflowStore(File(ctx.filesDir, "workflows"))
    private val prefs = ctx.getSharedPreferences("nightmare_api_canvas", Context.MODE_PRIVATE)

    /** ⚠ Read again when it cannot be ([WorkflowStore.load] throws on a cut file): the starter flow, never a dead API. */
    @Volatile private var state: CanvasState =
        CanvasState(runCatching { kept.load(FILE)?.workflow }.getOrNull() ?: defaultWorkflow())

    /** The graph as it was last opened or saved. Null: edited, and restarted since. */
    @Volatile private var baseline: Graph? = state.workflow.graph.takeUnless { prefs.getBoolean(DIRTY, false) }
    @Volatile private var recipe: String? = prefs.getString(RECIPE, null)

    override val types get() = nodeTypes()
    override fun workflow(): Workflow = state.workflow

    override fun flowState(): Pair<String?, Boolean> = ownName() to (baseline != state.workflow.graph)

    /**
     * ⭐ The saved flow this canvas WROTE, while its file is as this canvas left it. ⚠ A flow the person saved, or changed since,
     * is not the canvas's own: saving over it is then asked about on the phone, as over any other.
     */
    private fun ownName(): String? = prefs.getString(NAME, null)?.takeIf { flows.file(it).lastModified() == prefs.getLong(SAVED_AT, -1L) }

    /** ⚠ Never: a render runs on a copy of the flow ([ApiCore.prepare]), and what it made is not drawn on the nodes. */
    override fun rendering() = false

    override fun replace(w: Workflow, recipeId: String?) = synchronized(this) {
        state = CanvasState(w)
        baseline = w.graph
        recipe = recipeId
        prefs.edit().remove(NAME).remove(SAVED_AT).putString(RECIPE, recipeId).apply()
        keep()
    }

    override fun edit(change: (CanvasState) -> CanvasState) = synchronized(this) {
        state = change(state)
        keep()
    }

    override fun save(name: String?): String = synchronized(this) {
        val n = name?.trim()?.takeIf { it.isNotEmpty() } ?: ownName() ?: freeFlowName(recipe, flows.saved().map { it.name })
        flows.validName(n)?.let { throw ApiError(400, "\"$n\" cannot be a flow's name: $it") }
        flows.save(n, state.workflow, types)
        baseline = state.workflow.graph
        prefs.edit().putString(NAME, n).putLong(SAVED_AT, flows.file(n).lastModified()).apply()
        keep()
        n
    }

    private fun keep() {
        kept.save(FILE, state.workflow, types)
        prefs.edit().putBoolean(DIRTY, baseline != state.workflow.graph).apply()
    }

    // ---- the LoRA files ----------------------------------------------------------------------------------------------

    override fun loras(): List<String> = LoraLibrary.installed(ctx)

    override fun deleteLora(name: String) {
        if (LoraLibrary.delete(ctx, name)) LoraLibrary.changedOutside()
    }

    /** ⭐ A `download_lora` is under way, its look-up at the site included. */
    private val fetching = java.util.concurrent.atomic.AtomicBoolean()
    @Volatile private var stop = false

    /** ⭐ `POST /cancel` came during the download. */
    val stopped: Boolean get() = stop

    /** Runs [block] as the one download at a time. ⚠ The latch is taken before the site is asked, so a cancel meets it there too. */
    fun <T> fetching(block: () -> T): T {
        if (!fetching.compareAndSet(false, true)) throw ApiError(409, "a LoRA is downloading already. Try again when it finishes")
        stop = false
        try {
            return block()
        } finally {
            fetching.set(false)
        }
    }

    /** ⭐ Stops the download, if there is one. */
    fun stopFetching(): Boolean = fetching.get().also { if (it) stop = true }

    override fun downloadLora(label: String, version: LoraSources.Version): String? = download(label, version) {}

    /** [downloadLora], telling [progress] how far it is. Null = done, else why not. ⚠ Blocking. */
    fun download(label: String, version: LoraSources.Version, progress: (ModelInstaller.Progress) -> Unit): String? {
        // ⚠ The app's own download has the shade's one row, and would share the connection with this one.
        if (DownloadNotice.live) return "another download is running on the phone. Try again when it finishes"
        RunWakeLock.begin(ctx)
        try {
            var told = 0L
            LoraInstall.install(
                ctx, version, Prefs.civitaiKey.ifBlank { null },
                onProgress = { p ->
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (now - told >= TELL_MS || told == 0L) {
                        told = now
                        RunWakeLock.renew()
                        DownloadNotice.progress(ctx, label, p.phase, p.fraction.takeIf { p.total > 0 })
                        progress(p)
                    }
                },
                isCancelled = { stop },
            )
            LoraLibrary.changedOutside()
            DownloadNotice.done(ctx, label, ok = true)
            return null
        } catch (e: ModelInstaller.Cancelled) {
            DownloadNotice.clear(ctx)
            return "the download was cancelled"
        } catch (e: Exception) {
            val why = ModelInstaller.whyFailed(ctx, e)
            DownloadNotice.done(ctx, label, ok = false, detail = why)
            throw ApiError(502, why)
        } finally {
            RunWakeLock.end()
        }
    }

    // ---- a render is not the canvas's --------------------------------------------------------------------------------

    /** ⚠ [ApiTools] renders this canvas through [ApiCore.run], as `/run` does: with its answer, its events and its cancel. */
    override fun run(): String? = throw ApiError(500, "the API renders with /run")
    override fun cancelRun() { stopFetching() }
    override fun lastRun(): Triple<String?, List<String>, Map<String, Bitmap>> = Triple(null, emptyList(), emptyMap())

    private companion object {
        const val FILE = "canvas"
        const val DIRTY = "dirty"
        const val NAME = "name"
        const val SAVED_AT = "saved_at"
        const val RECIPE = "recipe"
        /** ⚠ Two a second at most: each is an event down the wire and a notification. */
        const val TELL_MS = 500L
    }
}
