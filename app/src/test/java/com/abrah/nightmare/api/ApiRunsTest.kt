package com.abrah.nightmare.api

import java.io.File
import java.net.InetAddress
import java.net.Socket
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * ⭐⭐ A render whose caller does not wait for it, or gave up: it has an id at once, says how far it is, and is still found
 * when it is over ([ApiRuns]); and a stream that never goes silent.
 */
@RunWith(RobolectricTestRunner::class)  // for the real org.json: the SDK jar only has a stub of it
class ApiRunsTest {
    private val dir = File.createTempFile("runs", "").apply { delete() }
    private var now = 1_000_000L
    private var runs = ApiRuns(dir) { now }

    @After
    fun clean() { dir.deleteRecursively() }

    private fun o(s: String) = JSONObject(s)
    private fun state(id: String) = runs.json(id)!!.getString("state")

    @Test
    fun aRenderIsFollowedFromItsStartToItsPicture() {
        assertNull(runs.current)
        assertNull(runs.last)
        assertNull(runs.json("r1"))
        runs.begin("r1", ApiRuns.RENDER, "api", "a fox")
        assertEquals("r1", runs.current)
        now += 40_000
        runs.json("r1")!!.let {
            assertEquals("starting", it.getString("state"))
            assertEquals("loading the model", it.getString("stage"))
            assertEquals(40_000, it.getLong("elapsed_ms"))
            assertEquals("a fox", it.getString("prompt"))
            assertEquals("GET /runs/r1?wait=60", it.getString("next"))
            assertFalse(it.has("step"))
        }
        assertEquals("loading the model, 40 s", runs.brief("r1"))
        runs.note("r1", "node", o("""{"node":"gen","type":"flux.t2i"}"""))
        assertEquals("running", state("r1"))
        for (s in 1..3) {
            now += 30_000
            runs.note("r1", "progress", o("""{"node":"gen","step":$s,"total":12}"""))
        }
        runs.json("r1")!!.let {
            assertEquals(3, it.getInt("step"))
            assertEquals(12, it.getInt("total"))
            assertEquals("the first step's time is not counted: the model warms up in it", 30_000, it.getLong("step_ms"))
            assertEquals(270_000, it.getLong("eta_ms"))
        }
        assertEquals("step 3 of 12, 130 s", runs.brief("r1"))
        runs.note("r1", "warn", o("""{"node":"gen","text":"LoRA x was skipped"}"""))
        now += 300_000
        runs.end("r1", o("""{"run":"r1","ms":390000,"warnings":["LoRA x was skipped"],"failed":[],"results":[{"node":"out","kind":"image","url":"/results/r1/out.png"}]}"""))
        now += 1_000_000
        runs.json("r1")!!.let {
            assertEquals("done", it.getString("state"))
            assertEquals("the clock stopped with it", 430_000, it.getLong("elapsed_ms"))
            assertEquals("/results/r1/out.png", it.getJSONArray("results").getJSONObject(0).getString("url"))
            assertEquals("""["LoRA x was skipped"]""", it.getJSONArray("warnings").toString())
            for (k in listOf("next", "stage", "step", "eta_ms", "log", "error")) assertFalse(k, it.has(k))
        }
        assertNull(runs.current)
        assertEquals("still found by one that lost its answer", "r1", runs.last)
        runs.note("r1", "node", o("""{"node":"late"}"""))
        runs.end("r1", o("""{"error":"late"}"""))
        assertEquals("what is over stays as it ended", "done", state("r1"))
    }

    @Test
    fun aFailureKeepsItsLogAndACancelIsNotAFailure() {
        runs.begin("r1", ApiRuns.RENDER, "api", null)
        for (i in 1..60) runs.note("r1", "log", o("""{"node":"gen","text":"line $i"}"""))
        assertFalse("a caller that asks every minute is not sent the log every minute", runs.json("r1")!!.has("log"))
        assertTrue(runs.json("r1", log = true)!!.has("log"))
        runs.note("r1", "log", o("""{"node":"gen","text":"slow"}"""))
        runs.note("r1", "warn", o("""{"node":"gen","text":"slow"}"""))
        assertEquals("a warning that is in the log already is not there twice", 1, runs.json("r1", log = true)!!.getJSONArray("log").toString().split("slow").size - 1)
        runs.end("r1", o("""{"run":"r1","error":"the engine aborted"}"""))
        val log = runs.json("r1")!!.getJSONArray("log")
        assertEquals("line 1", log.getString(0))
        assertEquals("line 60", log.getString(log.length() - 2))
        assertEquals("… 21 lines left out …", log.getString(20))
        assertEquals("error", state("r1"))
        runs.begin("r2", ApiRuns.RENDER, "api", null)
        runs.end("r2", o("""{"run":"r2","error":"cancelled"}"""))
        assertEquals("cancelled", state("r2"))
        val list = runs.list()
        assertEquals("r2", list.getJSONObject(0).getString("run"))
        assertFalse(list.getJSONObject(1).has("log"))
    }

