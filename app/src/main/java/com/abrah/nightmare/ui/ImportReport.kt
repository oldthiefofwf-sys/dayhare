package com.abrah.nightmare.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.Node
import com.abrah.nightmare.R
import com.abrah.nightmare.api.comfy.ComfyCanvas
import com.abrah.nightmare.canvas.ComfyImport
import com.abrah.nightmare.canvas.ComfyWords

/** ⭐ What of an opened ComfyUI workflow is not on this phone, a list for each kind, as ComfyUI's own window has them. */
@Composable
internal fun ImportReportDialog(report: ComfyImport.Report, onDismiss: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.import_report_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Listed(R.string.import_report_nodes, report.nodes)
                report.around?.let { (n, on) -> Text(ComfyWords.wayAround(context, n, on), style = NoteTextStyle) }
                Listed(R.string.import_report_spare, report.spare)
                Listed(R.string.import_report_files, report.files)
                Listed(R.string.import_report_settings, report.settings.map { told(context, it) })
                Listed(R.string.import_report_pictures, report.pictures.map { told(context, it) })
                Listed(R.string.import_report_off, report.off)
                if (report.notes > 0) Text(stringResource(R.string.import_report_notes, report.notes), style = NoteTextStyle)
                if (report.endless) Text(stringResource(R.string.comfy_needs_sink), style = NoteTextStyle)
            }
        },
        confirmButton = { StudioButton(onClick = onDismiss) { Text(stringResource(R.string.ok)) } },
    )
}

/** ⭐ By the names the canvas shows: "K采样器 · 采样器名称: …". */
private fun told(context: Context, at: ComfyImport.At): String {
    val name = ComfyWords.nameOf(context, Node(at.node, at.type), ComfyCanvas.of(at.type))?.let { it.primary } ?: at.node
    return name + (if (at.key.isEmpty()) "" else " · " + ComfyWords.word(context, at.key)) + (if (at.value.isEmpty()) "" else ": " + at.value)
}

@Composable
private fun Listed(title: Int, items: List<String>) {
    if (items.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(stringResource(title), style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
        items.forEach { Text("· $it", style = MaterialTheme.typography.bodyMedium) }
    }
}
