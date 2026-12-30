package com.abrah.nightmare.create

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import com.abrah.nightmare.Forming
import com.abrah.nightmare.FormingRun
import com.abrah.nightmare.HarnessViewModel
import com.abrah.nightmare.LoraLibrary
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.ModelSpec
import com.abrah.nightmare.Outcome
import com.abrah.nightmare.R
import com.abrah.nightmare.Res
import com.abrah.nightmare.SelectedModel
import com.abrah.nightmare.api.ApiCore
import com.abrah.nightmare.canvas.RunLogState
import com.abrah.nightmare.canvas.RunProgress
import com.abrah.nightmare.previewImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * ⭐⭐ The text-to-image page's state: its [form], kept between starts, and what its Generate is making.
 * ⚠ It renders through the same latch, engine and executor as a Run on the nodes ([HarnessViewModel.run]), one at a time.
 * Every picture is kept in the gallery with the graph that made it, as WebUI writes each one to its outputs folder.
 */
class CreateSession internal constructor(private val vm: HarnessViewModel) {
    private val ctx get() = vm.getApplication<android.app.Application>()
    private val store by lazy { ctx.getSharedPreferences("create", android.content.Context.MODE_PRIVATE) }

    /** One picture made: its id in the picture store and in [com.abrah.nightmare.canvas.Result.imageId], and what made it. */
    class Shot(val imageId: String, val seed: Long, val width: Int, val height: Int)

    var form by mutableStateOf(CreateForm())
        private set
    private var opened = false

    /** ⭐ Of the last Generate, in order; [shown] is the one on the page. */
    var shots by mutableStateOf<List<Shot>>(emptyList())
        private set
    var shown by mutableStateOf(0)
        private set

    /** The picture forming, or null when none is. */
    var frame by mutableStateOf<Bitmap?>(null)
        private set
    /** ⭐ What the run is at, in the run bar's own terms, so both pages count and estimate alike ([RunLogState.fraction]). */
    var progress by mutableStateOf(RunLogState())
        private set
    /** Which picture of how many. */
    var turn by mutableStateOf(1 to 1)
        private set
    var generating by mutableStateOf(false)
        private set
    /** Drawing the picture over for Hires. fix. */
    var secondPass by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    /** What this page would have run when a download was asked for instead ([HarnessViewModel.missingModel]). */
    var wantsModel by mutableStateOf(false)
        internal set

    val spec: ModelSpec? get() = ModelCatalog.byId(form.model)
    val lastSeed: Long? get() = shots.getOrNull(shown)?.seed

    // ---- the form --------------------------------------------------------------------------------------------------

    /** ⭐ The page is up: the form as it was left, on a model that is on the phone. ⚠ Again whenever the installed ones change. */
    fun open() {
        if (!opened) {
            opened = true
            CreateForm.fromJson(store.getString(FORM, null))?.let { form = it }
        }
        val here = models()
        if (here.none { it.id == form.model }) {
            val next = here.firstOrNull { it.id == SelectedModel.id } ?: here.firstOrNull() ?: return
            choose(next)
        }
    }

    /** The image models on this phone, a background remover's and the video ones left out. */
    fun models(): List<ModelSpec> = ModelCatalog.all.filter { it.installed(ctx) && draws(it) }

    fun sizes(spec: ModelSpec): List<Res> = SelectedModel.resolutionsOf(ctx, spec).ifEmpty { listOf(spec.native) }
    fun takesLoras(spec: ModelSpec): Boolean = ApiCore.takesLoras(spec)
    fun installedLoras(): List<String> = LoraLibrary.installed(ctx)

    fun choose(spec: ModelSpec) {
        val was = this.spec
        if (was?.id == spec.id) return
        edit { if (it.model.isEmpty()) CreateForm.start(spec).copy(prompt = it.prompt.ifBlank { spec.starterPrompt }) else it.on(spec, was, sizes(spec)) }
    }

    fun edit(change: (CreateForm) -> CreateForm) {
        val next = change(form)
        if (next == form) return
        form = next
        if (error != null) error = null
        store.edit().putString(FORM, next.toJson()).apply()
    }

    fun show(i: Int) { shown = i.coerceIn(0, (shots.size - 1).coerceAtLeast(0)) }
    fun forget(imageId: String) { shots = shots.filterNot { it.imageId == imageId }; show(shown) }
    fun dismissError() { error = null }
    internal fun failed(why: String) { error = why }

