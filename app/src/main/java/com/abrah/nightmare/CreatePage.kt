package com.abrah.nightmare

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.abrah.nightmare.canvas.LoraPicker
import com.abrah.nightmare.canvas.Result
import com.abrah.nightmare.ui.CreateActions
import com.abrah.nightmare.ui.CreateScreen
import com.abrah.nightmare.ui.CreateView
import com.abrah.nightmare.ui.UpscalePicker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** ⭐ The text-to-image page on the phone: [CreateScreen] on [HarnessViewModel.create], and the dialogs it opens. */
@Composable
internal fun CreatePage(vm: HarnessViewModel) {
    val s = vm.create
    val askToNotify = com.abrah.nightmare.ui.rememberNotifyAsk()
    // ⚠ Again when the installed models change: a download that has just ended is one to draw with.
    LaunchedEffect(vm.modelRows) { s.open() }
    val scope = rememberCoroutineScope()
    val spec = s.spec
    val models = remember(vm.modelRows) { s.models() }
    val sizes = remember(spec?.id, vm.modelRows) { spec?.let(s::sizes).orEmpty() }
    var loras by rememberSaveable { mutableStateOf(false) }
    var enlarge by rememberSaveable { mutableStateOf(false) }
    var delete by rememberSaveable { mutableStateOf(false) }
    val shot = s.shots.getOrNull(s.shown)
    val kept: Result? = shot?.let { p -> vm.kept.firstOrNull { it.imageId == p.imageId } }
    CreateScreen(
        s.form,
        CreateView(
            spec = spec, models = models, sizes = sizes, takesLoras = spec?.let(s::takesLoras) == true,
            generating = s.generating, run = s.progress, frame = remember(s.frame) { s.frame?.asImageBitmap() }, turn = s.turn,
            busyElsewhere = vm.busy && !s.generating,
            shots = s.shots.map { p -> vm.imageFor(p.imageId) ?: vm.kept.firstOrNull { it.imageId == p.imageId }?.let { vm.resultImage(it.id) } },
            shown = s.shown, favourite = kept?.favourite == true, kept = kept != null, enlarging = vm.upscalingResult != null,
            lastSeed = s.lastSeed, estimateMs = remember(s.form, s.shots) { s.estimateMs() }, error = s.error,
            finish = if (s.generating && FinishNow.shown) FinishNow.enabled else null,
        ),
        CreateActions(
            edit = s::edit, model = s::choose, generate = { askToNotify(); s.generate() }, cancel = vm::requestCancelRun, show = s::show,
            open = { kept?.let { vm.viewResult(it) } },
            favourite = { kept?.let(vm::toggleResultFavourite) },
            save = { kept?.let { vm.saveResultsToGallery(listOf(it.id)) } },
            share = { kept?.let { vm.shareResultImage(it.id) } },
            enlarge = { enlarge = true }, delete = { delete = true }, loras = { loras = true },
            nodes = vm::openCreateInNodes, models = { vm.openDestination(MainView.MODELS) }, settings = { vm.setCanvasVisible(false) },
            dismissError = s::dismissError, finish = { scope.launch { FinishNow.ask() } },
        ),
    )
    if (enlarge && kept != null) UpscalePicker(
        upscalers = vm.upscaleButtonRows, onPick = { id, scale -> enlarge = false; vm.upscaleResult(kept.id, id, scale) },
        onInstall = vm::installUpscaler, onDismiss = { enlarge = false }, width = kept.width, height = kept.height,
        onChooseUpscaler = vm::chooseUpscaler,
    )
    if (delete && kept != null) com.abrah.nightmare.ui.ConfirmDelete(
        title = stringResource(R.string.results_delete_picture_title), body = stringResource(R.string.results_delete_picture_body),
        onConfirm = { vm.deleteResult(kept.id); s.forget(shot.imageId) }, onDismiss = { delete = false },
    )
    if (loras && spec != null) CreateLoras(vm, spec) { loras = false }
}

/** ⭐ The LoRA list of a node, on the prompt's `<lora:name:0.8>` tags instead of a node's setting. */
@Composable
private fun CreateLoras(vm: HarnessViewModel, spec: ModelSpec, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.importLora(uri) }
    val dir = BackendProcess.lorasDir(ctx)
    val library by produceState<List<LoraLibrary.Item>?>(null, vm.loraEpoch) {
        value = withContext(Dispatchers.IO) { LoraLibrary.list(dir, LoraLibrary.baseOverrides(ctx)) }
    }
    var notes by remember(vm.loraEpoch) { mutableStateOf<Map<String, String>>(emptyMap()) }
    LaunchedEffect(vm.loraEpoch) { notes = withContext(Dispatchers.IO) { LoraNotes.read(dir) } }
    val files by produceState<List<Pair<String, Long>>?>(null, vm.loraEpoch) {
        value = withContext(Dispatchers.IO) { LoraLibrary.installed(ctx).map { it to java.io.File(dir, it).length() }.sortedBy { it.first.lowercase() } }
    }
    val here = files ?: return
    val names = here.map { it.first }
    val form = vm.create.form
    val chosen = LoraSpec.format(form.loras.map { LoraSpec.Entry(PromptLoras.resolve(it.name, names) ?: it.name, it.strength) })
    LoraPicker(
        installed = here, spec = chosen,
        onSet = { next ->
            val now = LoraSpec.parse(next)
            vm.create.edit { f ->
                val was = LoraSpec.parse(chosen)
                val gone = was.filter { w -> now.none { it.name == w.name } }.fold(f) { g, w -> g.withLora(w.name, null) }
                now.filter { n -> was.none { it == n } }.fold(gone) { g, n -> g.withLora(n.name, n.strength) }
            }
        },
        onDismiss = onDismiss, onImport = { pick.launch(arrayOf("application/octet-stream", "*/*")) },
        onBrowse = LoraSources.Target.of(spec.family)?.let { t -> { vm.openLoraBrowser(t) } },
        notes = notes, onSaveNote = { n, text -> notes = LoraNotes.write(dir, n, text) },
        onAddToPrompt = { words -> vm.create.edit { it.copy(prompt = if (it.prompt.isBlank()) words else it.prompt.trimEnd().trimEnd(',') + ", " + words) } },
        onDelete = vm::deleteLora, library = library, nodeBase = LoraLibrary.Base.of(spec), experimental = LoraSources.Target.experimental(spec.family),
        allowNegative = spec.isDit,
    )
}
