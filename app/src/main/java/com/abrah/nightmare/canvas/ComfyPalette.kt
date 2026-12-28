package com.abrah.nightmare.canvas

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.NodeType
import com.abrah.nightmare.R
import com.abrah.nightmare.api.comfy.ComfyCanvas
import com.abrah.nightmare.api.comfy.ComfyCanvasNode
import com.abrah.nightmare.ui.NoteTextStyle

/** The nodes nearly every ComfyUI workflow is made of, in the order one is built. */
private val EVERYDAY = listOf(
    "CheckpointLoaderSimple", "UNETLoader", "CLIPLoader", "VAELoader", "LoraLoaderModelOnly", "LoraLoader", "CLIPTextEncode",
    "EmptyLatentImage", "KSampler", "VAEDecode", "VAEEncode", "LoadImage", "SaveImage", "PreviewImage",
).map { ComfyCanvas.PREFIX + it }

/** ⭐ Pure: the ComfyUI tab's sections, heading to nodes. The everyday ones first (under ""), then every node by ComfyUI's own menu. */
internal fun comfySections(types: List<NodeType>, search: String, called: (NodeType) -> String = { it.paletteName }): List<Pair<String, List<NodeType>>> {
    val words = search.trim().lowercase().split(' ').filter { it.isNotEmpty() }
    if (words.isNotEmpty()) {
        // ⚠ The class name too: an agent, a guide or a workflow file says "UNETLoader", not "Load Diffusion Model".
        val hits = types.filter { t -> val said = "${called(t)} ${t.paletteName} ${t.name.removePrefix(ComfyCanvas.PREFIX)}".lowercase(); words.all { it in said } }
        return if (hits.isEmpty()) emptyList() else listOf("" to hits.sortedBy { it.paletteName.lowercase() })
    }
    val byName = types.associateBy { it.name }
    return listOf("" to EVERYDAY.mapNotNull { byName[it] }) +
        types.groupBy { it.category.removePrefix(ComfyCanvasNode.CATEGORY) }.toSortedMap().map { (menu, all) -> menu to all.sortedBy { it.paletteName.lowercase() } }
}

/** ⭐ The ComfyUI tab of the add-node sheet: a search field over the nodes by ComfyUI's menu. ⚠ Lazy: there are more than a hundred. */
@Composable
internal fun ComfyPalettePage(types: List<NodeType>, onPick: (NodeType) -> Unit) {
    var search by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = search, onValueChange = { search = it }, singleLine = true,
            label = { Text(stringResource(R.string.comfy_search)) }, modifier = Modifier.fillMaxWidth(),
        )
        val context = LocalContext.current
        val sections = remember(types, search) { comfySections(types, search) { ComfyWords.title(context, it) } }
        if (sections.isEmpty()) Text(stringResource(R.string.comfy_search_none), color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 20.dp)) {
            for ((menu, all) in sections) {
                if (search.isBlank()) item(key = "h:$menu") {
                    Text(
                        if (menu.isEmpty()) stringResource(R.string.comfy_everyday) else ComfyWords.menu(context, menu),
                        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                items(all, key = { "$menu:${it.name}" }) { ComfyCard(it, onPick) }
            }
        }
    }
}

@Composable
private fun ComfyCard(type: NodeType, onPick: (NodeType) -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable { onPick(type) }.padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(CanvasColors.forCategory(type.category)))
            val title = ComfyWords.title(LocalContext.current, type)
            Text(title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // ⭐ ComfyUI's own name beside the Chinese one: guides and other people's workflows say that.
            if (title != type.paletteName) Text(
                type.paletteName, style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (type.about.isNotBlank()) {
            Text(ComfyWords.note(LocalContext.current, type.about), style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
