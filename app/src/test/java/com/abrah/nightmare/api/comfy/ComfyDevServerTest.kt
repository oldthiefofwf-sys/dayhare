package com.abrah.nightmare.api.comfy

import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * ⭐ Not a test: [ComfyDevServer] on this PC, with no phone and no model, for work on the translation. It runs until it is stopped, and
 * only when `COMFY_DEV_PORT` is set:
 *
 *     COMFY_DEV_PORT=8188 ./gradlew testDebugUnitTest --tests "*ComfyDevServerTest" --rerun
 *     python tools/comfy_check.py check --base http://127.0.0.1:8188
 */
@RunWith(RobolectricTestRunner::class)
class ComfyDevServerTest {
    @Test fun serveUntilStopped() {
        val port = System.getenv("COMFY_DEV_PORT")?.toIntOrNull()
        assumeTrue("COMFY_DEV_PORT is not set", port != null)
        ComfyDevServer.start(port!!, File(System.getProperty("java.io.tmpdir"), "comfy-dev"), FakePhone.full(stepMs = 100))
        println("ComfyUI calls on http://127.0.0.1:$port (a fake phone: pictures are gradients)")
        while (true) Thread.sleep(60_000)
    }
}
