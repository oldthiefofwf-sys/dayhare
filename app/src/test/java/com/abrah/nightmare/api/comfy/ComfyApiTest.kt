package com.abrah.nightmare.api.comfy

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.DataInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URL
import java.net.URLEncoder
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Base64

/** ⭐⭐ The calls a ComfyUI client makes, over a real port, with [FakePhone] behind them: what they answer, and the events of `/ws`. */
@RunWith(RobolectricTestRunner::class)
class ComfyApiTest {
    private lateinit var root: File
    private lateinit var phone: FakePhone
    private lateinit var server: Pair<com.abrah.nightmare.api.MiniHttp, ComfyApi>
    private val port get() = server.first.boundPort

    @Before fun open() { root = Files.createTempDirectory("comfy").toFile(); phone = FakePhone(listOf(com.abrah.nightmare.ModelCatalog.byId("anythingv5")!!), stepMs = 10); server = ComfyDevServer.start(0, root, phone) }
    @After fun close() { server.second.close(); server.first.stop(); root.deleteRecursively() }

    private class Answer(val code: Int, val type: String, val bytes: ByteArray) {
        val text get() = String(bytes, Charsets.UTF_8)
        val json get() = JSONObject(text)
    }

    private fun call(method: String, path: String, body: ByteArray? = null, type: String = "application/json"): Answer {
        val c = URL("http://127.0.0.1:$port$path").openConnection(java.net.Proxy.NO_PROXY) as HttpURLConnection
        c.requestMethod = method
        if (body != null) { c.doOutput = true; c.setRequestProperty("Content-Type", type); c.outputStream.use { it.write(body) } }
        val code = c.responseCode
        return Answer(code, c.contentType.orEmpty(), (if (code < 400) c.inputStream else c.errorStream)?.use { it.readBytes() } ?: ByteArray(0))
    }

    private fun post(path: String, body: JSONObject) = call("POST", path, body.toString().toByteArray())

    private fun flow(seed: Long = 5, steps: Int = 4, images: String = "SaveImage") = JSONObject("""
        {"3":{"class_type":"KSampler","inputs":{"seed":$seed,"steps":$steps,"cfg":7,"sampler_name":"euler","scheduler":"normal","denoise":1,"model":["4",0],"positive":["6",0],"negative":["7",0],"latent_image":["5",0]}},
        "4":{"class_type":"CheckpointLoaderSimple","inputs":{"ckpt_name":"anythingv5"}},
        "5":{"class_type":"EmptyLatentImage","inputs":{"width":512,"height":512,"batch_size":1}},
        "6":{"class_type":"CLIPTextEncode","inputs":{"text":"a cat","clip":["4",1]}},
        "7":{"class_type":"CLIPTextEncode","inputs":{"text":"bad","clip":["4",1]}},
        "8":{"class_type":"VAEDecode","inputs":{"samples":["3",0],"vae":["4",2]}},
        "9":{"class_type":"$images","inputs":{${if (images == "SaveImage") "\"filename_prefix\":\"ComfyUI\"," else ""}"images":["8",0]}}}""")

    private fun send(flow: JSONObject, client: String? = null): String =
        post("/prompt", JSONObject().put("prompt", flow).apply { client?.let { put("client_id", it) } }).also { assertEquals(it.text, 200, it.code) }.json.getString("prompt_id")