    /** ⭐ About how long a Generate takes, from what this model took here last time; null when it has not been measured. */
    fun estimateMs(): Long? {
        val s = spec ?: return null
        val pace = pace(s)
        return pace.first(form, s)?.let { ((it + pace.second(form, s)) * form.count).toLong() }
    }

    private fun pace(s: ModelSpec): Pace = Pace.parse(store.getString(TIMES + s.id, null)) ?: Pace()

    /** ⭐ The form as a flow for the nodes page, on the seed of the picture shown when it is still that picture's form. */
    fun flow(): com.abrah.nightmare.canvas.Workflow? = spec?.let { s ->
        form.workflow(form.seed.takeIf { it >= 0 } ?: lastSeed ?: roll(), s, installedLoras(), apart = true).workflow
    }

    // ---- Generate --------------------------------------------------------------------------------------------------

    private fun roll() = kotlin.random.Random.nextLong(1, CreateForm.SEED_TOP - CreateForm.COUNT_TOP)

    fun generate() {
        val f = form
        val s = spec?.takeIf { it.installed(ctx) }
        if (s == null) { error = vm.text(R.string.create_no_model); return }
        error = null
        if (!vm.readyOrAsk(s)) { wantsModel = true; return }
        val refused = vm.run(RUN, uses = { listOf(s.id) }) { render(f, s) }
        if (refused != null) error = refused
    }

    /** ⭐ A Generate with [patch] (fields of [CreateForm.toJson]) over the form, for a test from the shell. The form stays as the person left it. */
    internal fun tryOut(patch: String?) {
        open()
        val mine = form
        val given = patch?.let { org.json.JSONObject(it) } ?: org.json.JSONObject()
        val s = ModelCatalog.byId(given.optString("model"))
        val base = org.json.JSONObject((if (s == null || s.id == mine.model) mine else mine.on(s, spec, sizes(s))).toJson())
        for (k in given.keys()) base.put(k, given.get(k))
        form = CreateForm.fromJson(base.toString()) ?: mine
        generate()
        form = mine
        android.util.Log.i("Create", "try out: ${if (generating || error == null) "started" else error}")
    }

