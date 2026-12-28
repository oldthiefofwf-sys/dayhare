package com.abrah.nightmare.agent

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.HarnessOps
import com.abrah.nightmare.HarnessViewModel
import com.abrah.nightmare.LoraLibrary
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.NODE_TYPES
import com.abrah.nightmare.SelectedModel
import com.abrah.nightmare.V1_MODEL
import com.abrah.nightmare.api.ApiCore
import com.abrah.nightmare.api.comfy.ComfyCanvas
import com.abrah.nightmare.api.comfy.FakePhone
import com.abrah.nightmare.canvas.COMFY_I2I
import com.abrah.nightmare.canvas.COMFY_PARTS
import com.abrah.nightmare.canvas.ComfyApiForm
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.layout
import kotlinx.coroutines.cancel
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** ⭐⭐ The chat's agent working in ComfyUI's standard format (the user, 2026-12-27), on a real view model's canvas. */
@RunWith(RobolectricTestRunner::class)
class AgentComfyTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val vm = HarnessViewModel(app)
    private var answer = AgentTools.DISCARD
    private val asked = ArrayList<String>()
    private val attached = HashMap<String, String>()
    private val fake = FakePhone(ModelCatalog.all.filter { !it.matte }, loraFiles = mapOf("fox.safetensors" to LoraLibrary.Base.ZIMAGE, "snow.safetensors" to LoraLibrary.Base.ZIMAGE))
    private val core = ApiCore(app, HarnessOps(app, object : HarnessOps.Sink { override fun say(text: String, bad: Boolean) {} }), "agent")
    private val tools = AgentTools(app, core, VmCanvasHost(vm) { it() }, ask = { q, _ -> asked += q; answer }, attachments = { attached }, chat = true, phone = { fake })

    @After fun stop() { vm.viewModelScope.cancel(); SelectedModel.set(app, V1_MODEL); File(app.filesDir, "sent").deleteRecursively() }

    private val graph get() = vm.canvas.workflow.graph
    private fun call(name: String, args: String = "{}") = tools.call(name, JSONObject(args))
    private fun done(name: String, args: String = "{}") = call(name, args).also { assertTrue(it.json.toString(), it.ok) }.json
    private fun refused(name: String, args: String) = call(name, args).also { assertFalse(it.json.toString(), it.ok) }.json.getString("error")
    private fun open(id: String) = vm.openWorkflow(RECIPES.first { it.id == id }.build())
    private fun JSONObject.at(vararg keys: String): Any = keys.dropLast(1).fold(this) { o, k -> o.getJSONObject(k) }.get(keys.last())

    /** As a model that knows ComfyUI writes it: numbers for ids, the names of the files as they are published. */
    private fun written(steps: Int = 8, more: String = "", latent: String = """["6",0]""", model: String = """["1",0]""") = """{"workflow":{
        "1":{"class_type":"UNETLoader","inputs":{"unet_name":"z_image_turbo_bf16.safetensors","weight_dtype":"default"}},
        "2":{"class_type":"CLIPLoader","inputs":{"clip_name":"qwen_3_4b.safetensors","type":"lumina2"}},
        "3":{"class_type":"VAELoader","inputs":{"vae_name":"ae.safetensors"}},
        "4":{"class_type":"CLIPTextEncode","inputs":{"text":"a fox","clip":["2",0]}},
        "5":{"class_type":"CLIPTextEncode","inputs":{"text":"","clip":["2",0]}},
        "6":{"class_type":"EmptySD3LatentImage","inputs":{"width":832,"height":1216,"batch_size":1}},
        "7":{"class_type":"KSampler","inputs":{"seed":42,"steps":$steps,"cfg":1.0,"sampler_name":"euler","scheduler":"simple","denoise":1,"model":$model,"positive":["4",0],"negative":["5",0],"latent_image":$latent}},
        "8":{"class_type":"VAEDecode","inputs":{"samples":["7",0],"vae":["3",0]}},
        "9":{"class_type":"SaveImage","inputs":{"filename_prefix":"fox","images":["8",0]}}$more}}"""

    @Test fun aWorkflowInTheApiFormatIsPutOnTheCanvas() {
        val r = done("set_workflow", written())
        assertEquals("Positive", r.at("ids", "4"))
        assertEquals("Negative", r.at("ids", "5"))
        assertEquals(9, graph.nodes.size)
        assertTrue(graph.nodes.all { ComfyCanvas.has(it.type) })
        // ⭐ Files by the names this phone has for them.
        assertEquals("z_image_turbo", graph.byId["Load Diffusion Model"]!!.params["unet_name"])
        assertTrue(fake.parts(com.abrah.nightmare.api.comfy.PartKind.CLIP).any { it.name == graph.byId["Load CLIP"]!!.params["clip_name"] })
        assertEquals("Positive", graph.byId["KSampler"]!!.inputs["positive"]!!.node)
        assertEquals("8", graph.byId["KSampler"]!!.params["steps"])
        // ⭐ Laid out: every wire forward, no node on another.
        val boxes = layout(vm.canvas.workflow, NODE_TYPES).associateBy { it.id }
        for (n in graph.nodes) for (s in n.inputs.values) assertTrue("${s.node} -> ${n.id}", boxes.getValue(s.node).right <= boxes.getValue(n.id).topLeft.x)
        for (a in boxes.values) for (b in boxes.values) if (a.id < b.id) assertTrue("${a.id} over ${b.id}", a.right <= b.topLeft.x || b.right <= a.topLeft.x || a.bottom <= b.topLeft.y || b.bottom <= a.topLeft.y)
    }

    @Test fun whatIsReadBackIsTheSameFormat() {
        done("set_workflow", written())
        val c = done("get_canvas")
        assertFalse("no second telling of the same nodes", c.has("nodes"))
        val k = c.getJSONObject("workflow").getJSONObject("KSampler")
        assertEquals("KSampler", k.getString("class_type"))
        assertEquals(8L, (k.at("inputs", "steps") as Number).toLong())
        assertEquals("""["Load Diffusion Model",0]""", k.at("inputs", "model").toString())
        // ⭐ Sent back as it is, it is the same flow.
        val before = graph
        done("set_workflow", JSONObject().put("workflow", c.getJSONObject("workflow")).toString())
        assertEquals(before.nodes.map { it.id to it.inputs }, graph.nodes.map { it.id to it.inputs })
        assertEquals(ComfyApiForm.of(before).toString(), ComfyApiForm.of(graph).toString())
    }

    @Test fun everyMistakeIsSaidAndNothingChanges() {
        open(COMFY_PARTS)
        val before = graph
        val why = refused("set_workflow", written(steps = 0, latent = """["1",0]""", more = ""","20":{"class_type":"UltimateSDUpscale","inputs":{}},"21":{"class_type":"VAEDecode","inputs":{"samples":["99",0]}}""").replace("\"euler\"", "\"nonsense\""))
        for (part in listOf("steps", "latent_image", "UltimateSDUpscale", "#99", "\"vae\"", "nonsense")) assertTrue("$part: $why", part in why)
        assertEquals(before, graph)
        assertTrue(refused("set_workflow", """{"workflow":{"nodes":[],"links":[]}}""").contains("API format"))
        assertTrue(refused("set_workflow", written().replace("a fox", "nude loli")).contains("refused"))
        assertTrue(refused("set_workflow", written().replace("z_image_turbo_bf16.safetensors", "sd3.5_large.safetensors")).contains("unet_name"))
        assertEquals(before, graph)
    }

    @Test fun unsavedWorkIsAskedAbout() {
        open(COMFY_PARTS)
        done("set_params", """{"prompt":"a lighthouse"}""")
        answer = AgentTools.CANCEL
        assertFalse(call("set_workflow", written()).ok)
        assertEquals(listOf("The flow on the canvas has unsaved changes. Save it before opening a new workflow?"), asked)
        assertEquals("a lighthouse", graph.byId["Positive"]!!.params["text"])
        answer = AgentTools.DISCARD
        done("set_workflow", written())
        assertEquals("a fox", graph.byId["Positive"]!!.params["text"])
    }

    /** ⚠ The app's own "scheduler" names a sampler: a model picked for a flow of ComfyUI's nodes wrote "euler" into KSampler's scheduler (seen on the phone, 2026-12-27). */
    @Test fun aModelPickedLeavesKSamplersScheduleAsItIs() {
        for (id in listOf("krea2_turbo", "z_image_turbo", V1_MODEL)) {
            val spec = ModelCatalog.byId(id)!!
            open(COMFY_PARTS)
            vm.selectModel(spec)
            assertEquals(id, "simple", graph.byId["KSampler"]!!.params["scheduler"] ?: "simple")
            open(COMFY_PARTS)
            val g = com.abrah.nightmare.api.applyOverrides(graph, NODE_TYPES, com.abrah.nightmare.api.RunRequest.parse("""{"flow":"current"}"""), spec) { _, _ -> "" }
            assertEquals(id, "simple", g.byId["KSampler"]!!.params["scheduler"] ?: "simple")
            assertEquals(id, spec.steps.toString(), g.byId["KSampler"]!!.params["steps"])
        }
    }

    /** ⚠ Flows share their nodes' names: the lists of the second one opened stayed empty (seen on the phone, 2026-12-27). */
    @Test fun theListsOfEveryFlowOpenedAreFilledIn() {
        val lora = File(com.abrah.nightmare.BackendProcess.lorasDir(app).apply { mkdirs() }, "fox.safetensors").apply { writeBytes(ByteArray(64)) }
        fun chosen() = graph.nodes.first { it.type == ComfyCanvas.PREFIX + "LoraLoaderModelOnly" }.params["lora_name"].orEmpty()
        try {
            repeat(3) { round ->
                open("comfy_lora")
                assertEquals("", chosen())
                val until = System.nanoTime() + 15_000_000_000
                while (chosen().isEmpty() && System.nanoTime() < until) {
                    androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
                    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                    Thread.sleep(10)
                }
                assertEquals("flow ${round + 1}", "fox.safetensors", chosen())
                // ⚠ The filled one is looked at too before the next flow comes, as on a phone.
                repeat(5) { androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications(); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(10) }
            }
        } finally { lora.delete() }
    }

    @Test fun theQuestionsAndTheirButtonsAreInTheAppsLanguage() {
        val zh = app.createConfigurationContext(android.content.res.Configuration().apply { setLocale(java.util.Locale.SIMPLIFIED_CHINESE) })
        assertEquals(listOf("先保存", "不保存", "取消"), listOf(AgentTools.SAVE, AgentTools.DISCARD, AgentTools.CANCEL).map { AgentTools.label(zh, it) })
        assertTrue(zh.getString(com.abrah.nightmare.R.string.agent_ask_unsaved, "文生图").contains("“文生图”"))
    }

    @Test fun theShortcutsGoToComfysNodes() {
        open(COMFY_PARTS)
        done("set_params", """{"params":{"Load Diffusion Model":{"unet_name":"z_image_turbo_bf16.safetensors"}},"prompt":"a fox","negative":"rain","seed":7,"steps":6,"cfg":1.5,"aspect":"3:4","scheduler":"simple"}""")
        assertEquals("a fox" to "rain", graph.byId["Positive"]!!.params["text"] to graph.byId["Negative"]!!.params["text"])
        val k = graph.byId["KSampler"]!!.params
        assertEquals(listOf("7", "fixed", "6", "1.5", "simple"), listOf("seed", ComfyCanvas.CONTROL, "steps", "cfg", "scheduler").map { k[it] })
        assertEquals("z_image_turbo", graph.byId["Load Diffusion Model"]!!.params["unet_name"])
        val size = graph.byId["Empty Latent Image"]!!.params.let { it["width"]!!.toInt() to it["height"]!!.toInt() }
        assertTrue("$size", size.first < size.second && size.first * size.second in 240_000..290_000)
        done("set_params", """{"seed":0,"scheduler":"dpmpp_2m"}""")
        assertEquals("randomize", graph.byId["KSampler"]!!.params[ComfyCanvas.CONTROL])
        assertEquals("a sampler's name goes where it belongs", "dpmpp_2m", graph.byId["KSampler"]!!.params["sampler_name"])
        assertTrue(refused("set_params", """{"scheduler":"nonsense"}""").contains("must be one of"))
        assertTrue(refused("set_params", """{"steps":0}""").contains("steps"))
        assertTrue(refused("set_params", """{"subseed":3}""").contains("subseed"))
        assertTrue(refused("set_params", """{"params":{"KSampler":{"sampler_name":"nonsense"}}}""").contains("sampler_name"))
    }

    @Test fun lorasArePutBetweenTheModelAndTheSampler() {
        open(COMFY_PARTS)
        done("set_params", """{"loras":"fox.safetensors@0.8, snow.safetensors"}""")
        fun chain(): List<String> = generateSequence(graph.byId["KSampler"]!!.inputs["model"]!!.node) { graph.byId[it]!!.inputs["model"]?.node }.toList()
        assertEquals(listOf("Load LoRA_2", "Load LoRA", "Load Diffusion Model"), chain())
        assertEquals("fox.safetensors" to "0.8", graph.byId["Load LoRA"]!!.params.let { it["lora_name"] to it["strength_model"] })
        assertTrue("they stand somewhere", graph.nodes.all { it.id in vm.canvas.workflow.positions })
        done("set_params", """{"loras":"snow.safetensors@0.5"}""")
        assertEquals(listOf("Load LoRA", "Load Diffusion Model"), chain())
        assertEquals("snow.safetensors" to "0.5", graph.byId["Load LoRA"]!!.params.let { it["lora_name"] to it["strength_model"] })
        done("set_params", """{"loras":""}""")
        assertEquals(listOf("Load Diffusion Model"), chain())
        assertNull(graph.byId["Load LoRA"])
    }

    @Test fun nodesAreAddedAndWiredByTheirComfyNames() {
        open(COMFY_PARTS)
        val id = done("add_node", """{"type":"LatentUpscaleBy","params":{"scale_by":1.5}}""").getString("id")
        done("connect", """{"from":"KSampler:0","to":"$id","port":"samples"}""")
        assertEquals("LATENT", graph.byId[id]!!.inputs["samples"]!!.port)
        done("set_params", """{"params":{"VAE Decode":{"samples":["$id",0]}}}""")
        assertEquals(id, graph.byId["VAE Decode"]!!.inputs["samples"]!!.node)
        assertTrue(refused("connect", """{"from":"Load VAE","to":"KSampler","port":"model"}""").isNotEmpty())
        assertTrue(refused("add_node", """{"type":"KSampelr"}""").contains("KSampler"))
        val n = done("add_node", """{"type":"PrimitiveInt","params":{"value":12}}""").getString("id")
        done("connect", """{"from":"$n","to":"KSampler","port":"steps"}""")
        assertEquals("a setting takes a wire as in ComfyUI", n, graph.byId["KSampler"]!!.inputs["steps"]!!.node)
    }

    @Test fun aPictureGoesIntoLoadImageHoweverItIsSaid() {
        val f = File(app.cacheDir, "pic.png").apply { writeBytes(FakePhone.picture(64, 64)) }
        attached["attachment:1"] = f.absolutePath
        val i2i = written(latent = """["11",0]""", more = ""","10":{"class_type":"LoadImage","inputs":{"image":"attachment:1"}},"11":{"class_type":"VAEEncode","inputs":{"pixels":["10",0],"vae":["3",0]}}""")
        done("set_workflow", i2i)
        val put = graph.byId["Load Image"]!!.params[ComfyCanvas.URI].orEmpty()
        assertTrue(put, "agent_" in put)
        assertFalse("the provider is not told where", put in done("get_canvas").toString())
        // ⭐ The marker it reads back stands for the picture, in a workflow written anew too.
        done("set_workflow", i2i.replace("attachment:1", PickedForAgent.PICTURE))
        assertEquals(put, graph.byId["Load Image"]!!.params[ComfyCanvas.URI])
        open(COMFY_I2I)
        done("set_params", """{"params":{"Load Image":{"image":"attachment:1"}}}""")
        assertTrue("agent_" in graph.byId["Load Image"]!!.params[ComfyCanvas.URI].orEmpty())
        assertTrue(refused("set_params", """{"params":{"Load Image":{"image":"/sdcard/DCIM/a.jpg"}}}""").contains("input_images"))
        assertTrue(refused("set_workflow", i2i.replace("attachment:1", "attachment:7")).contains("attachment:7"))
        val notes = done("set_workflow", i2i.replace("attachment:1", "example.png")).getJSONArray("notes").toString()
        assertTrue(notes, "no picture yet" in notes)
    }

    @Test fun theNodesCanBeLookedUp() {
        val all = done("list_nodes").getJSONObject("nodes")
        assertEquals(ComfyCanvas.TYPES.size, all.keys().asSequence().sumOf { all.getJSONArray(it).length() })
        assertTrue("LoraLoaderModelOnly" in done("list_nodes", """{"query":"lora"}""").toString())
        val k = done("node_info", """{"nodes":["KSampler","Nonsense"]}""")
        assertTrue("euler" in k.at("KSampler", "inputs", "required").toString())
        assertEquals("0: LATENT (LATENT)", (k.at("KSampler", "outputs") as JSONArray).getString(0))
        assertTrue(k.getJSONObject("Nonsense").getString("error").contains("list_nodes"))
        assertTrue("fox.safetensors" in done("node_info", """{"nodes":"LoraLoaderModelOnly"}""").toString())
    }

    /** ⭐ The user: "not Nightmare's way any more". What the chat's model reads speaks of ComfyUI's nodes alone. */
    @Test fun nothingTheChatIsToldNamesTheAppsOwnNodes() {
        val said = tools.specs.toString() + AgentTools.systemPrompt("Chinese") + AgentMode.entries.joinToString { AgentTools.modeNote(it) } + done("list_flows")
        for (old in listOf("core.", "sd15", "txt2img", "img2img", "swap_t2i", "flux_edit", "Nightmare")) assertFalse(old, old in said)
        assertTrue(COMFY_PARTS in said && "KSampler" in said)
    }

    /** ⚠ The Local API's callers get what they got, and the new beside it. */
    @Test fun theLocalApisAnswersOnlyGrow() {
        open(COMFY_PARTS)
        val api = AgentTools(app, core, VmCanvasHost(vm) { it() }, phone = { fake })
        val c = api.call("get_canvas", JSONObject()).json
        assertEquals(graph.nodes.size, c.getJSONArray("nodes").length())
        assertTrue(c.getJSONArray("nodes").getJSONObject(0).has("widgets") && c.has("workflow"))
        assertTrue("txt2img" in api.call("list_flows", JSONObject()).json.toString())
    }
}
