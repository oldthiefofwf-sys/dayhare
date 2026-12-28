package com.abrah.nightmare.canvas

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.Node
import com.abrah.nightmare.api.comfy.ComfyCanvas
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** ⭐ ComfyUI's nodes as a Chinese screen calls them, and nothing but the screen ([ComfyWords]). */
@RunWith(RobolectricTestRunner::class)
class ComfyWordsTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()
    private fun name(id: String, cls: String) = localizedNodeName(Node(id, "comfy.$cls"), NODE_TYPES, ctx).let { it.primary to it.secondary }

    /** ⚠ A node added later without a word would stand in English between the others. */
    @Test
    fun everyNodeAndEveryNameOnItHasAWord() {
        assertEquals(emptyList<String>(), ComfyCanvas.TYPES.map { it.def.cls }.filter { it !in ComfyWords.TITLES })
        val names = ComfyCanvas.TYPES.flatMap { t -> t.slots.map { it.key } + t.outputs.map { it.name } }.map { it.substringAfterLast('.') }.toSortedSet()
        assertEquals(emptyList<String>(), names.filter { it !in ComfyWords.SAME && it.trimEnd('1', '2', '3', ' ') !in ComfyWords.SAME && ComfyWords.chinese(it) == null })
        assertTrue(ComfyWords.SAME.none { it in ComfyWords.WORDS })
        val notes = ComfyCanvas.TYPES.flatMap { t -> t.slots.mapNotNull { it.input.tip } + t.about }.filter { it.isNotBlank() }.toSet()
        assertEquals("explanations with no Chinese", emptySet<String>(), notes - ComfyWords.NOTES.keys)
        assertEquals("Chinese for an explanation nobody gives any more", emptySet<String>(), ComfyWords.NOTES.keys - notes)
    }

    @Test
    @Config(qualifiers = "zh")
    fun aChineseScreenSaysThem() {
        assertEquals("UNet加载器" to null, name("Load Diffusion Model", "UNETLoader"))
        assertEquals("K采样器" to null, name("KSampler", "KSampler"))
        assertEquals("K采样器 2" to null, name("KSampler_2", "KSampler"))
        assertEquals("CLIP文本编码 正面" to null, name("Positive", "CLIPTextEncode"))
        assertEquals("a name the person typed is theirs", "我的采样" to "K采样器", name("我的采样", "KSampler"))
        assertEquals("采样器名称", ComfyWords.word(ctx, "sampler_name"))
        assertEquals("图像2", ComfyWords.word(ctx, "images.image2"))
        assertEquals("cfg", ComfyWords.word(ctx, "cfg"))
        assertEquals("模型 › 加载器", ComfyWords.menu(ctx, "model/loaders"))
        // ⭐ Found by either name.
        val all = NODE_TYPES.values.filter { ComfyCanvas.has(it.name) }
        for (said in listOf("加载vae", "load vae", "vaeloader")) {
            assertTrue(said, comfySections(all, said) { ComfyWords.title(ctx, it) }.flatMap { it.second }.any { it.name == "comfy.VAELoader" })
        }
    }

    @Test
    @Config(qualifiers = "ja")
    fun anyOtherScreenSaysComfysOwn() {
        assertEquals("KSampler", name("KSampler", "KSampler").first)
        assertEquals("sampler_name", ComfyWords.word(ctx, "sampler_name"))
        assertEquals("Load VAE", ComfyWords.title(ctx, ComfyCanvas.of("comfy.VAELoader")!!))
    }

    /** ⭐ A tap on a setting opens the node on it, close up; from afar a tap on the node is a tap on the node. */
    @Test
    fun aTapOnASettingOpensTheNodeOnIt() {
        fun tapped(zoom: Float): CanvasState {
            val s = CanvasState(comfyPartsWorkflow()).copy(viewport = Viewport(Pt(0f, 0f), zoom))
            val k = layout(s.workflow, NODE_TYPES).first { it.id == "KSampler" }
            val at = Pt(k.topLeft.x + 60f, k.rowsTop + 2.5f * Sizes.ROW_HEIGHT)
            return s.press(at, NODE_TYPES).release(at, NODE_TYPES)
        }
        assertEquals("KSampler" to "steps", tapped(1f).let { it.editing to it.focusField })
        assertEquals("KSampler" to null, tapped(0.3f).let { it.editing to it.focusField })
    }

    @Test
    fun theFlowWithOneLoaderBecomesTheOneWithThree() {
        val old = comfyWorkflow().let { w ->
            w.copy(graph = w.graph.withParams("Load Checkpoint", mapOf("ckpt_name" to "krea2_turbo")).withParams("Positive", mapOf("text" to "a cat")), positions = w.positions + ("Negative" to Pt(1f, 1f)))
        }
        val next = comfyWithLoaders(old)!!
        assertEquals("krea2_turbo", next.graph.byId["Load Diffusion Model"]!!.params["unet_name"])
        assertEquals("a cat", next.graph.byId["Positive"]!!.params["text"])
        assertFalse("Load Checkpoint" in next.graph.byId)
        assertEquals("somebody's own flow stays", null, comfyWithLoaders(old.copy(graph = old.graph.copy(nodes = old.graph.nodes.drop(1)))))
        assertEquals(null, comfyWithLoaders(comfyPartsWorkflow()))
    }

    @Test
    fun onlyAnotherModelInTheLoaderIsASwap() {
        val g = comfyPartsWorkflow().graph.withParams("Load Diffusion Model", mapOf("unet_name" to "a"))
        assertEquals("a" to "b", ComfyLists.modelSwapped(g, g.withParams("Load Diffusion Model", mapOf("unet_name" to "b"))))
        assertEquals("two choices in a row, the first one's CLIP just in", "a" to "b", ComfyLists.modelSwapped(g, g.withParams("Load Diffusion Model", mapOf("unet_name" to "b")).withParams("Load CLIP", mapOf("clip_name" to "of a"))))
        assertEquals("the first choice", null, ComfyLists.modelSwapped(comfyPartsWorkflow().graph, g))
        assertEquals(null, ComfyLists.modelSwapped(g, g.withParams("KSampler", mapOf("seed" to "3"))))
        assertEquals("another flow", null, ComfyLists.modelSwapped(g, g.withParams("Load Diffusion Model", mapOf("unet_name" to "b")).withParams("Positive", mapOf("text" to "x"))))
    }
}
