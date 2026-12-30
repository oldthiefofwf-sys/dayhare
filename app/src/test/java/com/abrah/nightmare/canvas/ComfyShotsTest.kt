package com.abrah.nightmare.canvas

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.*
import com.abrah.nightmare.api.comfy.ComfyCanvas
import com.abrah.nightmare.ui.NightmareTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ ComfyUI's nodes as a person sees them: the ready-made flow, a node's settings, and the tab they are added from. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w400dp-h870dp-xxhdpi")
class ComfyShotsTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    private fun show(body: @Composable () -> Unit) {
        rule.setContent { NightmareTheme(darkTheme = true) { Surface(Modifier.fillMaxSize()) { body() } } }
        rule.waitForIdle()
    }

    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    private fun shot(name: String) = com.github.takahirom.roborazzi.captureScreenRoboImage(goldenPath(this, name))

    @Test
    fun theFlow() {
        show {
            CanvasScreen(
                version = "0.0.0", state = CanvasState(comfyPartsWorkflow()).withView(null), types = NODE_TYPES, status = emptyMap(),
                busy = false, image = null, onGesture = {}, onRun = {}, onBack = {}, backendUp = true, flowName = "ComfyUI",
            )
        }
        shot("comfy-flow")
    }

    /** ⭐ The same places in Chinese, in Dayhare's own colours. */
    @Test
    @org.robolectric.annotation.Config(qualifiers = "zh-w400dp-h870dp-xxhdpi")
    fun theTabInChinese() {
        rule.setContent { NightmareTheme(darkTheme = false, accent = Prefs.Accent.DAYHARE) { Surface(Modifier.fillMaxSize()) {
            NodePaletteContent(NODE_TYPES, {}, height = 860.dp, initialTab = 0)
        } } }
        rule.waitForIdle()
        rule.onNode(hasText("UNet加载器")).assertExists()
        shot("comfy-tab-zh")
        rule.onNode(hasSetTextAction()).performTextInput("采样器")
        rule.waitForIdle()
        rule.onNode(hasText("K采样器")).assertExists()
        shot("comfy-tab-zh-search")
    }

    @Test
    @org.robolectric.annotation.Config(qualifiers = "zh-w400dp-h870dp-xxhdpi")
    fun aSamplersSettingsInChinese() {
        val type = ComfyCanvas.of("comfy.KSampler")!!
        rule.setContent { NightmareTheme(darkTheme = false, accent = Prefs.Accent.DAYHARE) { Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp)) { ComfyKnobs(Node("KSampler", type.name), type, { _, _, _ -> }, "denoise") }
        } } }
        rule.waitForIdle()
        shot("comfy-ksampler-zh")
    }

    /** ⭐ ACE-Music V1 Flash: five settings, not ComfyUI's twenty-three, and the credit its licence asks for. */
    @Test
    @org.robolectric.annotation.Config(qualifiers = "zh-w400dp-h870dp-xxhdpi")
    fun aFlashSongsSettingsInChinese() {
        val node = comfyFlashWorkflow().graph.nodes.first { it.type == ComfyCanvas.PREFIX + com.abrah.nightmare.api.comfy.ComfyClips.FLASH_PROMPT }
        rule.setContent { NightmareTheme(darkTheme = false, accent = Prefs.Accent.DAYHARE) { Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp)) { ComfyKnobs(node, ComfyCanvas.of(node.type)!!, { _, _, _ -> }, null) }
        } } }
        rule.waitForIdle()
        for (s in listOf("风格描述", "歌词", "先写乐谱")) rule.onAllNodes(hasText(s, substring = true)).onFirst().assertExists()
        rule.onAllNodes(hasText("ACE Music", substring = true)).onFirst().assertExists()
        rule.onAllNodes(hasText("top_k", substring = true)).fetchSemanticsNodes().let { assertTrue(it.isEmpty()) }
        shot("comfy-flash-zh")
    }

    /** ⚠ The settings stay where they are when the picture comes under them. */
    @Test
    fun aPictureDoesNotMoveTheSettings() {
        fun rows(previews: Map<String, Pair<String, Float>>) = layout(comfyPartsWorkflow(), NODE_TYPES, previews).associate { it.id to it.rowsTop }
        assertEquals(rows(emptyMap()), rows(mapOf("KSampler" to ("a" to 0.8f), "Save Image" to ("a" to 0.8f))))
    }

    private fun settings(cls: String, params: Map<String, String> = emptyMap(), wires: Map<String, Source> = emptyMap(), then: (() -> Node) -> Unit) {
        val type = ComfyCanvas.of(ComfyCanvas.PREFIX + cls)!!
        var node by mutableStateOf(Node(type.defaultId, type.name, params, wires))
        show {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp)) {
                ComfyKnobs(node, type, { _, name, value -> node = node.copy(params = node.params + (name to value)) }, null)
            }
        }
        then { node }
    }

    /** ⭐ Close up, where the settings are read off the cards. */
    @Test
    fun theFlowCloseUp() {
        val w = comfyWorkflow()
        val g = w.graph.withParams("Load Checkpoint", mapOf("ckpt_name" to "krea2_turbo"))
        show {
            CanvasScreen(
                version = "0.0.0", state = CanvasState(w.copy(graph = g)).copy(viewport = Viewport(Pt(-900f, -1080f), 0.72f)), types = NODE_TYPES, status = emptyMap(),
                busy = false, image = null, onGesture = {}, onRun = {}, onBack = {}, backendUp = true, flowName = "ComfyUI",
            )
        }
        shot("comfy-flow-close")
    }

    /** ⚠ Never "none on the phone" for a list every phone has, not even before the phone was looked at. */
    @Test
    fun aSamplersSettings() = settings("KSampler", mapOf("seed" to "12"), mapOf("steps" to Source("n", "INT"))) { node ->
        for (s in listOf("seed", "cfg", "sampler_name", "scheduler", "denoise", ComfyCanvas.CONTROL)) rule.onAllNodes(hasText(s, substring = true)).onFirst().assertExists()
        rule.onNode(hasText(ctx.getString(R.string.comfy_from_node, "n"), substring = true)).assertExists()
        rule.onAllNodes(hasText(ctx.getString(R.string.comfy_none_here))).fetchSemanticsNodes().let { assertTrue(it.isEmpty()) }
        rule.onAllNodes(hasText("euler")).onFirst().assertExists()
        shot("comfy-ksampler")
        rule.onNode(hasText(ctx.getString(R.string.comfy_as_ports), substring = true)).performScrollTo().performClick()
        rule.waitForIdle()
        rule.onAllNodes(hasText("denoise")).fetchSemanticsNodes().let { assertTrue(it.isNotEmpty()) }
        shot("comfy-ksampler-ports")
        rule.onAllNodes(hasText("cfg"))[rule.onAllNodes(hasText("cfg")).fetchSemanticsNodes().size - 1].performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals("cfg", node().params[ComfyCanvas.AS_PORTS])
    }

    /** ⭐ A workflow from elsewhere: what is not here is red on the canvas, with its wires, and listed in a window. */
    @Test
    fun anOpenedFlowWithNodesThatAreNotHere() {
        val r = ComfyImport.read(org.json.JSONObject(javaClass.getResource("/comfy-templates/web/image_krea2_turbo_t2i.json")!!.readText()), com.abrah.nightmare.api.comfy.FakePhone("krea2_turbo"))
        show {
            CanvasScreen(
                version = "0.0.0", state = CanvasState(r.workflow).withView(null), types = NODE_TYPES, status = emptyMap(),
                busy = false, image = null, onGesture = {}, onRun = {}, onBack = {}, backendUp = true, flowName = "Krea 2",
            )
        }
        shot("comfy-imported")
    }

    @Test
    @Config(qualifiers = "zh-w400dp-h870dp-xxhdpi")
    fun theListOfWhatIsNotHere() {
        rule.setContent { NightmareTheme(darkTheme = false, accent = Prefs.Accent.DAYHARE) { Surface(Modifier.fillMaxSize()) {
            com.abrah.nightmare.ui.ImportReportDialog(
                ComfyImport.Report(
                    listOf("IPAdapterAdvanced", "UltimateSDUpscale ×2"), listOf("TextGenerateV2"), listOf("somebodys_mix_v3.safetensors"),
                    listOf(ComfyImport.At("KSampler", "comfy.KSampler", "sampler_name", "dpm_2")), listOf(ComfyImport.At("Load Image", "comfy.LoadImage")), listOf("Load LoRA"), 2,
                ),
            ) {}
        } } }
        rule.waitForIdle()
        shot("comfy-import-report")
    }

    @Test
    fun aPromptsSettings() = settings("CLIPTextEncode", mapOf("text" to "a fox")) { node ->
        rule.onNode(hasSetTextAction()).performTextInput("the ")
        rule.waitForIdle()
        assertTrue(node().params["text"]!!.contains("the") && node().params["text"]!!.contains("a fox"))
        shot("comfy-prompt")
    }

    @Test
    fun theTab() {
        var picked = ""
        show { NodePaletteContent(NODE_TYPES, { picked = it.name }, height = 860.dp, initialTab = 0) }
        rule.onNode(hasText("Load VAE")).assertExists()
        shot("comfy-tab")
        rule.onNode(hasSetTextAction()).performTextInput("cliploader")
        rule.waitForIdle()
        shot("comfy-tab-search")
        rule.onNode(hasText("Load CLIP")).performClick()
        assertEquals("comfy.CLIPLoader", picked)
    }
}
