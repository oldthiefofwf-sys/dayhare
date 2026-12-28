package com.abrah.nightmare.api

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.BackendProcess
import com.abrah.nightmare.HarnessOps
import com.abrah.nightmare.IMAGE_SAMPLER_TYPES
import com.abrah.nightmare.LoraLibrary
import com.abrah.nightmare.LoraNotes
import com.abrah.nightmare.RenderSettings
import com.abrah.nightmare.SdSampler
import com.abrah.nightmare.agent.AgentTools
import com.abrah.nightmare.canvas.RECIPES
import com.abrah.nightmare.canvas.WorkflowStore
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File

/**
 * ⭐⭐ The chat's tools over the Local API ([ApiTools]): the same tools, on a canvas of the API's own, behind the same token,
 * and a delete or a replace still waits for a tap on the phone ([PhoneAsk]).
 */
@RunWith(RobolectricTestRunner::class)
class ApiToolsTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val core = ApiCore(app, HarnessOps(app, object : HarnessOps.Sink { override fun say(text: String, bad: Boolean) {} }), "api")
    private val asked = mutableListOf<String>()
    private var tap = AgentTools.CANCEL
    private var canvas = ApiCanvas(app, core.ops::nodeTypes)
    private var tools = ApiTools(app, core, canvas) { q, _ -> asked += q; tap }
    private val loras = BackendProcess.lorasDir(app).apply { mkdirs() }
    private val flows = WorkflowStore(File(app.filesDir, "workflows"))

    @After
    fun clean() {
        loras.deleteRecursively()
        listOf("api", "workflows", "sent").forEach { File(app.filesDir, it).deleteRecursively() }
        app.getSharedPreferences("nightmare_api_canvas", 0).edit().clear().commit()
    }

    private fun call(name: String, args: String = "{}") = tools.call(name, JSONObject(args))

    private fun refused(code: Int, block: () -> Unit): String {
        try {
            block()
        } catch (e: ApiError) {
            assertEquals(e.message, code, e.code)
            return e.message.orEmpty()
        }
        fail("expected a $code")
        return ""
    }

    private val graph get() = canvas.workflow().graph
    private val sampler get() = graph.nodes.first { it.type in IMAGE_SAMPLER_TYPES }.id

    /** A canvas from an earlier start of the service, on what that one kept. */
    private fun restarted() {
        canvas = ApiCanvas(app, core.ops::nodeTypes)
        tools = ApiTools(app, core, canvas) { q, _ -> asked += q; tap }
    }

    // ---- what is there ---------------------------------------------------------------------------------------------

    /** ⭐⭐ The user's ask: everything the chat has. A tool added to the chat is here without a line, or this test says so. */
    @Test
    fun everyToolOfTheChatIsOnTheApi() {
        fun names(specs: org.json.JSONArray) = (0 until specs.length()).map { specs.getJSONObject(it).getJSONObject("function").getString("name") }
        val chat = names(AgentTools(app, core, canvas).specs)
        assertEquals("and one more, for a run nobody waits for", chat + ApiTools.STATUS, names(tools.list().getJSONArray("tools")))
        assertTrue(chat.containsAll(listOf("list_loras", "search_loras", "download_lora", "delete_lora", "civitai_settings", "add_node", "connect", "save_flow", "run")))
        assertTrue(refused(404) { call("format_phone") }.contains("GET /tools"))
    }

    /** ⭐ What only the API's tools take is in their schema, and nothing there speaks of a chat or of the canvas on the screen. */
    @Test
    fun theSchemasSayWhatTheApisToolsTake() {
        val specs = tools.list().getJSONArray("tools")
        val by = (0 until specs.length()).map { specs.getJSONObject(it).getJSONObject("function") }.associateBy { it.getString("name") }
        fun props(n: String) = by.getValue(n).getJSONObject("parameters").getJSONObject("properties")
        assertTrue(props("search_loras").has("model") && props("download_lora").has("model"))
        assertTrue(props("new_flow").has("unsaved"))
        assertTrue(props("set_params").has("images"))
        assertTrue(props("run").has("wait") && props("download_lora").has("wait") && props("run_status").has("wait"))
        assertFalse("attachment:N" in props("set_params").toString())
        // ⚠ The chat's own schemas are left as they are.
        val chat = AgentTools(app, core, canvas).specs.toString()
        assertFalse("unsaved\":{" in chat)
        assertTrue("attachment:N" in chat)
    }

    // ---- the canvas ------------------------------------------------------------------------------------------------

    /** ⭐ A flow built node by node, as in the chat, and it is what `/run` and `/flows` call `api`. */
    @Test
    fun aFlowIsBuiltOnTheApisOwnCanvas() {
        call("new_flow", """{"flow":"txt2img"}""")
        call("set_params", """{"prompt":"a lighthouse","steps":12}""")
        assertEquals("12", graph.byId[sampler]!!.params["steps"])
        val id = call("add_node", """{"type":"core.image"}""").getString("id")
        call("connect", """{"from":"$id","to":"$sampler","port":"image"}""")
        assertEquals(id, graph.byId[sampler]!!.inputs["image"]?.node)
        call("disconnect", """{"to":"$sampler","port":"image"}""")
        call("remove_node", """{"id":"$id"}""")
        assertNull(graph.byId[id])
        assertTrue(refused(400) { call("set_params", """{"params":{"$sampler":{"colour":"red"}}}""") }.contains("colour"))
        assertEquals(graph, core.workflowFor(ApiCore.API_CANVAS).graph)
        assertTrue(core.flows().getJSONArray("saved").toString().contains("\"api\""))
        assertTrue(core.flowSchema("api").getJSONArray("nodes").length() >= 3)
        // ⚠ The chat's core has no such flow.
        val chat = ApiCore(app, core.ops, "agent")
        assertEquals(404, runCatching { chat.workflowFor("api") }.exceptionOrNull().let { (it as ApiError).code })
        assertFalse(chat.flows().getJSONArray("saved").toString().contains("\"api\""))
    }

    /** ⚠⚠ The person's canvas is not the API's: nothing here writes the app's autosave. */
    @Test
    fun thePhonesCanvasIsLeftAlone() {
        flows.save("current", RECIPES.first { it.id == "img2img" }.build(), core.ops.nodeTypes())
        val before = flows.file("current").readText()
        call("new_flow", """{"flow":"txt2img"}""")
        call("set_params", """{"prompt":"a fox"}""")
        assertEquals(before, flows.file("current").readText())
        // ⭐ …and a copy of it can be opened.
        call("new_flow", """{"flow":"current","unsaved":"discard"}""")
        assertTrue(graph.nodes.any { it.type == "core.image" })
        assertEquals(before, flows.file("current").readText())
    }

    /** ⭐ Unsaved edits are never dropped without a word, and no one is asked on the phone about a program's scratch. */
    @Test
    fun unsavedEditsNeedTheCallersWord() {
        call("new_flow", """{"flow":"txt2img"}""")
        call("set_params", """{"prompt":"a lighthouse"}""")
        val held = graph
        assertTrue(refused(409) { call("new_flow", """{"flow":"img2img"}""") }.contains("unsaved"))
        refused(400) { call("new_flow", """{"flow":"img2img","unsaved":"yes"}""") }
        assertEquals(held, graph)
        call("new_flow", """{"flow":"img2img","unsaved":"save"}""")
        assertEquals(listOf("txt2img_01"), flows.saved().map { it.name })
        assertEquals("a lighthouse", flows.load("txt2img_01")!!.workflow.graph.nodes.first { it.type == "core.prompt" }.params["prompt"])
        call("set_params", """{"prompt":"a fox"}""")
        call("new_flow", """{"flow":"txt2img","unsaved":"discard"}""")
        assertEquals(1, flows.saved().size)
        assertTrue(asked.isEmpty())
    }

    /** ⭐⭐ The person's saved flow is replaced only by their tap, also when this canvas was opened from it. */
    @Test
    fun aSavedFlowIsReplacedOnlyByATapOnThePhone() {
        flows.save("harbour", RECIPES.first { it.id == "img2img" }.build(), core.ops.nodeTypes())
        val theirs = flows.file("harbour").readText()
        call("new_flow", """{"flow":"saved:harbour"}""")
        call("set_params", """{"steps":9}""")
        assertTrue(refused(403) { call("save_flow", """{"name":"harbour"}""") }.contains("harbour"))
        assertEquals(1, asked.size)
        assertEquals(theirs, flows.file("harbour").readText())
        tap = AgentTools.REPLACE
        assertEquals("harbour", call("save_flow", """{"name":"harbour"}""").getString("saved"))
        assertNotEquals(theirs, flows.file("harbour").readText())
        refused(400) { call("save_flow", """{"name":"../x"}""") }
    }

    /** ⭐ A flow the API saved is its own to save again, until the person changes it in the app. */
    @Test
    fun itsOwnSavedFlowIsNotAskedAboutUntilThePersonChangesIt() {
        call("new_flow", """{"flow":"txt2img"}""")
        assertEquals("fox", call("save_flow", """{"name":"fox"}""").getString("saved"))
        call("set_params", """{"steps":9}""")
        assertEquals("fox", call("save_flow").getString("saved"))
        assertTrue(asked.isEmpty())
        assertTrue(flows.file("fox").setLastModified(1_000_000L))
        call("set_params", """{"steps":10}""")
        refused(403) { call("save_flow", """{"name":"fox"}""") }
        assertEquals(1, asked.size)
    }

    /** ⭐ The service restarts under Android's hand: the flow, its name and its unsaved edits are still there. */
    @Test
    fun theCanvasOutlivesARestart() {
        call("new_flow", """{"flow":"txt2img"}""")
        call("save_flow", """{"name":"fox"}""")
        restarted()
        assertEquals("fox" to false, canvas.flowState())
        call("set_params", """{"prompt":"a lighthouse"}""")
        val held = graph
        restarted()
        assertEquals(held, graph)
        assertEquals("fox" to true, canvas.flowState())
    }

    /** ⭐ A picture sent with `set_params` is the flow's own file, and nothing else on the phone can be named. */
    @Test
    fun aPictureIsPlacedAndAPathIsRefused() {
        call("new_flow", """{"flow":"img2img"}""")
        val image = graph.nodes.first { it.type == "core.image" }.id
        val b64 = android.util.Base64.encodeToString("png".toByteArray(), android.util.Base64.NO_WRAP)
        call("set_params", """{"images":{"$image":"data:image/png;base64,$b64"},"steps":9}""")
        val uri = graph.byId[image]!!.params["uri"]!!
        assertEquals("png", File(uri).readText())
        assertEquals("9", graph.byId[sampler]!!.params["steps"])
        assertTrue("no upload is left", File(app.cacheDir, "api/uploads").list().orEmpty().isEmpty())
        for (bad in listOf("/data/user/0/x/files/a.png", "content://media/external/images/media/1")) {
            refused(400) { call("set_params", """{"params":{"$image":{"uri":"$bad"}}}""") }
        }
        assertEquals(uri, graph.byId[image]!!.params["uri"])
        refused(400) { call("set_params", """{"images":{"$sampler":"$b64"}}""") }
        // ⚠ The file it holds is not named to the caller.
        assertFalse(uri in call("get_canvas").toString().replace("\\/", "/"))
    }

    /** ⭐ `run` is `/run` on this canvas: what it cannot render is refused before anything starts, with the reason. */
    @Test
    fun runRendersThisCanvasThroughTheSameChecks() {
        call("new_flow", """{"flow":"txt2img"}""")
        assertTrue(refused(409) { tools.prepare("run", JSONObject()) }.contains("not installed"))
        assertTrue(refused(400) { tools.prepare("run", JSONObject("""{"colour":"red"}""")) }.contains("colour"))
        assertTrue(refused(403) { tools.prepare("run", JSONObject("""{"prompt":"nsfw, child"}""")) }.contains("refused"))
    }

    // ---- LoRAs -----------------------------------------------------------------------------------------------------

    private fun lora(name: String) = File(loras, name).apply { writeText("weights of $name") }

    @Test
    fun theLorasAreListedWithTheirBaseAndTrigger() {
        lora("fox.safetensors")
        File(loras, "readme.txt").writeText("x")
        LoraNotes.write(loras, "fox.safetensors", "fox style\nuse at 0.8")
        LoraLibrary.setBase(app, "fox.safetensors", LoraLibrary.Base.SDXL)
        val a = call("list_loras").getJSONArray("loras")
        assertEquals(1, a.length())
        val l = a.getJSONObject(0)
        assertEquals("fox.safetensors", l.getString("name"))
        assertEquals("fox style", l.getString("trigger"))
        assertEquals("SDXL", l.getString("base"))
        LoraLibrary.setBase(app, "fox.safetensors", null)
    }

    /** ⭐⭐ A delete waits for the tap, takes the file alone, and every node cache forgets what it made with it. */
    @Test
    fun aLoraIsDeletedOnlyByATapOnThePhone() {
        val f = lora("fox.safetensors")
        refused(404) { call("delete_lora", """{"name":"nope.safetensors"}""") }
        refused(404) { call("delete_lora", """{"name":"../_loras/fox.safetensors"}""") }
        assertTrue("nothing to ask about", asked.isEmpty())
        refused(403) { call("delete_lora", """{"name":"fox.safetensors"}""") }
        assertTrue(f.isFile)
        val renders = RenderSettings.version
        val list = LoraLibrary.version
        tap = AgentTools.DELETE
        assertEquals("fox.safetensors", call("delete_lora", """{"name":"fox.safetensors"}""").getString("deleted"))
        assertFalse(f.exists())
        assertTrue(RenderSettings.version > renders)
        assertTrue("the app reads its list again", LoraLibrary.version > list)
    }

    /** ⭐ The search and the download go by a model the call names, or by the canvas's; never a guess. */
    @Test
    fun aSearchNeedsAModelThatIsHere() {
        assertTrue(refused(409) { call("search_loras", """{"query":"fox","model":"no-such-model"}""") }.contains("not installed"))
        call("new_flow", """{"flow":"txt2img"}""")
        canvas.edit { s -> s.removeNode(sampler) }
        assertTrue(refused(400) { call("search_loras", """{"query":"fox"}""") }.contains("no sampler"))
        assertTrue(refused(400) { call("download_lora", """{"source":"civitai"}""") }.contains("bad arguments"))
    }

    /** ⭐ `POST /cancel` meets a download at any moment of it, the look-up included, and only one runs at a time. */
    @Test
    fun aCancelStopsTheDownloadAndASecondOneWaits() {
        assertFalse("nothing to stop", tools.cancelDownload())
        canvas.fetching {
            assertFalse(canvas.stopped)
            refused(409) { canvas.fetching { } }
            assertTrue(tools.cancelDownload())
            assertTrue(canvas.stopped)
        }
        canvas.fetching { assertFalse("a new one starts clean", canvas.stopped) }
    }

    /** ⭐ Which models take a LoRA, by the render's own rule. */
    @Test
    fun theModelsSayWhetherTheyTakeLoras() {
        fun takes(id: String) = ApiCore.takesLoras(com.abrah.nightmare.ModelCatalog.byId(id)!!)
        assertFalse("plain SD 1.5 has its weights baked", takes("absolutereality"))
        for (s in com.abrah.nightmare.ModelCatalog.builtIn) {
            val type = core.ops.nodeTypes()[SdSampler.typeFor(s.family, false)]
            if (ApiCore.takesLoras(s)) assertTrue("${s.id} has no loras setting", type!!.widgets.any { it.name == SdSampler.LORAS })
        }
        assertTrue(com.abrah.nightmare.ModelCatalog.builtIn.any { ApiCore.takesLoras(it) })
        assertFalse("Motion transfer takes none", ApiCore.takesLoras(com.abrah.nightmare.ModelCatalog.WAN22_FUN))
    }

    // ---- the question on the phone ---------------------------------------------------------------------------------

    private val nm get() = app.getSystemService(NotificationManager::class.java)

    /** Asks off the main thread, as a server's worker does, and hands the notification to [answer]. */
    private fun asking(waitMs: Long = 20_000, answer: (Notification) -> Unit): Result<String> {
        var out: Result<String>? = null
        val t = Thread { out = runCatching { PhoneAsk(app, waitMs).ask("Delete the LoRA “fox”?", listOf(AgentTools.DELETE, AgentTools.CANCEL)) } }
        t.start()
        val until = System.currentTimeMillis() + 20_000
        var seen = false
        while (t.isAlive && System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            if (!seen) shadowOf(nm).allNotifications.firstOrNull { it.channelId == PhoneAsk.CHANNEL }?.let { seen = true; answer(it) }
            Thread.sleep(5)
        }
        assertFalse("still waiting", t.isAlive)
        assertTrue("the question is gone from the shade", shadowOf(nm).allNotifications.none { it.channelId == PhoneAsk.CHANNEL })
        return out!!
    }

    @Test
    fun onlyTheTapOnThePhoneAnswers() {
        assertEquals(AgentTools.DELETE, asking { n ->
            assertTrue(n.extras.getCharSequence(Notification.EXTRA_TEXT).toString().contains("fox"))
            n.actions[0].actionIntent.send()
        }.getOrThrow())
        assertEquals(AgentTools.CANCEL, asking { it.actions[1].actionIntent.send() }.getOrThrow())
        assertEquals("swiped away", AgentTools.CANCEL, asking { it.deleteIntent.send() }.getOrThrow())
    }

    /** ⚠ No answer is a no, said as one; and with notifications off nobody was asked, which is said too. */
    @Test
    fun noAnswerIsANo() {
        val silent = asking(waitMs = 300) { }.exceptionOrNull() as ApiError
        assertEquals(403, silent.code)
        assertTrue(silent.message!!, "nobody answered" in silent.message!!)
        shadowOf(nm).setNotificationsEnabled(false)
        try {
            val e = runCatching { PhoneAsk(app, 300).ask("Delete?", listOf(AgentTools.DELETE, AgentTools.CANCEL)) }.exceptionOrNull() as ApiError
            assertEquals(403, e.code)
            assertTrue("notifications are off" in e.message!!)
        } finally {
            shadowOf(nm).setNotificationsEnabled(true)
        }
    }

    // ---- over HTTP -------------------------------------------------------------------------------------------------

    private fun http(api: NightmareApi, method: String, path: String, body: String = "", token: String? = ApiSettings.token(app)): Pair<Int, String> {
        val s = MiniHttp(0, api::handle, admit = api::authorized)
        s.start()
        try {
            val c = java.net.URL("http://127.0.0.1:${s.boundPort}$path").openConnection() as java.net.HttpURLConnection
            c.requestMethod = method
            token?.let { c.setRequestProperty("Authorization", "Bearer $it") }
            if (method == "POST") {
                c.doOutput = true
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = c.responseCode
            return code to (if (code < 400) c.inputStream else c.errorStream).bufferedReader().readText()
        } finally {
            s.stop()
        }
    }

    /** ⭐⭐ Every new route asks for the token, and the answers are those of the tools. */
    @Test
    fun theRoutesNeedTheTokenAndAnswer() {
        lora("fox.safetensors")
        val api = NightmareApi(app)
        for ((m, p) in listOf("GET" to "/tools", "GET" to "/loras", "POST" to "/tools/list_loras", "POST" to "/tools/delete_lora", "GET" to "/sdapi/v1/loras",
            "GET" to "/runs", "GET" to "/runs/last", "POST" to "/tools/run_status")) {
            assertEquals("$m $p with no token", 401, http(api, m, p, "{}", token = null).first)
            assertEquals("$m $p with another", 401, http(api, m, p, "{}", token = "x").first)
        }
        assertTrue(File(loras, "fox.safetensors").isFile)
        assertTrue(http(api, "GET", "/tools").second.contains("search_loras"))
        assertTrue(http(api, "GET", "/loras").second.contains("fox.safetensors"))
        assertEquals(http(api, "GET", "/loras"), http(api, "POST", "/tools/list_loras"))
        assertEquals("fox", org.json.JSONArray(http(api, "GET", "/sdapi/v1/loras").second).getJSONObject(0).getString("name"))
        assertEquals(200, http(api, "POST", "/tools/new_flow", """{"flow":"img2img"}""").first)
        assertTrue(http(api, "GET", "/flows/api").second.contains("core.image"))
        assertEquals(400, http(api, "POST", "/tools/set_params", "not json").first)
        assertEquals(404, http(api, "POST", "/tools/nope", "{}").first)
        assertEquals(405, http(api, "GET", "/tools/list_loras").first)
        assertEquals(405, http(api, "POST", "/loras", "{}").first)
        // ⭐ A refusal known at once is a plain status even for a stream; one met on the way ends it as an event.
        assertEquals(409, http(api, "POST", "/tools/run", """{"stream":true}""").first)
        val (code, text) = http(api, "POST", "/tools/download_lora", """{"source":"civitai","id":"1","model":"none","stream":true}""")
        assertEquals(200, code)
        assertTrue(text, text.startsWith("event: error\n") && "not installed" in text)
        // ⭐ A run started without waiting: refused at once like any other, and a tool that ends at once takes no wait.
        assertEquals(409, http(api, "POST", "/tools/run", """{"wait":0}""").first)
        assertEquals(400, http(api, "POST", "/tools/list_loras", """{"wait":0}""").first)
        assertEquals(400, http(api, "POST", "/tools/run", """{"wait":0,"stream":true}""").first)
        assertEquals("""{"runs":[]}""", http(api, "GET", "/runs").second)
        assertEquals(404, http(api, "GET", "/runs/last").first)
        assertEquals(404, http(api, "GET", "/runs/r1?wait=5").first)
        assertEquals(400, http(api, "GET", "/runs/r1?wait=soon").first)
        assertEquals(405, http(api, "POST", "/runs", "{}").first)
        assertTrue(http(api, "GET", "/tools").second.contains("run_status"))
        assertEquals(202, http(api, "POST", "/tools/download_lora", """{"source":"civitai","id":"1","model":"none","wait":0}""").first)
        val down = JSONObject(http(api, "GET", "/runs").second).getJSONArray("runs").getJSONObject(0).getString("run")
        val said = JSONObject(http(api, "GET", "/runs/$down?wait=10").second)
        assertEquals("error", said.getString("state"))
        assertTrue(said.toString(), "not installed" in said.getString("error"))
        assertEquals(said.toString(), http(api, "POST", "/tools/run_status", """{"run":"$down"}""").second)
        // What was there answers as before.
        assertEquals("""{"cancelled":false}""", http(api, "POST", "/cancel").second)
        assertEquals(200, http(api, "GET", "/models").first)
    }
}
