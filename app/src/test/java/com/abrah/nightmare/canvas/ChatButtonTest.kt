package com.abrah.nightmare.canvas

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import com.abrah.nightmare.FastIdle
import com.abrah.nightmare.MainView
import com.abrah.nightmare.R
import com.abrah.nightmare.ui.NightmareTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** ⭐ The nodes page's bar is one row (the user, 2026-12-28): Chat is a button left of Save, and the way back from it. */
@RunWith(RobolectricTestRunner::class)
class ChatButtonTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private fun s(id: Int) = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>().getString(id)
    private var view by mutableStateOf(MainView.GRAPH)

    private fun screen(hideChat: Boolean = false) = rule.setContent {
        NightmareTheme {
            CanvasScreen(
                version = "0", state = CanvasState(comfyPartsWorkflow()), types = com.abrah.nightmare.NODE_TYPES, status = emptyMap(), busy = false, image = null,
                onGesture = {}, onRun = {}, onBack = {}, backendUp = true, flowName = "A flow with quite a long name of its own", mainView = view, onView = { view = it }, hideChat = hideChat, onEdit = {},
            )
        }
    }

    private fun thereAndBack() {
        screen()
        val chat = rule.onNodeWithContentDescription(s(R.string.agent_title)).assertIsDisplayed()
        val save = rule.onNodeWithContentDescription(s(R.string.canvas_cd_save_flow)).fetchSemanticsNode().boundsInRoot
        val at = chat.fetchSemanticsNode().boundsInRoot
        assertTrue("left of Save, in its row", at.right <= save.left + 1f && kotlin.math.abs(at.center.y - save.center.y) < 2f)
        chat.performClick()
        rule.waitForIdle()
        assertEquals(MainView.AGENT, view)
        rule.onNodeWithContentDescription(s(R.string.cd_back_to_nodes)).assertIsDisplayed().performClick()
        rule.waitForIdle()
        assertEquals(MainView.GRAPH, view)
    }

    @Test
    fun chatIsOneTapThereAndOneBack() = thereAndBack()

    @Test
    @Config(qualifiers = "w870dp-h400dp")
    fun sidewaysToo() = thereAndBack()

    @Test
    @Config(qualifiers = "ru-w320dp-h640dp")
    fun onANarrowPhoneToo() = thereAndBack()

    @Test
    fun hiddenChatHasNoButton() {
        screen(hideChat = true)
        rule.onNodeWithContentDescription(s(R.string.agent_title)).assertDoesNotExist()
        rule.onNodeWithContentDescription(s(R.string.canvas_cd_save_flow)).assertIsDisplayed()
    }
}
