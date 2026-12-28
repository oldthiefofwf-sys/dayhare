package com.abrah.nightmare.ui

import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.abrah.nightmare.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The texts that travel in the APK (`copyLicences` in app/build.gradle.kts): this app's own NOTICE, then the licences of what is inside. */
internal object Notices {
    private val FILES = listOf("NOTICE", "THIRD_PARTY")

    fun lines(ctx: Context): List<String> = FILES.flatMap { f ->
        ctx.assets.open("licenses/$f.txt").bufferedReader().use { it.readLines() } + listOf("", "")
    }
}

/** ⭐ About's "Open-source parts". ⚠ A row per line: 8000 lines in one Text would be laid out at once. */
@Composable
internal fun NoticesDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val lines by produceState(emptyList<String>()) { value = withContext(Dispatchers.IO) { Notices.lines(ctx) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.about_notices)) },
        text = {
            SelectionContainer {
                // Sideways too: the texts are set for 80 columns, and wrapped they are hard to read.
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 480.dp).horizontalScroll(rememberScrollState())) {
                    items(lines) { Text(it, fontFamily = FontFamily.Monospace, fontSize = 10.sp, lineHeight = 14.sp, softWrap = false) }
                }
            }
        },
        confirmButton = { StudioButton(onClick = onDismiss) { Text(stringResource(R.string.ok)) } },
    )
}
