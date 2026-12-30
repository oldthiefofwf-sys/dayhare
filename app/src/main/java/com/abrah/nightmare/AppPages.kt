package com.abrah.nightmare

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.abrah.nightmare.ui.LibraryScreen
import com.abrah.nightmare.ui.ModelsScreen
import com.abrah.nightmare.ui.WorkflowsScreen

/** ⭐ Models, Gallery and the flows, each a page of the shell (`ui/DayhareShell.kt`), wired to the view model. */
@Composable
internal fun LibraryPage(vm: HarnessViewModel) {
    // ⭐⭐ Asked AT the first Download, not at launch: that is the
    // moment the answer means something. Android 13+ drops every
    // notification silently without it, and the shade is where a
    // 4 GB download is watched once the screen is off.
    val askToNotify = com.abrah.nightmare.ui.rememberNotifyAsk()
    // ⭐ The flow importer, for the Flows "+" in the sheet's header (the user, 2026-10-23: the + like Models,
    // not a card at the end of the list). ⚠ Its own launcher: a flow and a model accept different files.
    val flowPicker = rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) vm.importWorkflow(uri) }
    val resultPicker = rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments()
    ) { uris -> vm.importResultPictures(uris) }
    LibraryScreen(
        tab = vm.libraryTab,
        onTab = vm::switchLibraryTab,
        showTabs = false,
        onSettings = { vm.setCanvasVisible(false) },
        onBack = vm::closeLibrary,
        modelsAction = {
            com.abrah.nightmare.ui.ImportButton(enabled = !vm.working) { vm.importOpen = true }
        },
        // ⚠ `application/octet-stream` alongside the real type: plenty of providers hand a file over as
        // octet-stream, and filtering on the exact type greys out the file the user came to pick.
        flowsAction = {
            com.abrah.nightmare.ui.ImportButton(enabled = !vm.working, hint = R.string.flows_import) {
                // ⭐ image/png too: a picture Nightmare saved carries its flow (GitHub #106).
                flowPicker.launch(arrayOf("application/json", "application/octet-stream", "image/png"))
            }
        },
        resultsAction = {
            com.abrah.nightmare.ui.ImportButton(enabled = !vm.working, hint = R.string.results_import) { resultPicker.launch(arrayOf("image/png")) }
        },
        models = {
            // ⭐⭐ The ONE import picker (the Models "+", 2026-10-14): the file says what it is
            // ([HarnessViewModel.importAny]). ⚠⚠ The NAME is captured before the picker
            // opens and held here, because `rememberLauncherForActivityResult` hands back
            // only a `Uri`. ⚠ `OpenDocument` rather than `GetContent`: a durable,
            // re-readable Uri for a copy that takes minutes. ⚠ `*/*`: `.safetensors`,
            // `.gguf` and `.bin` have no registered MIME type, and a zip often arrives as
            // `application/octet-stream`.
            // ⚠ Saveable: the picker round trip can recreate the activity.
            var importName by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
            val importPicker = rememberLauncherForActivityResult(
                androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
            ) { uri ->
                // ⚠ Null is a CANCEL, not a failure. Saying nothing is right.
                if (uri != null) vm.importAny(uri, importName)
            }
            // ⚠ `.safetensors` has no registered MIME type, so providers
            // hand it back as `application/octet-stream` at best — same
            // reasoning as the zip picker above.
            val embeddingPicker = rememberLauncherForActivityResult(
                androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
            ) { uri -> if (uri != null) vm.importEmbedding(uri) }
            val loraFile = rememberLauncherForActivityResult(
                androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
            ) { uri -> if (uri != null) vm.importLora(uri) }
            // ⚠ Same reasoning: `.bin` has no registered MIME type either.
            ModelsScreen(
                loras = {
                    com.abrah.nightmare.ui.LorasTab(
                        rows = vm.loraRows,
                        onSearch = { askToNotify(); vm.browseLoras() },
                        onImport = { loraFile.launch(arrayOf("application/octet-stream", "*/*")) },
                        onDelete = vm::deleteLora,
                        download = vm.loraDownload, onCancelDownload = vm::cancelModelInstall, importing = vm.loraImporting,
                    )
                },
                onRename = vm::renameModel,
                onRunOn = vm::setRunOn,
                onDecoder = vm::setDecoder,
                onRunOnMusic = vm::setMusicRunOn,
                onTestNpu = { vm.diagnoseBlank(it.id) },
                onToggleSpeed = vm::toggleMossSpeed,
                rows = remember(vm.modelRows) { com.abrah.nightmare.MossModes.oneCard(vm.modelRows) },
                // ⚠ Read again with the rows: the first backend start measures the chip, a Run on pick moves a route.
                recommended = remember(vm.modelRows) { Recommended.picks() },
                // ⚠ The OR: this screen's buttons mean "the app is doing
                // something long", which is what [working] is for.
                busy = vm.working,
                error = vm.modelError,
                onDismissError = vm::dismissModelError,
                onInstall = { askToNotify(); vm.installModel(it) },
                onCancel = vm::cancelModelInstall,
                onDelete = vm::deleteModel,
                onSelect = vm::askUse,
                pendingUse = vm.pendingUse,
                recipes = com.abrah.nightmare.canvas.RECIPES,
                onConfirmUse = vm::confirmUse,
                onCancelUse = vm::cancelUse,
                onUseInCreate = vm::useInCreate,
                // ⭐ Use on the other two KINDS of model. Neither selects
                // anything globally; both open a flow that uses them.
                onUseUpscaler = { vm.askUseUpscaler(it) },
                onUseVideo = vm::askUseVideo,
                importing = vm.importing,
                importProgress = vm.importProgress,
                importOpen = vm.importOpen,
                onCloseImport = { vm.importOpen = false },
                onFindCheckpoint = vm::openCheckpointBrowser,
                onImportFile = { name ->
                    importName = name
                    vm.importOpen = false
                    importPicker.launch(arrayOf("*/*"))
                },
                familyAsk = vm.familyAsk != null,
                onAnswerFamily = vm::importAsFamily,
                upscalers = vm.upscalerRows,
                onInstallUpscaler = { askToNotify(); vm.installUpscaler(it) },
                onDeleteUpscaler = vm::deleteUpscaler,
                segmenter = vm.segmenterRow,
                onInstallSegmenter = { askToNotify(); vm.installSegmenter() },
                onDeleteSegmenter = vm::deleteSegmenter,
                parser = vm.parserRow,
                onInstallParser = { askToNotify(); vm.installParser() },
                onDeleteParser = vm::deleteParser,
                pose = vm.poseRow,
                onInstallPose = { askToNotify(); vm.installPose() },
                onDeletePose = vm::deletePose,
                interp = vm.interpRow,
                onInstallInterp = { askToNotify(); vm.installInterp() },
                onDeleteInterp = vm::deleteInterp,
                wholeBody = vm.wholeBodyRow,
                onInstallWholeBody = { askToNotify(); vm.installWholeBody() },
                onDeleteWholeBody = vm::deleteWholeBody,
                cutout = vm.cutoutRow,
                onInstallCutout = { askToNotify(); vm.installCutout() },
                onDeleteCutout = vm::deleteCutout,
                snapRef = vm.snapRefRow,
                onInstallSnapRef = { askToNotify(); vm.installSnapRef() },
                onDeleteSnapRef = vm::deleteSnapRef,
                mossSnapRef = vm.mossSnapRefRow,
                onInstallMossSnapRef = { askToNotify(); vm.installMossSnapRef() },
                onDeleteMossSnapRef = vm::deleteMossSnapRef,
                music = vm.musicRow,
                onInstallMusic = { askToNotify(); vm.installMusic() },
                onDeleteMusic = vm::deleteMusic,
                musicXl = vm.musicXlRow,
                onInstallMusicXl = { askToNotify(); vm.installMusicXl() },
                onDeleteMusicXl = vm::deleteMusicXl,
                musicYue = vm.musicYueRow,
                onInstallMusicYue = { askToNotify(); vm.installMusicYue() },
                onDeleteMusicYue = vm::deleteMusicYue,
                musicFlash = vm.musicFlashRow,
                onInstallMusicFlash = { askToNotify(); vm.installMusicFlash() },
                onDeleteMusicFlash = vm::deleteMusicFlash,
                musicCover = vm.musicCoverRow,
                onInstallMusicCover = vm::installMusicCover,
                onDeleteMusicCover = vm::deleteMusicCover,
                musicImports = vm.musicImportRows,
                onDeleteMusicImport = vm::deleteMusicImport,
                onUseMusic = vm::askUseMusic,
                mrjRows = vm.mrjRows,
                mrjStatus = vm.mrjStatus,
                mrjStale = vm.mrjStale,
                onLoadMrj = vm::loadMrj,
                onLeaveMrj = vm::leftMrjTab,
                onInstallMrj = { askToNotify(); vm.installMrj(it) },
                onDeleteMrj = vm::deleteMrj,
                onUseMrj = vm::useMrj,
                detailer = vm.detailerRow,
                onInstallDetailer = { askToNotify(); vm.installDetailer() },
                onDeleteDetailer = vm::deleteDetailer,
                filter = vm.filterRow,
                onInstallFilter = { askToNotify(); vm.installFilter() },
                onDeleteFilter = vm::deleteFilter,
                livePortrait = vm.livePortraitRow,
                onInstallLivePortrait = { askToNotify(); vm.installLivePortrait() },
                onUseLivePortrait = vm::askUseLivePortrait,
                onDeleteLivePortrait = vm::deleteLivePortrait,
                depth = vm.depthRow,
                onInstallDepth = { askToNotify(); vm.installDepth() },
                onDeleteDepth = vm::deleteDepth,
                describe = vm.describeRows,
                onInstallDescribe = { askToNotify(); vm.installDescribe(it) },
                onDeleteDescribe = vm::deleteDescribe,
                controlnets = vm.cnRows,
                onInstallControlNet = { askToNotify(); vm.installControlNet(it) },
                onDeleteControlNet = vm::deleteControlNet,
                video = vm.videoRow?.shown(com.abrah.nightmare.npu.VideoGate.hidden),
                wans = vm.wanRows,
                onUseWan = vm::askUseWan,
                onInstallVideo = { askToNotify(); vm.installVideoModels() },
                onDeleteVideo = vm::deleteVideoModels,
                onProbeVideo = vm::probeVideoSupport,
            )
        },
        results = {
            com.abrah.nightmare.ui.ResultsScreen(
                // ⭐⭐ What the filter beside Favourites reads.
                tagsOf = vm::resultTags,
                readTags = vm::readResultTags,
                read = vm.resultsRead,
                autosave = MediaOutputNode.autosaves(vm.canvas.workflow.graph),
                groups = vm.keptGroups,
                results = vm.kept,
                favouritesOnly = vm.favouritesOnly,
                onFavouritesOnly = vm::showFavouritesOnly,
                onToggleFavourite = vm::toggleResultFavourite,
                thumbnailFor = vm::thumbnailFor,
                onOpenFlow = { vm.openResultFlow(it.id) },
                canOpenFlow = !vm.renderingNow,
                transferFor = vm::infoTransferFor,
                diagnoseFor = vm::diagnoseFor,
                logFor = vm::runLogOf,
                onView = { r, shown -> vm.viewResult(r, shown) },
                onDelete = { vm.deleteResult(it.id) },
                onDiskBytes = vm.keptBytes,
                selected = vm.selectedResults,
                onToggleSelect = { vm.toggleResultSelected(it.id) },
                onSelectAll = vm::toggleSelectAllResults,
                onRetainSelection = vm::retainResultSelection,
                onClearSelection = vm::clearResultSelection,
                onDeleteSelected = vm::deleteSelectedResults,
                onDeleteGroup = vm::deleteResultGroup,
                onSaveSelected = vm::saveSelectedResults,
                onSave = { vm.saveResultsToGallery(listOf(it.id)) },
                onSaveGroup = { g -> vm.saveResultsToGallery(g.items.map { it.id }) },
                onShareFlow = { vm.shareResultFlow(it.id) },
                imageFor = vm::resultImage,
                unreadable = vm::resultUnreadable,
                detailsFor = vm::detailsOf,
                onUpscale = { r, u, s -> vm.upscaleResult(r.id, u, s) },
                onUltraFix = vm::ultrafixResult,
                onEditFace = vm::faceEditResult,
                onEditFaceAsk = vm::askFaceModel,
                upscalers = vm.upscaleButtonRows,
                onInstallUpscaler = { askToNotify(); vm.installUpscaler(it) },
                upscaling = vm.upscalingResult,
                onUpscaleSelected = { picked, u, s -> vm.upscaleSelectedResults(picked, u, s) },
                upscaleBatch = vm.upscaleBatchProgress,
                onCancelUpscaleBatch = vm::cancelRun,
                onChooseUpscaler = vm::chooseUpscaler,
                onShareResults = { ids, asFlow -> vm.shareResults(ids, asFlow) },
                onToast = vm::toast,
                onStarSelected = vm::starSelectedResults,
                onSendTo = { vm.offerSendResult(it.id) },
                onReviewSelected = vm::startReview,
            )
        },
        flows = {
            WorkflowsScreen(
                recipes = com.abrah.nightmare.canvas.OFFERED_RECIPES.filter {
                    !com.abrah.nightmare.npu.VideoGate.hidden ||
                        it.id !in com.abrah.nightmare.npu.VideoGate.VIDEO_RECIPES
                },
                saved = vm.savedWorkflows,
                error = vm.workflowError,
                onDismissError = vm::dismissWorkflowError,
                onOpenRecipe = vm::openRecipe,
                onOpenSaved = vm::openSaved,
                onDeleteSaved = vm::deleteSaved,
                onRenameSaved = vm::renameWorkflow,
                onShareSaved = vm::shareSavedWorkflow,
            )
        },
    )
}

