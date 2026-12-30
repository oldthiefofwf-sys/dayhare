package com.abrah.nightmare

import android.graphics.Bitmap
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.junit4.createComposeRule
import com.abrah.nightmare.canvas.CanvasScreen
import com.abrah.nightmare.canvas.CanvasState
import com.abrah.nightmare.canvas.RunLogState
import com.abrah.nightmare.canvas.comfyPartsWorkflow
import com.abrah.nightmare.create.CreateForm
import com.abrah.nightmare.ui.CreateActions
import com.abrah.nightmare.ui.CreateScreen
import com.abrah.nightmare.ui.CreateView
import com.abrah.nightmare.ui.DayhareShell
import com.abrah.nightmare.ui.NightmareTheme
import com.abrah.nightmare.ui.ShellTab
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ Dayhare's own pages as a person sees them: the text-to-image page in its states, and the nodes page under the tabs. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "zh-w400dp-h870dp-xxhdpi")
class DayhareShotsTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private val spec = ModelCatalog.byId("krea2_turbo")!!
    private val form = CreateForm.start(spec).copy(
        prompt = "1girl, solo, long flowing white hair, light blue eyes, gentle smile, white dress, hydrangea garden, <lora:soft_light:0.8>",
        width = 896, height = 1152,
    )

    private fun shoot(name: String, dark: Boolean = false, tab: ShellTab = ShellTab.CREATE, body: @Composable () -> Unit) {
        rule.setContent {
            NightmareTheme(darkTheme = dark, accent = Prefs.Accent.DAYHARE) { Surface(Modifier.fillMaxSize()) { DayhareShell(tab, {}) { body() } } }
        }
        rule.waitForIdle()
        @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
        com.github.takahirom.roborazzi.captureScreenRoboImage(goldenPath(this, name))
    }

    /** A picture to stand for a render: a sky over a field, so a wrong crop or colour shows. */
    private fun picture(w: Int, h: Int): Bitmap = Bitmap.createBitmap(
        IntArray(w * h) { i ->
            val x = i % w; val y = i / w
            val sun = (x - w * 0.7) * (x - w * 0.7) + (y - h * 0.25) * (y - h * 0.25) < (w * 0.12) * (w * 0.12)
            when { sun -> 0xFFFFCB3D.toInt(); y < h * 0.6 -> 0xFF3E9BE6.toInt(); else -> 0xFF3FA66B.toInt() }
        }, w, h, Bitmap.Config.ARGB_8888,
    )

    private fun page(view: CreateView, f: CreateForm = form) = @Composable { CreateScreen(f, view, CreateActions()) }

    @Test
    fun readyToDraw() = shoot("create-ready", body = page(CreateView(spec, listOf(spec), takesLoras = true, estimateMs = 102_000)))

    @Test
    fun readyInTheDark() = shoot("create-ready-dark", dark = true, body = page(CreateView(spec, listOf(spec), takesLoras = true)))

    @Test
    fun formingAtTheSecondStep() = shoot("create-forming", body = page(forming(2)))

    @Test
    fun formingAtTheSixthStep() = shoot("create-forming-late", body = page(forming(6)))

    @Test
    fun finishBesideCancel() = shoot("create-finish", body = page(forming(3, finish = true)))

    private fun forming(step: Int, finish: Boolean? = null): CreateView {
        val frame = Forming(form.width, form.height, 7).frame(picture(56, 72), Forming.sigma(step, 8))
        return CreateView(
            spec, listOf(spec), takesLoras = true, generating = true, frame = frame.asImageBitmap(),
            run = RunLogState(startedAtMs = 1, now = "KSampler", step = step to 9, askedSteps = 8, prepMs = 1, progressKey = spec.id, lastIsDecode = true),
            finish = finish,
        )
    }

    @Test
    fun aPictureMade() = shoot(
        "create-done",
        body = page(CreateView(spec, listOf(spec), takesLoras = true, shots = listOf(picture(448, 576).asImageBitmap(), picture(448, 576).asImageBitmap()), shown = 1, kept = true, favourite = true, lastSeed = 5, estimateMs = 40_000), form.copy(count = 2)),
    )

    @Test
    fun noModelYet() = shoot("create-no-model", body = page(CreateView(null, emptyList())))

    @Test
    @Config(qualifiers = "zh-w870dp-h400dp-xxhdpi")
    fun sideways() = shoot("create-sideways", body = page(CreateView(spec, listOf(spec), takesLoras = true, shots = listOf(picture(448, 576).asImageBitmap()), kept = true)))

    @Test
    @Config(qualifiers = "ru-w320dp-h640dp-xhdpi")
    fun aNarrowPhone() = shoot("create-narrow", body = page(CreateView(spec, listOf(spec), takesLoras = true, shots = listOf(picture(448, 576).asImageBitmap()), kept = true, estimateMs = 102_000)))

    /** ⭐ The nodes page as it opens: the whole default flow, its loaders filled in, every setting to be read on its node. */
    private val flow = comfyPartsWorkflow().let { w ->
        w.copy(graph = w.graph.withParams("Load Diffusion Model", mapOf("unet_name" to "miaomiao_anime_coloring_2"))
            .withParams("Load CLIP", mapOf("clip_name" to "qwen_3_4b.gguf")).withParams("Load VAE", mapOf("vae_name" to "wan_2.1_vae.safetensors"))
            .withParams("KSampler", mapOf("seed" to "844120977", "steps" to "28", "cfg" to "4", "sampler_name" to "euler_ancestral", "scheduler" to "simple"))
            .withParams("Empty Latent Image", mapOf("width" to "1024", "height" to "1024")))
    }

    private fun nodes(name: String, state: CanvasState, dark: Boolean = false, more: @Composable (CanvasState) -> Unit = { s ->
        CanvasScreen(
            version = "0.0.0", state = s, types = NODE_TYPES, status = emptyMap(),
            busy = false, image = null, onGesture = {}, onRun = {}, onBack = {}, backendUp = true, flowName = "文生图（ComfyUI 节点）", mainView = MainView.GRAPH,
            onEdit = { live = it(live) },
            runCards = com.abrah.nightmare.canvas.RunCards(DeviceProbe.Caps(79, 8, measured = true, soc = "SM8750"), spec, "NPU INT8"),
            ram = "内存 10.1 / 15.8 GB 可用 · 22°C",
        )
    }) {
        live = state
        shoot(name, dark, ShellTab.NODES) { more(live) }
    }

    private var live by mutableStateOf(CanvasState(comfyPartsWorkflow()))

    @Test
    fun theNodes() = nodes("nodes-comfy", CanvasState(flow).withView(null))

    @Test
    fun theNodesInTheDark() = nodes("nodes-comfy-dark", CanvasState(flow).withView(null), dark = true)

    /** ⭐ A finger's pinch in: the sampler and the loaders' ends, as large as they are read. */
    @Test
    fun theNodesCloseUp() = nodes("nodes-comfy-close", CanvasState(flow).copy(viewport = com.abrah.nightmare.canvas.Viewport(com.abrah.nightmare.canvas.Pt(-560f * 3f * 0.9f, -560f * 3f * 0.9f), 0.9f), framePending = false))

    /** ⭐ A run on the nodes: the picture forms on the sampler, as in ComfyUI. */
    @Test
    fun theNodesWhileItDraws() {
        val frame = Forming(form.width, form.height, 7).frame(picture(56, 72), Forming.sigma(3, 8)).asImageBitmap()
        val at = "live" to form.width.toFloat() / form.height
        nodes("nodes-comfy-forming", CanvasState(flow).copy(previews = mapOf("KSampler" to at, "Save Image" to at)).withView(null)) { s ->
            CanvasScreen(
                version = "0.0.0", state = s, types = NODE_TYPES, status = mapOf("KSampler" to com.abrah.nightmare.canvas.NodeStatus(progress = 3 to 9)),
                imageFor = { frame }, busy = true, image = null, onGesture = {}, onRun = {}, onBack = {}, backendUp = true, flowName = "文生图（ComfyUI 节点）",
                mainView = MainView.GRAPH, onEdit = { live = it(live) },
            )
        }
    }

    /** ⭐ Models, LoRAs: the ways in, one on its way, and the ones there. */
    private fun loras(name: String, dark: Boolean, rows: List<com.abrah.nightmare.ui.EmbeddingRow>, download: Boolean) = shoot(name, dark, ShellTab.MODELS) {
        com.abrah.nightmare.ui.LibraryScreen(
            tab = com.abrah.nightmare.ui.LibraryTab.MODELS, onTab = {}, flows = {}, showTabs = false,
            modelsAction = { com.abrah.nightmare.ui.ImportButton(false) {} },
            models = {
                com.abrah.nightmare.ui.ModelsScreen(
                    rows = listOf(com.abrah.nightmare.ui.ModelRow(spec, installed = true, selected = true)), busy = false, error = null,
                    onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {}, initialKind = com.abrah.nightmare.ui.ModelKind.LORA,
                    loras = {
                        com.abrah.nightmare.ui.LorasTab(
                            rows, {}, {}, {}, download = if (download) "Soft light for Krea 2" to ModelInstaller.Progress("downloading", 96L shl 20, 228L shl 20) else null,
                        )
                    },
                )
            },
        )
    }

    @Test
    fun theLoras() = loras("models-loras", false, listOf("krea2_soft_light" to 228L, "anima_pencil_lines" to 144L, "add_detail" to 36L).map { com.abrah.nightmare.ui.EmbeddingRow(it.first + ".safetensors", it.second shl 20) }, download = true)

    /** ⭐ GitHub #137: in the folders the node's picker files them in, one closed folder of two, then the loose one. */
    @Test
    fun lorasInFolders() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        LoraLibrary.setFolder(ctx, "ink_style.safetensors", "Style")
        LoraLibrary.setFolder(ctx, "watercolour.safetensors", "Style")
        loras("models-loras-folders", false, listOf("detail_tweaker" to 151L, "ink_style" to 38L, "watercolour" to 72L).map { com.abrah.nightmare.ui.EmbeddingRow(it.first + ".safetensors", it.second shl 20) }, download = false)
    }

    @Test
    fun noLorasInTheDark() = loras("models-loras-none-dark", true, emptyList(), download = false)

    /** ⭐ What the Flows page recommends, from the top and from the video section. */
    @Test
    fun theFlows() = shoot("flows-page", tab = ShellTab.NODES) { flowsPage() }

    @Test
    fun theFlowsInTheDark() = shoot("flows-page-dark", dark = true, tab = ShellTab.NODES) { flowsPage() }

    @Composable private fun flowsPage() = com.abrah.nightmare.ui.WorkflowsScreen(
        com.abrah.nightmare.canvas.OFFERED_RECIPES, emptyList(), null, onOpenRecipe = {}, onOpenSaved = {}, onDeleteSaved = {},
        caps = DeviceProbe.Caps(79, 8, measured = true, soc = "SM8750"),
    )

    private fun laidOut(id: String) = nodes("flow-$id", CanvasState(com.abrah.nightmare.canvas.RECIPES.first { it.id == id }.build()).withView(null))

    /** ⭐ The flows with two models, a clip's sound or a song: the ones a phone's width is tight for. */
    @Test fun aClipFromAText() = laidOut("comfy_t2v")
    @Test fun aClipFromTwoModels() = laidOut("comfy_t2v14")
    @Test fun aClipMovedByAVideo() = laidOut("comfy_motion")
    @Test fun aClipOfAPicture() = laidOut("comfy_h3_ref")
    @Test fun aSong() = laidOut("comfy_music")
    @Test fun aSongFromOneFile() = laidOut("comfy_music_flash")
    @Test fun anEdit() = laidOut("comfy_edit")
    @Test fun aRedrawnPart() = laidOut("comfy_inpaint")
}
