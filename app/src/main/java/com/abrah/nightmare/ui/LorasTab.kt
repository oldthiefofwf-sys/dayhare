package com.abrah.nightmare.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.ModelInstaller
import com.abrah.nightmare.R
import com.abrah.nightmare.canvas.ConfirmDeleteLora
import com.abrah.nightmare.canvas.LoraLibraryList
import com.abrah.nightmare.phaseText

/**
 * ⭐⭐ Models, LoRAs (the user, 2026-12-28): find one online, bring one in from a file, and the ones on this phone.
 * ⚠ Nothing of its own underneath: the search is the node's ([LoraBrowserContent]), the list is Settings' ([LoraLibraryList]).
 */
@Composable
fun LorasTab(
    rows: List<EmbeddingRow>,
    onSearch: () -> Unit,
    onImport: () -> Unit,
    onDelete: (String) -> Unit,
    /** ⭐ The LoRA being downloaded and how far it is: the search page can be closed meanwhile. */
    download: Pair<String, ModelInstaller.Progress>? = null,
    onCancelDownload: () -> Unit = {},
    /** ⭐ The picked file being copied in, by name. */
    importing: String? = null,
) {
    var deleting by remember { mutableStateOf<String?>(null) }
    deleting?.let { name -> ConfirmDeleteLora(name, onConfirm = { onDelete(name) }, onDismiss = { deleting = null }) }
    Column(
        Modifier.fillMaxWidth().padding(top = 12.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StudioButton(onClick = onSearch, modifier = Modifier.weight(1f)) { Labelled(Icons.Filled.Search, R.string.lb_open) }
            StudioOutlinedButton(onClick = onImport, modifier = Modifier.weight(1f), enabled = importing == null) {
                Labelled(Icons.Filled.Add, R.string.loras_import_file)
            }
        }
        if (importing != null) StudioCard {
            Text(stringResource(R.string.importing_model, importing), style = MaterialTheme.typography.titleSmall)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (download != null) StudioCard {
            val (label, p) = download
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(label, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val phase = phaseText(LocalContext.current, p.phase)
                    Text(
                        if (p.total > 0) sizeOfTotal(p.done, p.total) + " · " + phase else phase,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                StudioOutlinedButton(onClick = onCancelDownload) { Text(stringResource(R.string.cancel)) }
            }
            if (p.total > 0) LinearProgressIndicator(progress = { p.fraction }, modifier = Modifier.fillMaxWidth())
            else LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (rows.isEmpty()) Text(
            stringResource(R.string.lora_none_add),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 12.dp),
        ) else LoraLibraryList(rows.map { it.name to it.bytes }, onDelete = { deleting = it })
        Spacer(Modifier.height(16.dp))
    }
}

/** ⚠ One line: two of these share a narrow phone's width. */
@Composable
private fun Labelled(icon: androidx.compose.ui.graphics.vector.ImageVector, @androidx.annotation.StringRes label: Int) {
    Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
    Spacer(Modifier.width(6.dp))
    Text(stringResource(label), maxLines = 1, overflow = TextOverflow.Ellipsis)
}