    @Test
    fun asecondNodeCountsItsOwnSteps() {
        runs.begin("r1", ApiRuns.RENDER, "api", null)
        runs.note("r1", "progress", o("""{"step":1,"total":4}"""))
        now += 10_000
        runs.note("r1", "progress", o("""{"step":2,"total":4}"""))
        now += 60_000
        runs.note("r1", "node", o("""{"node":"up","type":"upscale"}"""))
        runs.note("r1", "progress", o("""{"step":1,"total":9}"""))
        assertFalse("one step says nothing about the next", runs.json("r1")!!.has("eta_ms"))
        now += 2_000
        runs.note("r1", "progress", o("""{"step":2,"total":9}"""))
        assertEquals(14_000, runs.json("r1")!!.getLong("eta_ms"))
    }

    /** ⚠ Android ends an app with no warning; the caller must not wait for a render that is gone. */
    @Test
    fun aRunThatDiedWithTheAppSaysSoAndAnEndedOneIsKept() {
        runs.begin("r1", ApiRuns.RENDER, "api", "a fox")
        runs.end("r1", o("""{"run":"r1","results":[{"url":"/results/r1/out.png"}]}"""))
        now += 1000
        runs.begin("r2", ApiRuns.RENDER, "api", "a wolf")
        runs = ApiRuns(dir) { now }
        assertNull(runs.current)
        assertEquals("r2", runs.last)
        assertEquals("error", state("r2"))
        assertEquals("the app was closed while this ran. Start it again", runs.json("r2")!!.getString("error"))
        assertFalse(runs.json("r2")!!.has("next"))
        assertEquals("/results/r1/out.png", runs.json("r1")!!.getJSONArray("results").getJSONObject(0).getString("url"))
        File(dir, "broken.json").writeText("{")
        assertEquals("a record cut short is no record", 2, ApiRuns(dir) { now }.list().length())
    }

    /** ⭐ Out of memory is not a slip: the caller hears it, and what to change (Xiaomi 15, 2026-12-26). */
    @Test
    fun aRunThatDiedWithTheAppSaysWhatAndroidSaysOfIt() {
        now = 5_000
        runs.begin("r1", ApiRuns.RENDER, "api", "a fox")
        var asked = 0L
        runs = ApiRuns(dir, { asked = it; com.abrah.nightmare.CrashReport.whyEnded(android.app.ApplicationExitInfo.REASON_LOW_MEMORY, null) }) { now }
        assertEquals(5_000, asked)
        assertEquals("the app was closed while this ran (Android closed the app to free memory: close other apps on the phone, or ask for a " +
            "smaller picture, if it happens again). Start it again", runs.json("r1")!!.getString("error"))
        for (r in listOf(android.app.ApplicationExitInfo.REASON_USER_REQUESTED, android.app.ApplicationExitInfo.REASON_PACKAGE_UPDATED))
            assertNull(com.abrah.nightmare.CrashReport.whyEnded(r, "stop"))
    }

    @Test
    fun onlyTheNewestAreKept() {
        for (i in 1..ApiRuns.KEEP + 5) { now++; runs.begin("r$i", ApiRuns.RENDER, "api", null); runs.end("r$i", o("""{"run":"r$i"}""")) }
        assertEquals(ApiRuns.KEEP, runs.list().length())
        assertEquals(ApiRuns.KEEP, dir.listFiles()!!.size)
        assertNull(runs.json("r5"))
        assertNotNull(runs.json("r6"))
        assertEquals(ApiRuns.KEEP, ApiRuns(dir) { now }.list().length())
    }

    @Test
    fun aDownloadHasItsOwnAnswerAndIsNoRender() {
        runs.begin("d1", ApiRuns.DOWNLOAD, null, "12345")
        runs.note("d1", "progress", o("""{"phase":"downloading","done":10,"total":40}"""))
        runs.json("d1")!!.let {
            assertEquals(10, it.getInt("done_bytes"))
            assertEquals("downloading", it.getString("stage"))
            assertEquals("12345", it.getString("what"))
        }
        assertNull("the render slot is free", runs.current)
        assertNull(runs.last)
        runs.end("d1", o("""{"file":"fox.safetensors"}"""))
        assertEquals("fox.safetensors", runs.json("d1")!!.getJSONObject("result").getString("file"))
    }

    @Test(timeout = 20_000)
    fun waitingEndsWithTheRunOrWithTheTime() {
        runs.begin("r1", ApiRuns.RENDER, "api", null)
        val t0 = System.nanoTime()
        runs.await("r1", 150)
        assertTrue((System.nanoTime() - t0) / 1_000_000 in 140..5_000)
        assertEquals("starting", state("r1"))
        val done = Thread { runs.await("r1", 60_000) }.apply { start() }
        Thread.sleep(100)
        runs.end("r1", o("""{"run":"r1"}"""))
        done.join(5_000)
        assertFalse(done.isAlive)
        runs.await("r1", 60_000)
        runs.await("nobody", 60_000)
    }

