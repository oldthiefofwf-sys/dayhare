package com.abrah.nightmare.canvas

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.ImageStore
import com.abrah.nightmare.LoadImageNode
import com.abrah.nightmare.MaskOp
import com.abrah.nightmare.MaskRaster
import com.abrah.nightmare.MaskState
import com.abrah.nightmare.Node
import com.abrah.nightmare.R
import com.abrah.nightmare.api.comfy.ComfyCanvas
import com.abrah.nightmare.ui.ClearLayersIcon
import com.abrah.nightmare.ui.HintIconButton
import com.abrah.nightmare.ui.InvertMaskIcon
import com.abrah.nightmare.ui.LabeledAction
import com.abrah.nightmare.ui.NoteTextStyle
import com.abrah.nightmare.ui.PullDownSheet
import com.abrah.nightmare.ui.UndoIcon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * ⭐ The mask of a ComfyUI Load Image, painted over its picture: what ComfyUI's own page has behind "Open in MaskEditor". What is painted
 * becomes the picture's transparent part, which is what the node's MASK output reads ([ComfyCanvas.MASK]). Nothing is drawn without a picture.
 */
@Composable
internal fun ComfyMaskControls(node: Node, onSet: (String) -> Unit) {
    val uri = node.params[ComfyCanvas.URI].orEmpty()
    if (uri.isBlank()) return
    var open by remember(node.id) { mutableStateOf(false) }
    val painted = ComfyCanvas.painted(node)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FlowRowOf {
            LabeledAction(Icons.Filled.Edit, stringResource(R.string.comfy_mask_paint), { open = true })
            if (painted != null) LabeledAction(Icons.Filled.Delete, stringResource(R.string.comfy_mask_clear), { onSet("") })
        }
        val covered = remember(node.params[ComfyCanvas.MASK]) { painted?.let { MaskRaster.coverageFraction(it) } }
        Text(
            covered?.let { stringResource(R.string.comfy_mask_covered, percent(it)) } ?: stringResource(R.string.comfy_mask_hint),
            style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (open) PullDownSheet(onDismiss = { open = false }) { ComfyMaskPanel(node, uri, onSet) }
}

/** ⚠ Never "0%" over something painted: a dab on a large photo is less than one. */
private fun percent(f: Float) = if (f <= 0f) 0 else Math.round(f * 100).coerceAtLeast(1)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowRowOf(content: @Composable () -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }

@Composable
private fun ComfyMaskPanel(node: Node, uri: String, onSet: (String) -> Unit) {
    val context = LocalContext.current
    val drawing = node.params[LoadImageNode.DRAWING].orEmpty()
    var unreadable by remember(uri) { mutableStateOf(false) }
    val photo by produceState<ImageBitmap?>(null, uri, drawing) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val bytes = if (uri.startsWith("content://")) context.contentResolver.openInputStream(Uri.parse(uri))?.use { it.readBytes() } else java.io.File(uri).readBytes()
                bytes?.let { ImageStore().decode(it, EDGE) }?.let { LoadImageNode.withDrawing(it, drawing) }?.asImageBitmap()
            }.getOrNull()
        }
        unreadable = value == null
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.comfy_mask_paint), style = MaterialTheme.typography.titleMedium)
        val p = photo
        if (p == null) Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
            if (unreadable) Text(stringResource(R.string.objects_this_unreadable), color = MaterialTheme.colorScheme.error) else CircularProgressIndicator()
        } else ComfyMaskBody(node.id + "|" + uri, p, node.params[ComfyCanvas.MASK].orEmpty(), onSet)
    }
}

/** ⭐ The editor once its picture is there. ⚠ It holds the mask itself: a stroke is added to the one before it, not to what the graph had when the finger went down. */
@Composable
internal fun ComfyMaskBody(key: String, photo: ImageBitmap, mask: String, onSet: (String) -> Unit) {
    var state by remember(key) { mutableStateOf(if (mask.isBlank()) MaskState() else MaskState.decode(mask).copy(growFrac = 0f, featherFrac = 0f)) }
    var tool by remember(key) { mutableStateOf(MaskTool.BRUSH) }
    var brush by remember(key) { mutableFloatStateOf(BRUSH_DEFAULT) }
    fun put(next: MaskState) { state = next; onSet(if (next.isEmpty) "" else next.encode()) }
    MaskEditor(
        source = photo, state = state, tool = tool, brushRadiusFrac = brush,
        onStroke = { s -> put(state.plus(if (tool == MaskTool.ERASE) MaskOp.Erase(s) else MaskOp.Stroke(s))) },
    )
    FlowRowOf {
        for ((t, name) in listOf(MaskTool.BRUSH to R.string.comfy_mask_brush, MaskTool.ERASE to R.string.comfy_mask_eraser)) {
            FilterChip(selected = tool == t, onClick = { tool = t }, label = { Text(stringResource(name)) })
        }
        Act(UndoIcon, R.string.cd_undo_stroke, !state.isEmpty) { put(state.dropLast()) }
        Act(InvertMaskIcon, R.string.comfy_mask_invert, true) { put(state.plus(MaskOp.Invert)) }
        Act(ClearLayersIcon, R.string.comfy_mask_clear, !state.isEmpty) { put(state.cleared()) }
    }
    MaskParamSlider(tool, brush, { brush = it }, 0f, 0f, 0f, null, 0f, 0f, null)
    Text(stringResource(R.string.comfy_mask_note), style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Act(icon: ImageVector, name: Int, enabled: Boolean, onClick: () -> Unit) =
    HintIconButton(onClick = onClick, hint = stringResource(name), enabled = enabled, modifier = Modifier.size(48.dp)) { Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp)) }

/** The long side the editor shows: strokes are kept as fractions, so the mask itself is as fine as the picture. */
private const val EDGE = 1600