/**
 * ⭐ A kept picture full screen, from the gallery and from the text-to-image page alike.
 * ⚠⚠⚠ In its OWN WINDOW (a `Dialog`): beside a page that already fills the height it would be laid out below it, where
 * nobody can see it (2026-09-27, "the fullscreen isnt working"). Back is the Dialog's `onDismissRequest`.
 */
@Composable
internal fun ResultViewerWindow(vm: HarnessViewModel) {
    val askToNotify = com.abrah.nightmare.ui.rememberNotifyAsk()
    vm.viewingResult?.let { _ ->
        if (vm.viewingSet.isNotEmpty()) androidx.compose.ui.window.Dialog(
            onDismissRequest = { vm.closeResult() },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            // ⚠ The viewer's own `navigationBarsPadding()` is 0 inside a dialog, so its buttons are kept clear of the bar here.
            Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black).padding(com.abrah.nightmare.ui.fullScreenDialogPadding())) { com.abrah.nightmare.ui.ResultViewer(
                onToggleFavourite = vm::toggleResultFavourite,
                items = vm.viewingSet,
                startIndex = vm.viewingIndex,
                // ⚠ The FULL picture, not the list thumbnail: this is the
                // surface where the detail is the point.
                imageFor = { id -> vm.resultImage(id) },
                // ⭐ Shown while the full decode is still in flight —
                // both are async now, so this fills the gap rather than
                // leaving a blank page for however long that takes.
                thumbnailFor = { id -> vm.thumbnailFor(id) },
                unreadable = vm::resultUnreadable,
                detailsFor = vm::detailsOf,
                transferFor = vm::infoTransferFor,
                diagnoseFor = vm::diagnoseFor,
                logFor = vm::runLogOf,
                onDismiss = { vm.closeResult() },
                onOpenFlow = { r -> vm.closeResult(); vm.openResultFlow(r.id) },
                canOpenFlow = !vm.renderingNow,
                onDelete = { r -> vm.deleteResult(r.id) },
                onSave = { r -> vm.saveResultsToGallery(listOf(r.id)) },
                onShare = { r -> vm.shareResultImage(r.id) },
                onSendTo = { r -> vm.offerSendResult(r.id) },
                // ⭐⭐ The same upscale the Results row offers, from the
                // viewer — one picker, one refusal, one in-flight name.
                upscalers = vm.upscaleButtonRows,
                upscaling = vm.upscalingResult,
                onUpscale = { r, u, s -> vm.upscaleResult(r.id, u, s) },
                onUltraFix = vm::ultrafixResult,
                onEditFace = vm::faceEditResult,
                onEditFaceAsk = vm::askFaceModel,
                onInstallUpscaler = { askToNotify(); vm.installUpscaler(it) },
                onChooseUpscaler = vm::chooseUpscaler,
                onToast = vm::toast,
            ) }
        }
    }
}