    /** ⚠ A client that gave up leaves its wait behind; the server's threads are few. */
    @Test(timeout = 20_000)
    fun theLongestWaitingIsLetGoForANewOne() {
        runs.begin("r1", ApiRuns.RENDER, "api", null)
        val waits = (0..ApiRuns.WAITERS).map { Thread { runs.await("r1", 60_000) }.apply { start(); Thread.sleep(100) } }
        waits[0].join(5_000)
        assertFalse(waits[0].isAlive)
        assertTrue(waits.drop(1).all { it.isAlive })
        runs.end("r1", o("""{"run":"r1"}"""))
        waits.forEach { it.join(5_000) }
        assertTrue(waits.none { it.isAlive })
    }

    private fun wait(body: String) = RunRequest.parse("""{"flow":"txt2img"$body}""").wait

    @Test
    fun waitIsSecondsAndWithoutItNothingChanges() {
        assertNull(wait(""))
        assertNull(wait(""","wait":true"""))
        assertNull(wait(""","wait":null"""))
        assertEquals(0, wait(""","wait":false"""))
        assertEquals(0, wait(""","wait":0"""))
        assertEquals(25, wait(""","wait":25"""))
        assertEquals(25, wait(""","wait":"25""""))
        assertEquals(ApiRuns.MAX_WAIT_S, wait(""","wait":99999"""))
        for (bad in listOf(""","wait":"soon"""", ""","wait":-1""", ""","wait":5,"stream":true""")) {
            try { wait(bad); fail(bad) } catch (e: ApiError) { assertEquals(400, e.code) }
        }
    }

    @Test
    fun aRefusalCanNameTheRunThatIsBusy() {
        assertEquals("""{"error":"no"}""", ApiError(409, "no").json())
        val e = o(ApiError(409, "already rendering", o("""{"run":"r1","status":"/runs/r1"}""")).json())
        assertEquals("r1", e.getString("run"))
        assertEquals("already rendering", e.getString("error"))
    }

    @Test
    fun aLogLineNeverSaysWhereAFileIs() {
        assertEquals("loading fox.gguf (4.1 GB)", ApiRuns.withoutPaths("loading /storage/emulated/0/Download/Nightmare/fox.gguf (4.1 GB)"))
        assertEquals("cache x, 50% and/or 1/2", ApiRuns.withoutPaths("cache /data/user/0/com.abrah.nightmare.api/cache/x, 50% and/or 1/2"))
    }

    /** ⚠ A second pass counts from 0 again, and another node may be at the same step: both are news. */
    @Test
    fun aStepIsToldOnce() {
        val told = ArrayList<String>()
        val tell = ApiCore.eachStepOnce { id, step, total -> told += "$id $step/$total" }
        for ((id, step) in listOf("a" to 0, "a" to 0, "a" to 1, "a" to 1, "a" to 1, "a" to 2, "a" to 0, "a" to 0, "b" to 0)) tell(id, step, 2)
        assertEquals(listOf("a 0/2", "a 1/2", "a 2/2", "a 0/2", "b 0/2"), told)
    }

    /** ⭐⭐ The first event and the signs of life reach a plain client while the render still says nothing. */
    @Test(timeout = 20_000)
    fun aStreamSpeaksAtOnceAndWhileTheModelLoads() {
        val go = java.util.concurrent.CountDownLatch(1)
        val server = MiniHttp(0, { _, res ->
            NightmareApi.answerRun(true, res, beat = { "still working on r1" }, everyMs = 50) { event ->
                event("start", o("""{"run":"r1"}"""))
                go.await()
                event("progress", o("""{"step":1,"total":2}"""))
                o("""{"run":"r1"}""")
            }
        })
        server.start()
        try {
            Socket(InetAddress.getLoopbackAddress(), server.boundPort).use { s ->
                s.getOutputStream().write("POST /run HTTP/1.1\r\nContent-Length: 0\r\n\r\n".toByteArray())
                val r = s.getInputStream().bufferedReader()
                val seen = StringBuilder()
                fun until(text: String) { while (text !in seen) seen.append(r.readLine() ?: fail("ended at: $seen")).append('\n') }
                until("event: start\ndata: {\"run\":\"r1\"}")
                until(": still working on r1\n\n: still working on r1")
                assertFalse("event: progress" in seen)
                go.countDown()
                until("event: done\ndata: {\"run\":\"r1\"}")
                assertTrue(seen.indexOf("event: progress") in 0 until seen.indexOf("event: done"))
                val rest = r.readText()
                assertFalse("nothing after the end: $rest", "still working" in rest)
            }
        } finally {
            server.stop()
        }
    }
}
