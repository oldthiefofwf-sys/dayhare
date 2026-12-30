package com.abrah.nightmare.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.FastIdle
import com.abrah.nightmare.goldenPath
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** ⭐ The licences ask for their texts to travel with the app: they are in the APK, whole, and About opens them. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w400dp-h870dp-xxhdpi")
class NoticesTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test
    fun theApkCarriesTheLicenceTexts() {
        for ((asset, source) in mapOf("LICENSE" to "../LICENSE", "NOTICE" to "../NOTICE", "THIRD_PARTY" to "../licenses/THIRD_PARTY.txt")) {
            assertEquals(asset, File(source).readText(), ctx.assets.open("licenses/$asset.txt").bufferedReader().readText())
        }
    }

    /** Every prebuilt library a build stages is named, or falls under a name with a `*`. */
    @Test
    fun everyPrebuiltLibraryIsNamed() {
        val text = File("../licenses/THIRD_PARTY.txt").readText()
        val staged = Regex("lib/arm64-v8a/(lib\\w+?)(?:_ggml-htp-v\\d+)?\\.so").findAll(File("../tools/stage_from_release.sh").readText())
            .map { it.groupValues[1] }.toSet()
        assertTrue("$staged", staged.containsAll(listOf("libnmqnn", "libstable_diffusion_core")))
        assertEquals(emptyList<String>(), staged.filter { it !in text && it.substringBefore('_') + "_*" !in text })
    }

    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    @Test
    fun aboutOpensThem() {
        rule.setContent { NightmareTheme { AboutPage("1", onDevice = {}) } }
        rule.onNodeWithText("Open-source parts").performClick()
        rule.waitUntil(10_000) { runCatching { rule.onNodeWithText("THIS COPY IS MODIFIED").assertExists() }.isSuccess }
        com.github.takahirom.roborazzi.captureScreenRoboImage(goldenPath(this, "about-notices"))
    }
}