    private fun <T> until(what: String, look: () -> T?): T {
        val end = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < end) { look()?.let { return it }; Thread.sleep(20) }
        throw AssertionError("no $what in 15 s")
    }

    private fun history(id: String) = until("history of $id") { call("GET", "/history/$id").json.optJSONObject(id) }

    @Test fun aWorkflowIsQueuedMadeAndFetched() {
        val a = post("/prompt", JSONObject().put("prompt", flow()))
        assertEquals(setOf("prompt_id", "number", "node_errors", "notes"), a.json.keys().asSequence().toSet())
        val h = history(a.json.getString("prompt_id"))
        assertEquals("success", h.getJSONObject("status").getString("status_str"))
        assertTrue(h.getJSONObject("status").getBoolean("completed"))
        val i = h.getJSONObject("outputs").getJSONObject("9").getJSONArray("images").getJSONObject(0)
        assertEquals("output", i.getString("type"))
        val v = call("GET", "/view?filename=${i.getString("filename")}&subfolder=&type=output")
        assertEquals("image/png", v.type)
        // ⭐ The workflow is in the picture, as ComfyUI puts it there.
        assertTrue("prompt\u0000{" in String(v.bytes, Charsets.ISO_8859_1))
    }

    @Test fun aRefusalHasComfyUisShapeAndNamesTheNode() {
        val a = post("/prompt", JSONObject().put("prompt", flow().apply { getJSONObject("4").getJSONObject("inputs").put("ckpt_name", "x.safetensors") }))
        assertEquals(400, a.code)
        assertEquals("prompt_outputs_failed_validation", a.json.getJSONObject("error").getString("type"))
        val e = a.json.getJSONObject("node_errors").getJSONObject("4")
        assertEquals("CheckpointLoaderSimple", e.getString("class_type"))
        assertEquals("9", e.getJSONArray("dependent_outputs").getString(0))
        assertEquals("value_not_in_list", e.getJSONArray("errors").getJSONObject(0).getString("type"))
        assertTrue(a.text, "anythingv5" in e.getJSONArray("errors").getJSONObject(0).getJSONObject("extra_info").getString("use_instead"))
        assertEquals("nothing ran", 0, phone.jobs.size)
        assertEquals("no_prompt", call("POST", "/prompt", "{}".toByteArray()).json.getJSONObject("error").getString("type"))
        assertEquals(400, call("POST", "/prompt", "{oops".toByteArray()).code)
    }

    @Test fun aCheckRunsNothingAndABareWorkflowIsTaken() {
        assertTrue(post("/prompt", JSONObject().put("prompt", flow()).put("check_only", true)).json.getBoolean("valid"))
        assertEquals(0, phone.jobs.size)
        history(post("/prompt", flow()).json.getString("prompt_id"))
        assertEquals(1, phone.jobs.size)
    }

    @Test fun theQueueIsSeenChangedAndStopped() {
        val ids = (1..3L).map { send(flow(seed = it, steps = 60)) }
        val q = until("a queue") { call("GET", "/queue").json.takeIf { it.getJSONArray("queue_running").length() == 1 && it.getJSONArray("queue_pending").length() == 2 } }
        assertEquals(ids[0], q.getJSONArray("queue_running").getJSONArray(0).getString(1))
        assertEquals(3, call("GET", "/prompt").json.getJSONObject("exec_info").getInt("queue_remaining"))
        assertEquals(200, post("/queue", JSONObject().put("delete", JSONArray(listOf(ids[2])))).code)
        assertEquals(200, call("POST", "/interrupt", ByteArray(0)).code)
        val h = history(ids[0]).getJSONObject("status")
        assertEquals("error", h.getString("status_str"))
        assertTrue(h.toString(), "execution_interrupted" in h.toString())
        assertEquals("success", history(ids[1]).getJSONObject("status").getString("status_str"))
        assertFalse(call("GET", "/history").json.has(ids[2]))
        post("/history", JSONObject().put("clear", true))
        assertEquals(0, call("GET", "/history").json.length())
    }

    @Test fun aRenderThatFailsIsAnErrorInTheHistoryAndTheNextOneRuns() {
        phone.fail = "the engine ended"
        val h = history(send(flow(1)))
        assertEquals("error", h.getJSONObject("status").getString("status_str"))
        assertTrue(h.toString(), "the engine ended" in h.toString())
        phone.fail = null
        assertEquals("success", history(send(flow(2))).getJSONObject("status").getString("status_str"))
    }

    private fun upload(name: String, bytes: ByteArray, vararg fields: Pair<String, String>): Answer {
        val b = "----x"
        val body = fields.joinToString("") { "--$b\r\nContent-Disposition: form-data; name=\"${it.first}\"\r\n\r\n${it.second}\r\n" }.toByteArray() +
            "--$b\r\nContent-Disposition: form-data; name=\"image\"; filename=\"$name\"\r\nContent-Type: image/png\r\n\r\n".toByteArray() + bytes + "\r\n--$b--\r\n".toByteArray()
        return call("POST", "/upload/image", body, "multipart/form-data; boundary=$b")
    }

    @Test fun picturesGoUpAndComeBackAndStayInTheirFolders() {
        val png = FakePhone.picture(40, 30)
        assertEquals("""{"name":"a.png","subfolder":"","type":"input"}""", upload("a.png", png).text)
        assertEquals("the same picture again is the same file", "a.png", upload("a.png", png).json.getString("name"))
        assertEquals("another one never replaces it", "a (1).png", upload("a.png", FakePhone.picture(41, 30)).json.getString("name"))
        assertEquals("unless it is asked to", "a.png", upload("a.png", FakePhone.picture(42, 30), "overwrite" to "true").json.getString("name"))
        assertEquals("猫.png", upload("猫.png", png).json.getString("name"))
        assertArrayEquals(png, call("GET", "/view?type=input&filename=" + URLEncoder.encode("猫.png", "UTF-8")).bytes)
        assertEquals(400, upload("t.png", "not a picture".toByteArray()).code)
        // ⚠ Nothing outside: not by the name, not by the subfolder, not when reading.
        File(root.parentFile, "outside-${root.name}.png").apply { writeBytes(png) }.let { out ->
            try {
                assertTrue(call("GET", "/view?type=input&filename=" + URLEncoder.encode("../../${out.name}", "UTF-8")).code in 400..404)
                assertTrue(call("GET", "/view?type=input&subfolder=..%2F..&filename=${out.name}").code in 400..404)
                assertEquals(400, upload("b.png", png, "subfolder" to "../..").code)
            } finally { out.delete() }
        }
    }

    @Test fun theNodesListWhatThePhoneHas() {
        val o = call("GET", "/object_info/CheckpointLoaderSimple").json.getJSONObject("CheckpointLoaderSimple")
        assertEquals("anythingv5", o.getJSONObject("input").getJSONObject("required").getJSONArray("ckpt_name").getJSONArray(0).getString(0))
        assertEquals("""["MODEL","CLIP","VAE"]""", o.getJSONArray("output").toString())
        val all = call("GET", "/object_info").json
        assertEquals(ComfyNodes.ALL.keys, all.keys().asSequence().toSet())
        assertEquals("""["anythingv5"]""", call("GET", "/models/checkpoints").text)
        for (p in listOf("/system_stats", "/features", "/embeddings", "/extensions", "/api/queue", "/comfy/queue", "/comfy/api/queue", "/api/jobs")) assertEquals(p, 200, call("GET", p).code)
        assertEquals(404, call("GET", "/api/nothing").code)
        assertEquals(405, call("GET", "/interrupt").code)
    }

    /** A WebSocket as a client of RFC 6455 opens it. */
    private inner class Ws(client: String) : AutoCloseable {
        private val s = Socket("127.0.0.1", port).apply { soTimeout = 15_000 }
        private val input = DataInputStream(s.getInputStream().buffered())
        val head: String

        init {
            val key = Base64.getEncoder().encodeToString(ByteArray(16) { it.toByte() })
            s.getOutputStream().write("GET /ws?clientId=$client HTTP/1.1\r\nHost: x\r\nUpgrade: websocket\r\nConnection: keep-alive, Upgrade\r\nSec-WebSocket-Key: $key\r\nSec-WebSocket-Version: 13\r\n\r\n".toByteArray())
            head = buildString { while (!endsWith("\r\n\r\n")) append(input.readByte().toInt().toChar()) }
            val accept = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()))
            assertTrue(head, head.startsWith("HTTP/1.1 101") && accept in head)
        }

        /** The next message: text as a JSONObject, a picture as bytes. */
        fun next(): Any {
            while (true) {
                val op = input.readUnsignedByte() and 15
                var n = input.readUnsignedByte().toLong()
                if (n == 126L) n = input.readUnsignedShort().toLong() else if (n == 127L) n = input.readLong()
                val data = ByteArray(n.toInt()).also { input.readFully(it) }
                if (op == 1) return JSONObject(String(data, Charsets.UTF_8))
                if (op == 2) return data
            }
        }

        override fun close() = s.close()
    }

    @Test fun theEventsOfARunComeOverTheSocketInComfyUisOrder() {
        Ws("me").use { ws ->
            val first = ws.next() as JSONObject
            assertEquals("status" to "me", first.getString("type") to first.getJSONObject("data").getString("sid"))
            Ws("somebody-else").use { other ->
                other.next()
                phone.uncounted = true
                val id = send(flow(images = "SaveImageWebsocket"), "me")
                val seen = ArrayList<String>()
                var picture: ByteArray? = null
                while (true) {
                    val m = ws.next()
                    if (m is ByteArray) { picture = m; continue }
                    val d = (m as JSONObject).getJSONObject("data")
                    val type = m.getString("type")
                    if (type == "status") continue
                    assertEquals(id, d.getString("prompt_id"))
                    if (type != "progress_state") seen += if (type == "executing") "executing ${d.opt("node")}" else type
                    if (type == "executing" && d.isNull("node")) break
                }
                assertEquals("execution_start", seen.first())
                assertTrue(seen.toString(), seen.indexOf("executing 3") < seen.indexOf("progress") && seen.lastIndexOf("progress") < seen.indexOf("executing 8"))
                assertEquals(seen.toString(), 4, seen.count { it == "progress" })
                assertTrue(seen.toString(), "execution_success" in seen)
                // 1: a preview; 2: a PNG; then the picture.
                assertArrayEquals(byteArrayOf(0, 0, 0, 1, 0, 0, 0, 2, 0x89.toByte(), 'P'.code.toByte()), picture!!.copyOf(10))
                // ⚠ Another client hears of the queue, never of this one's run.
                assertEquals("status", (other.next() as JSONObject).getString("type"))
            }
        }
    }

    @Test fun aClientThatCannotOpenASocketIsToldSo() {
        assertEquals(400, call("GET", "/ws").code)
        val open = List(ComfySockets.MAX) { Ws("c$it") }
        val s = Socket("127.0.0.1", port).apply { soTimeout = 15_000 }
        s.getOutputStream().write("GET /ws HTTP/1.1\r\nHost: x\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: AAAAAAAAAAAAAAAAAAAAAA==\r\n\r\n".toByteArray())
        assertTrue(s.getInputStream().bufferedReader().readLine().startsWith("HTTP/1.1 503"))
        s.close()
        open.forEach { it.close() }
        // Their places are free again once their threads have seen the end.
        until("a free place") { runCatching { Ws("again").close(); true }.getOrNull() }
    }
}
