package com.abrah.nightmare

import android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.abrah.nightmare.ui.PullDownSheet
import com.abrah.nightmare.ui.fullScreenDialogPadding
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/** ⚠ A full-screen window without this flag has both system bars painted black over it (Xiaomi 15, Android 17: Settings, a node's sheet). */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w369dp-h821dp-520dpi")
class SheetWindowTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule val rule = createComposeRule()

    private fun check() {
        rule.waitForIdle()
        val flags = ShadowDialog.getLatestDialog().window!!.attributes.flags
        assertTrue("0x%x".format(flags), flags and FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS != 0)
    }

    @Test fun theSheetReachesUnderTheBars() {
        rule.setContent { PullDownSheet(onDismiss = {}) { Text("Settings") } }
        check()
    }

    @Test fun aFullScreenDialogReachesUnderTheBars() {
        rule.setContent {
            Dialog(onDismissRequest = {}, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
                fullScreenDialogPadding()
                Text("Prompt")
            }
        }
        check()
    }
}