    private suspend fun render(f: CreateForm, s: ModelSpec) {
        val started = SystemClock.elapsedRealtime()
        generating = true
        error = null
        val pace = pace(s)
        progress = RunLogState(startedAtMs = started, progressKey = s.id, lastIsDecode = s.isDit, split = split(s, pace.first(f, s)))
        turn = 1 to f.count
        val batch = if (f.count > 1) java.util.UUID.randomUUID().toString() else null
        val seed0 = if (f.seed >= 0) f.seed else roll()
        var forming: FormingRun? = null
        try {
            val loras = withContext(Dispatchers.IO) { installedLoras() }
            val made = ArrayList<Shot>()
            for (i in 0 until f.count) {
                currentRun()
                val seed = seed0 + i
                turn = i + 1 to f.count
                secondPass = false
                val at = SystemClock.elapsedRealtime()
                val first = Pace.Pass(at)
                var second: Pace.Pass? = null
                progress = progress.copy(step = null, phase = null, prepMs = null, clockFromMs = at, decodeFromMs = 0L, decodedMs = 0L, split = split(s, pace.first(f, s)))
                val built = f.workflow(seed, s, loras)
                if (i == 0 && built.missing.isNotEmpty()) vm.toast(vm.text(R.string.create_lora_missing, built.missing.joinToString()))
                val shows = Forming.shows(s)
                forming?.end()
                val live = FormingRun(f.width to f.height, seed, vm.viewModelScope) { frame = it }
                forming = live
                val ended = com.abrah.nightmare.FinishNow.taken
                if (shows) live.begin()
                val r = vm.runBeside(
                    built.workflow,
                    onStart = { id, _ ->
                        // ⭐ The bar starts over for the second pass, by that pass's own times.
                        if (id == CreateForm.SECOND_PASS && !secondPass) {
                            secondPass = true
                            val now = SystemClock.elapsedRealtime()
                            first.end(now)
                            second = Pace.Pass(now)
                            progress = progress.copy(
                                now = id, step = null, phase = null, askedSteps = f.passSteps, prepMs = null, clockFromMs = now, decodeFromMs = 0L, decodedMs = 0L,
                                split = split(s, pace.second(f, s).takeIf { pace.step > 0 }),
                            )
                        }
                    },
                    onProgress = { id, step, total ->
                        val asked = if (secondPass) f.passSteps else f.steps
                        (second ?: first).step(step, asked, SystemClock.elapsedRealtime())
                        count(id, step, total, asked)
                    },
                    onPhase = { _, p -> if (progress.phase != p) progress = progress.copy(phase = p) },
                    onWarn = { _, t -> vm.toast(t) },
                    onPreview = { id, bytes ->
                        val second = id == CreateForm.SECOND_PASS
                        val (step, total) = progress.step ?: (0 to 0)
                        val steps = if (s.isDit) (total - 1).coerceAtLeast(1) else total
                        if (shows) live.estimate(bytes, step, steps, if (second) f.hiresDenoise else 1.0)
                    },
                )
                if (r == null) { error = vm.engineRefusal(); return }
                val img = r.outputs[CreateForm.SAVED]?.previewImage()
                if (img == null) {
                    error = r.error ?: r.runs.lastOrNull { it.outcome == Outcome.FAILED }?.detail ?: vm.text(R.string.create_no_picture)
                    r.missing?.let { vm.offerTool(it) }
                    return
                }
                val took = SystemClock.elapsedRealtime() - at
                val p = progress
                // ⚠ Nor does a picture somebody ended early: its steps are not the model's.
                val whole = ended == com.abrah.nightmare.FinishNow.taken
                if (whole && !f.hires) RunProgress.record(s.id, p.prepMs ?: 0L, took, p.decodeMsAt(SystemClock.elapsedRealtime()))
                // ⚠ A pass out of the cache counts no steps, and so teaches nothing.
                val end = SystemClock.elapsedRealtime()
                if (whole) store.edit().putString(TIMES + s.id, pace(s).with(f, s, first.end(end), second?.end(end)).toString()).apply()
                vm.keepResult(
                    img.id, flow = built.workflow, batchId = batch, batchLabel = if (batch != null) "seed $seed" else "",
                    from = CreateForm.SAVED, times = mapOf(com.abrah.nightmare.ui.ResultFilter.TOTAL_MS_KEY to took),
                )
                made += Shot(img.id, seed, img.w, img.h)
                android.util.Log.i("Create", "${s.id} ${img.w}x${img.h} seed $seed in $took ms")
                shots = made.toList()
                shown = made.lastIndex
                live.end()
                frame = null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("Create", "generate failed", e)
            error = e.message ?: e.javaClass.simpleName
        } finally {
            error?.let { android.util.Log.w("Create", "not drawn: $it") }
            forming?.end()
            frame = null
            generating = false
            secondPass = false
            progress = progress.copy(startedAtMs = 0L, step = null, phase = null, totalMs = SystemClock.elapsedRealtime() - started)
        }
    }

    private suspend fun currentRun() { if (!kotlin.coroutines.coroutineContext.isActive) throw CancellationException() }

    /** ⭐ [HarnessViewModel]'s own way of counting a node's steps, on this page's bar. */
    private fun count(id: String, step: Int, total: Int, asked: Int) {
        val p = progress
        val clock = SystemClock.elapsedRealtime()
        val decodeFrom = when {
            !(p.lastIsDecode && step >= 1 && step == total - 1) -> 0L
            p.decodeFromMs > 0L && p.step == (step to total) -> p.decodeFromMs
            else -> clock
        }
        progress = p.copy(
            now = id, step = step to total, askedSteps = asked, prepMs = p.prepMs ?: if (step >= 1) clock - p.clockOrigin() else null,
            decodeFromMs = decodeFrom, decodedMs = p.decodedAfter(step, total, clock),
        )
    }

    /** ⭐ The bar's split for a pass of [ms]: the model's own preparing and decode, out of this pass's time and not of another form's. */
    private fun split(s: ModelSpec, ms: Double?): RunProgress.Learned? {
        val known = RunProgress.of(s.id) ?: return null
        val total = ms?.toLong()?.takeIf { it > known.prepMs + known.decodeMs } ?: return null
        return known.copy(totalMs = total)
    }

    /** What the crash notice says was being made. */
    internal fun breadcrumb() = "${spec?.label ?: form.model} at ${form.width}x${form.height}"

    companion object {
        /** [HarnessViewModel.run]'s label for a Generate. */
        internal const val RUN = "create"
        private const val FORM = "form"
        private const val TIMES = "times_"

        /** Whether the page can draw with [s]: a picture from words. */
        internal fun draws(s: ModelSpec): Boolean = !s.matte && !s.fill && !s.isInpaint && s.family != com.abrah.nightmare.Family.WAN && s !in ModelCatalog.video
    }
}