/** ⭐ Settings, a sheet over whichever page is up. */
@Composable
internal fun SettingsSheet(vm: HarnessViewModel) {
    com.abrah.nightmare.ui.PullDownSheet(onDismiss = { vm.setCanvasVisible(true) }) {

        // ⚠⚠ **Settings is one page now** — Community and Diagnostics (the op
        // harness) were removed 2026-09-19, at the user's ask: a pack still loads
        // from `<externalFiles>/plugins/` with no UI, and the harness is a
        // developer surface (`OpService` over adb) that never needed one either.
        // `ui/SettingsScreen.kt` has the reasoning.
        //
        // ⚠ Back returns to the page under it rather than quitting -- the same hole the
        // fullscreen viewer had, and the reason every over-canvas screen handles it.
        BackHandler { vm.setCanvasVisible(true) }
        // ⭐ Settings' own copy of the embeddings import picker — see the Models
        // tab's `embeddingPicker` for the same launcher and why it is declared
        // per-screen rather than shared (each screen owns its own launcher, the
        // existing pattern every picker in this file already follows).
        val settingsEmbeddingPicker = rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
        ) { uri -> if (uri != null) vm.importEmbedding(uri) }
        // ⚠ Same reasoning again: `.safetensors` has no registered MIME type, so
        // the filter has to be wide and the EXTENSION is what validates
        // ([HarnessViewModel.importLora]).
        // ⭐ Tag autocomplete's CSVs: which dictionary the picker is for, captured before it opens.
        // ⚠ Saveable: lost across a recreation mid-pick, a translation CSV imported as the main dictionary.
        var tagPickTranslation by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
        val tagPicker = rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
        ) { uri -> if (uri != null) vm.importTags(uri, tagPickTranslation) }
        LaunchedEffect(Unit) { vm.refreshTags() }
        // ⭐ Whether this app is exempt from Doze/App Standby battery
        // optimisation — the belt-and-suspenders half of the background-kill fix
        // ([BackendKeepAliveService]'s foreground service is the main one). Not a
        // ViewModel field: it is OS state this app does not own, so it is read
        // fresh from PowerManager rather than cached and drifting.
        // ⚠ Re-read on RESUME, not just once: the only way it changes is the user
        // granting it from the system dialog this screen launches, and that
        // dialog closes back into this same Activity.
        val appCtx = androidx.compose.ui.platform.LocalContext.current
        var batteryUnrestricted by androidx.compose.runtime.remember {
            mutableStateOf(
                (appCtx.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager)
                    .isIgnoringBatteryOptimizations(appCtx.packageName)
            )
        }
        val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
        androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
            val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                    vm.storageAccessReturned()
                    vm.refreshApi()
                    batteryUnrestricted =
                        (appCtx.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager)
                            .isIgnoringBatteryOptimizations(appCtx.packageName)
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
        }
        androidx.compose.runtime.LaunchedEffect(Unit) { vm.refreshApi(); vm.refreshUpscalers(); vm.refreshLowRam() }
        val askApi = com.abrah.nightmare.ui.rememberLanAsk(notices = true) { vm.refreshApi() }
        val allowLan = com.abrah.nightmare.ui.rememberLanAsk(settings = true) { vm.refreshApi() }
        com.abrah.nightmare.ui.SettingsScreen(
            theme = vm.theme,
            onTheme = vm::chooseTheme,
            accent = vm.accent,
            onAccent = vm::chooseAccent,
            material3 = vm.material3,
            onMaterial3 = vm::chooseMaterial3,
            batteryUnrestricted = batteryUnrestricted,
            onRequestBatteryUnrestricted = {
                // ⚠⚠ The DIRECT request, not just a link to the settings list —
                // sideload distribution means the Play policy gating this intent
                // does not apply (CLAUDE.md), and the whole point is to save the
                // user from hunting through Battery settings for this app by name.
                val intent = android.content.Intent(
                    android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    android.net.Uri.parse("package:${appCtx.packageName}"),
                )
                // ⚠ Some ROMs removed this screen: ActivityNotFoundException, as the storage-access sibling guards.
                runCatching { appCtx.startActivity(intent) }
            },
            embeddings = vm.embeddingRows,
            onImportEmbedding = {
                settingsEmbeddingPicker.launch(arrayOf("application/octet-stream", "*/*"))
            },
            onDeleteEmbedding = vm::deleteEmbedding,
            downloadBase = vm.downloadBase,
            onDownloadBase = vm::chooseDownloadBase,
            // ⭐ The LoRA browser's two settings (`docs/LORA-BROWSER.md`).
            civitaiKey = vm.civitaiKey,
            onCivitaiKey = vm::chooseCivitaiKey,
            // ⭐ A deep link's section (the checkpoint browser's key link), cleared once shown.
            focus = vm.settingsFocus,
            onFocusShown = vm::settingsFocusShown,
            // ⭐ GitHub #189: the model behind each upscale button.
            upscalerChoices = vm.upscalerChoices,
            upscalerRows = vm.upscalerRows,
            onChooseUpscaler = vm::chooseUpscaler,
            shareName = vm.shareName,
            onShareName = vm::chooseShareName,
            matureContent = vm.matureContent,
            onMatureContent = vm::chooseMatureContent,
            contentFilter = vm.contentFilter,
            onContentFilter = vm::chooseContentFilter,
            contentFilterRow = vm.filterRow,
            onInstallContentFilter = vm::installFilter,
            onDeleteContentFilter = vm::deleteFilter,
            api = com.abrah.nightmare.ui.ApiState(vm.apiOn, vm.apiToken, vm.apiAddresses, vm.apiCors, vm.apiLanBlocked),
            // ⚠ The listening notice is a notification: unasked, Android 13+ drops it in silence (2026-10-19).
            // ⚠ And from Android 17 the Wi-Fi's devices reach it only once allowed ([LocalNetwork]).
            onApi = { on -> if (on) askApi(); vm.chooseApi(on) },
            onAllowLan = allowLan,
            onRegenerateApiToken = vm::regenerateApiToken,
            onApiCors = vm::chooseApiCors,
            hideChat = vm.hideChat,
            onHideChat = vm::chooseHideChat,
            version = BuildConfig.VERSION_NAME,
            onAbout = { vm.setDeviceInfoVisible(true) },
            lowRam = vm.lowRam,
            onLowRam = vm::chooseLowRam,
            onCleanTemp = vm::cleanTempFiles,
            onCleanDuplicates = vm::cleanDuplicates,
            // ⚠ So the cleaner leaves a live download's scratch alone.
            installing = vm.working,
            translateRows = vm.translateRows,
            onInstallTranslation = vm::installTranslation,
            onDeleteTranslation = vm::deleteTranslation,
            onCancelInstall = vm::cancelModelInstall,
            modelsPlace = vm.modelsPlace,
            storageAccess = vm.storageAccess,
            strandedModels = vm.strandedModels,
            moveProgress = vm.moveProgress,
            movePlan = vm.movePlan,
            onModelsPlace = vm::chooseModelsPlace,
            onConfirmMove = vm::confirmMove,
            onDismissMove = vm::dismissMove,
            tags = vm.tagState,
            tagProgress = vm.tagProgress,
            onTagsEnabled = vm::chooseTagsEnabled,
            onDownloadTags = vm::downloadTags,
            onCancelTags = vm::cancelTagDownload,
            onImportTags = { translation ->
                tagPickTranslation = translation
                tagPicker.launch(arrayOf("text/csv", "text/comma-separated-values", "text/plain", "*/*"))
            },
            onClearTags = vm::clearTags,
        )
        // ⭐ The system's All files access page, opened when a person picks
        // `Download/Nightmare` without it ([HarnessViewModel.chooseModelsPlace]).
        // ⚠ The answer is read on RESUME, below — the page returns no result.
        if (vm.wantStorageAccess) {
            androidx.compose.runtime.LaunchedEffect(Unit) {
                vm.storageAccessPageOpened()
                runCatching {
                    appCtx.startActivity(
                        android.content.Intent(
                            android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            android.net.Uri.parse("package:${appCtx.packageName}"),
                        ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }
            }
        }
    }
}
