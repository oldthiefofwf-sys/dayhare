package com.abrah.nightmare.canvas

import com.abrah.nightmare.ui.HintIconButton
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.BackendProcess
import com.abrah.nightmare.LoraLibrary
import com.abrah.nightmare.LoraNotes
import com.abrah.nightmare.R
import com.abrah.nightmare.ui.NoteTextStyle
import com.abrah.nightmare.ui.Pill
import com.abrah.nightmare.ui.PillMenu
import com.abrah.nightmare.ui.SearchBox
import com.abrah.nightmare.ui.StudioOutlinedButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * ⭐⭐ Models, LoRAs: every installed LoRA, in the folders the node's picker files them in (GitHub #137).
 *
 * ⚠ Folders shipped in the picker in 1.6.164 (GitHub #36), but this list stayed flat, and it is the one a person
 * browses beside the CivitAI search: #137 asked for folders "in the LoRAs tab" a month after they existed. The same
 * folders ([LoraLibrary.folders]), the same header ([LoraFolderHeader]), the same ⋮ ([LoraNoteDialog]: folder, note,
 * model), so a LoRA filed in one place is filed in the other.
 *
 * ⭐ The picker's sort, model and name filters are above it. Settings had this list too, until 2026-12-28: one place is enough.
 */
@Composable
fun LoraLibraryList(rows: List<Pair<String, Long>>, onDelete: ((String) -> Unit)?) {
    val ctx = LocalContext.current
    val dir = remember { BackendProcess.lorasDir(ctx) }
    var folders by remember { mutableStateOf(LoraLibrary.folders(ctx)) }
    var overrides by remember { mutableStateOf(LoraLibrary.baseOverrides(ctx)) }
    var openFolders by remember { mutableStateOf(emptySet<String>()) }
    var noting by remember { mutableStateOf<String?>(null) }
    var savedNotes by remember { mutableStateOf<Map<String, String>?>(null) }
    // ⚠ Off the main thread: a header read per file and a JSON read ([LoraLibrary.list], [LoraNotes.read]).
    val library by produceState<List<LoraLibrary.Item>?>(null, rows) {
        value = withContext(Dispatchers.IO) { LoraLibrary.list(dir, LoraLibrary.baseOverrides(ctx)) }
    }
    val notesRead by produceState<Map<String, String>?>(null, rows) {
        value = withContext(Dispatchers.IO) { LoraNotes.read(dir) }
    }
    val notes = savedNotes ?: notesRead.orEmpty()
    val detected = library.orEmpty().associateBy { it.name }
    val items = rows.map { (name, bytes) ->
        val d = detected[name]?.detected ?: LoraLibrary.Base.OTHER
        LoraLibrary.Item(name, bytes, detected[name]?.added ?: 0L, overrides[name] ?: d, d)
    }

    noting?.let { name ->
        val item = items.firstOrNull { it.name == name }
        LoraNoteDialog(
            name = name,
            note = notes[name].orEmpty(),
            onSave = { savedNotes = LoraNotes.write(dir, name, it) },
            onAddToPrompt = null,
            onDismiss = { noting = null },
            base = item?.base,
            detected = item?.detected,
            onSetBase = { b ->
                LoraLibrary.setBase(ctx, name, b)
                overrides = LoraLibrary.baseOverrides(ctx)
            },
            folder = folders[name],
            folderChoices = LoraLibrary.foldersFor(items, folders, item?.base),
            onSetFolder = { fo ->
                LoraLibrary.setFolder(ctx, name, fo)
                folders = LoraLibrary.folders(ctx)
                fo?.let { openFolders = openFolders + it.trim() }
            },
        )
    }

    val row: @Composable (LoraLibrary.Item) -> Unit = { item ->
        Card(
            Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // The gap keeps a long name off the Delete button.
                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(item.name, style = MaterialTheme.typography.titleSmall)
                    item.base.takeIf { it != LoraLibrary.Base.OTHER }?.let { b ->
                        Text(b.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    Text(
                        stringResource(R.string.installed_mb, item.bytes shr 20),
                        style = NoteTextStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (onDelete != null) {
                    StudioOutlinedButton(onClick = { onDelete(item.name) }) { Text(stringResource(R.string.delete)) }
                }
                HintIconButton(onClick = { noting = item.name }, hint = stringResource(R.string.lora_cd_note, item.name)) {
                    Icon(
                        Icons.Filled.MoreVert,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    var sort by remember { mutableStateOf(LoraLibrary.Sort.NAME) }
    var base by remember { mutableStateOf<LoraLibrary.Base?>(null) }
    var query by remember { mutableStateOf("") }
    val favourites = remember(rows) { LoraLibrary.favourites(ctx) }
    val uses = remember(rows) { LoraLibrary.uses(ctx) }
    val shown = LoraLibrary.arrange(items, sort, base, query, favourites, uses)
    val byName = shown.associateBy { it.name }
    // ⚠ Flat while searching, as in the picker: a match inside a closed folder must show.
    val (groups, loose) = if (query.isBlank()) LoraLibrary.grouped(shown.map { it.name }, folders)
    else emptyList<Pair<String, List<String>>>() to shown.map { it.name }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (items.size >= 2) {
            val bases = items.map { it.base }.distinct().sortedBy { it.ordinal }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                PillMenu(LoraLibrary.Sort.entries, sort, { stringResource(loraSortLabel(it)) }) { sort = it }
                // ⚠ A LoRA whose model was changed or deleted can take its pill away: never a filter nobody can see.
                if (base != null && base !in bases) base = null
                if (bases.size > 1) Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill(stringResource(R.string.lora_base_all), base == null) { base = null }
                    for (b in bases) Pill(b.label, base == b) { base = if (base == b) null else b }
                }
            }
            if (items.size >= 8 || query.isNotEmpty()) SearchBox(query, { query = it }, hint = stringResource(R.string.lora_search_installed))
            if (shown.isEmpty()) Text(
                stringResource(R.string.lora_no_match), style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        for ((folder, names) in groups) {
            val isOpen = folder in openFolders
            LoraFolderHeader(folder, names.size, isOpen) { openFolders = if (isOpen) openFolders - folder else openFolders + folder }
            if (isOpen) for (n in names) byName[n]?.let { row(it) }
        }
        for (n in loose) byName[n]?.let { row(it) }
    }
}
