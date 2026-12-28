package com.abrah.nightmare.ui

import android.content.ContentProvider
import android.content.ContentValues
import android.database.MatrixCursor
import android.net.Uri
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.hasSetTextAction
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.abrah.nightmare.BackendProcess
import com.abrah.nightmare.FastIdle
import com.abrah.nightmare.HarnessViewModel
import com.abrah.nightmare.LoraSources
import com.abrah.nightmare.ModelInstaller
import com.abrah.nightmare.R
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowContentResolver
import java.io.File

/** ⭐ Models, LoRAs (the user, 2026-12-28): search online, import a file, and the ones there. */
@RunWith(RobolectricTestRunner::class)
class LorasTabTest {
    @get:Rule(order = FastIdle.OUTER)
    val fastIdle = FastIdle()

    @get:Rule
    val rule = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    private fun s(id: Int, vararg a: Any) = app.getString(id, *a)

    private fun page(rows: List<EmbeddingRow>, tab: Boolean = true, open: ModelKind? = ModelKind.LORA, body: () -> LorasUiForTest = { LorasUiForTest() }) = rule.setContent {
        val u = body()
        NightmareTheme {
            ModelsScreen(
                rows = emptyList(), busy = false, error = null, onInstall = {}, onCancel = {}, onDelete = {}, onSelect = {}, initialKind = open,
                loras = if (!tab) null else ({
                    LorasTab(rows, u.onSearch, u.onImport, u.onDelete, download = u.download, onCancelDownload = u.onCancel, importing = u.importing)
                }),
            )
        }
    }

    private class LorasUiForTest(
        val onSearch: () -> Unit = {}, val onImport: () -> Unit = {}, val onDelete: (String) -> Unit = {}, val onCancel: () -> Unit = {},
        val download: Pair<String, ModelInstaller.Progress>? = null, val importing: String? = null,
    )

    @Test
    fun theTabIsOneTapAwayAndHasBothWaysIn() {
        var searched = 0; var picked = 0
        page(emptyList(), open = null) { LorasUiForTest(onSearch = { searched++ }, onImport = { picked++ }) }
        rule.onNodeWithText(s(R.string.loras_title)).performClick()
        rule.onNodeWithText(s(R.string.lora_none_add)).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.lb_open)).performClick()
        rule.onNodeWithText(s(R.string.loras_import_file)).performClick()
        assertEquals(1 to 1, searched to picked)
    }

    @Test
    fun noTabWhereNobodyDrawsIt() {
        page(emptyList(), tab = false, open = null)
        rule.onNodeWithText(s(R.string.loras_title)).assertDoesNotExist()
    }

    /** ⭐ Deleting asks first, and names the file it deletes. */
    @Test
    fun aDeleteIsAskedFirst() {
        val gone = mutableListOf<String>()
        page(listOf(EmbeddingRow("soft_light.safetensors", 100L shl 20))) { LorasUiForTest(onDelete = { gone += it }) }
        rule.onNodeWithText(s(R.string.delete)).performClick()
        assertTrue("nothing yet", gone.isEmpty())
        rule.onNodeWithText(s(R.string.lora_delete_title, "soft_light.safetensors")).assertIsDisplayed()
        rule.onAllNodesWithText(s(R.string.delete)).let { it[it.fetchSemanticsNodes().size - 1].performClick() }
        assertEquals(listOf("soft_light.safetensors"), gone)
        rule.onNodeWithText(s(R.string.lora_delete_title, "soft_light.safetensors")).assertDoesNotExist()
    }

    @Test
    fun manyAreFoundByName() {
        page((1..9).map { EmbeddingRow("lora_$it.safetensors", it * 1_000_000L) })
        rule.onNodeWithText("lora_1", substring = true).assertExists()
        rule.onNode(hasSetTextAction()).performTextInput("lora_7")
        rule.waitForIdle()
        rule.onNodeWithText("lora_1", substring = true).assertDoesNotExist()
        assertTrue(rule.onAllNodesWithText("lora_7", substring = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun aDownloadShowsAndCanBeStopped() {
        var stopped = 0
        page(emptyList()) { LorasUiForTest(onCancel = { stopped++ }, download = "Soft light" to ModelInstaller.Progress("downloading", 50L shl 20, 100L shl 20), importing = "mine.safetensors") }
        rule.onNodeWithText("Soft light").assertIsDisplayed()
        rule.onNodeWithText(s(R.string.importing_model, "mine.safetensors")).assertIsDisplayed()
        rule.onNodeWithText(s(R.string.loras_import_file)).assertIsNotEnabled()
        rule.onNodeWithText(s(R.string.cancel)).performClick()
        assertEquals(1, stopped)
    }

    /** ⭐ A LoRA picked with the models' "+" lands with the LoRAs; it used to be turned away. */
    @Test
    fun theModelsImportTakesALoraToo() {
        val vm = HarnessViewModel(app)
        val picked = File(app.cacheDir, "picked-lora.bin")
        val dest = File(BackendProcess.lorasDir(app).apply { mkdirs() }, "from_plus.safetensors")
        try {
            val json = """{"lora_unet_x.lora_down.weight":{"dtype":"F32","shape":[4,4],"data_offsets":[0,64]}}""".toByteArray()
            picked.writeBytes(ByteArray(8) { i -> ((json.size.toLong() shr (8 * i)) and 0xFF).toByte() } + json + ByteArray(64))
            ShadowContentResolver.registerProviderInternal("picked-plus", object : ContentProvider() {
                override fun onCreate() = true
                override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) =
                    MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply { addRow(arrayOf("from_plus.safetensors")) }
                override fun openFile(u: Uri, mode: String) = ParcelFileDescriptor.open(picked, ParcelFileDescriptor.MODE_READ_ONLY)
                override fun getType(u: Uri): String? = null
                override fun insert(u: Uri, v: ContentValues?): Uri? = null
                override fun delete(u: Uri, s: String?, a: Array<String>?) = 0
                override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
            })
            val uri = Uri.parse("content://picked-plus/1")
            shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { picked.inputStream() }
            vm.importAny(uri, "")
            val until = System.currentTimeMillis() + 20_000
            while ((!dest.isFile || vm.loraImporting != null || vm.loraRows.isEmpty()) && vm.modelError == null && System.currentTimeMillis() < until) {
                shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10)
            }
            assertNull(vm.modelError)
            assertTrue("copied whole", dest.isFile && dest.length() == picked.length())
            assertTrue("listed", vm.loraRows.any { it.name == dest.name })
            assertNull("not asked for a family", vm.familyAsk)
        } finally {
            vm.viewModelScope.cancel(); picked.delete(); dest.delete()
        }
    }

    /** ⭐ The search opens from this page with no node behind it, on a family LoRAs can be found for. */
    @Test
    fun theSearchOpensWithoutANode() {
        val vm = HarnessViewModel(app)
        try {
            vm.browseLoras()
            assertEquals(LoraSources.Kind.LORA, vm.loraBrowserKind); org.junit.Assert.assertNotNull("open", vm.loraBrowser)
        } finally { vm.viewModelScope.cancel() }
    }
}
