package com.abrah.nightmare.canvas

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.Node
import com.abrah.nightmare.R
import com.abrah.nightmare.Widget
import com.abrah.nightmare.api.comfy.ComfyCanvas
import com.abrah.nightmare.api.comfy.ComfyCanvasNode
import com.abrah.nightmare.api.comfy.In
import com.abrah.nightmare.ui.NoteTextStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * ⭐ What the lists of the ComfyUI nodes offer: the models, text encoders, VAEs and LoRAs on the phone. ⚠ Finding out reads the disk
 * (0.8 s on a shared models folder), so it is read off the main thread and kept until the next look.
 */
object ComfyLists {
    private val found = mutableStateMapOf<String, List<String>>()

    private fun key(type: String, setting: String) = "$type|$setting"

    fun of(type: ComfyCanvasNode, setting: String): List<String>? = found[key(type.name, setting)]

    /** ⚠ Off the main thread. */
    private fun read(context: Context, type: ComfyCanvasNode): Map<String, List<String>> {
        val phone = ComfyCanvas.files(context)
        return type.slots.filter { it.input.options != null }.associate { it.key to ComfyCanvas.choices(phone, it.input) }
    }

    /** Every list of [type], read now. */
    suspend fun look(context: Context, type: ComfyCanvasNode) {
        if (type.slots.none { it.input.options != null }) return
        val now = withContext(Dispatchers.IO) { read(context.applicationContext, type) }
        for ((setting, all) in now) found[key(type.name, setting)] = all
    }

    /** ⚠ Pure: the model one edit put in a Load Diffusion Model in place of another, as (before, after). Not for another flow, whose nodes may be called the same. */
    internal fun modelSwapped(was: com.abrah.nightmare.Graph, now: com.abrah.nightmare.Graph): Pair<String, String>? {
        if (was === now || was.nodes.size != now.nodes.size) return null
        // ⚠ Its CLIP and VAE may change in the same look: those of the model before, chosen a moment ago, land after this choice.
        val (loaders, parts) = now.nodes.filter { was.byId[it.id] != it }.partition { it.type == ComfyCanvas.PREFIX + "UNETLoader" }
        val changed = loaders.singleOrNull()?.takeIf { parts.all { p -> p.type in PARTS && was.byId[p.id]?.type == p.type } } ?: return null
        val before = was.byId[changed.id]?.params?.get(MODEL)?.ifBlank { null } ?: return null
        val after = changed.params[MODEL]?.ifBlank { null } ?: return null
        return (before to after).takeIf { before != after && now.nodes.none { it.id != changed.id && it.type == changed.type && it.params[MODEL] == before } }
    }

    private const val MODEL = "unet_name"
    private val PARTS = listOf("CLIPLoader", "VAELoader").map { ComfyCanvas.PREFIX + it }

    /** ⭐ What the text encoders and VAEs among [nodes] become when the model goes from [before] to [after]: only those that were the old model's own. Reads the disk itself. */
    suspend fun follow(context: Context, nodes: List<Node>, before: String, after: String): Map<String, Map<String, String>> =
        withContext(Dispatchers.IO) { followed(ComfyCanvas.files(context.applicationContext), nodes, before, after) }

    internal fun followed(phone: com.abrah.nightmare.api.comfy.ComfyPhone, nodes: List<Node>, before: String, after: String): Map<String, Map<String, String>> =
        nodes.mapNotNull { n ->
            val t = ComfyCanvas.of(n.type) ?: return@mapNotNull null
            val set = t.settings(n).filter { it.key == "clip_name" || it.key == "vae_name" }.mapNotNull { s ->
                val next = ComfyCanvas.ownPart(phone, s.input, after) ?: return@mapNotNull null
                val now = n.params[s.key].orEmpty()
                // ⭐ …and one the phone has not got: an opened workflow names the files of the computer it was made on.
                val stands = now == ComfyCanvas.ownPart(phone, s.input, before) || (now.isNotEmpty() && now !in ComfyCanvas.choices(phone, s.input))
                if (stands && now != next) s.key to next else null
            }.toMap()
            if (set.isEmpty()) null else n.id to set
        }.toMap()

    /** ⭐ What the empty lists of [nodes], some of [all], start on, by node ([ComfyCanvas.first]). Reads the disk itself. */
    suspend fun starts(context: Context, nodes: List<Node>, all: List<Node>): Map<String, Map<String, String>> = withContext(Dispatchers.IO) {
        val phone = ComfyCanvas.shelf(context.applicationContext)
        val model = ComfyCanvas.modelOf(all.filter { ComfyCanvas.has(it.type) }.map { it.params })
        nodes.mapNotNull { n ->
            val t = ComfyCanvas.of(n.type) ?: return@mapNotNull null
            val set = t.empties(n).mapNotNull { s -> ComfyCanvas.first(phone, s.input, model)?.let { s.key to it } }.toMap()
            if (set.isEmpty()) null else n.id to set
        }.toMap()
    }
}

/** A number is a slider only over a range a thumb can aim in; the rest are typed. */
private val TRACKS: Map<String, Pair<Double, Double>> = mapOf(
    "steps" to (1.0 to 60.0), "cfg" to (0.0 to 20.0), "denoise" to (0.0 to 1.0),
    "strength_model" to (-2.0 to 2.0), "strength_clip" to (-2.0 to 2.0), "strength" to (0.0 to 2.0),
    "start_percent" to (0.0 to 1.0), "end_percent" to (0.0 to 1.0), "guidance" to (0.0 to 10.0),
)

private fun track(i: In): Pair<Double, Double>? {
    TRACKS[i.name]?.let { (lo, hi) -> return maxOf(lo, i.min ?: lo) to minOf(hi, i.max ?: hi) }
    val lo = i.min ?: return null
    val hi = i.max ?: return null
    return (lo to hi).takeIf { hi - lo in 0.01..100.0 }
}

/**
 * ⭐⭐ The settings of one ComfyUI node, by ComfyUI's names and in its order. ⚠ Its own function in its own file: the page it is
 * drawn on is at the size where ART rejects it (`notes/HANDOFF.md` §3b).
 */
@Composable
internal fun ComfyKnobs(node: Node, type: ComfyCanvasNode, onSetParam: (String, String, String) -> Unit, focusField: String?) {
    val context = LocalContext.current
    LaunchedEffect(type.name) { runCatching { ComfyLists.look(context, type) } }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (type.about.isNotBlank()) {
            Text(ComfyWords.note(context, type.about), style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        // ⭐ Its licence asks for the link where the music is made.
        if (type.def.cls == com.abrah.nightmare.api.comfy.ComfyClips.FLASH_PROMPT) FlashCredit()
        if (type.opensPicture) ComfyMaskControls(node) { onSetParam(node.id, ComfyCanvas.MASK, it) }
        val settings = type.settings(node)
        for (s in settings) {
            val label = ComfyWords.word(context, s.key)
            val wired = node.inputs[s.key]
            if (wired != null || type.isPort(node, s.key)) {
                Text(
                    "$label   " + (wired?.let { stringResource(R.string.comfy_from_node, it.node) } ?: stringResource(R.string.comfy_port_empty)),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                continue
            }
            Wanted(focusField == s.key, node.id) { ComfyKnob(node, type, s, label, focusField == s.key) { onSetParam(node.id, s.key, it) } }
            if (s.key == type.seedInput) Wanted(focusField == ComfyCanvas.CONTROL, node.id) {
                Chooser(
                    ComfyWords.word(context, ComfyCanvas.CONTROL), stringResource(R.string.comfy_control_hint), ComfyCanvas.CONTROLS,
                    node.params[ComfyCanvas.CONTROL] ?: "randomize", { onSetParam(node.id, ComfyCanvas.CONTROL, it) }, variesInLength = true,
                )
            }
        }
        node.params[ComfyCanvasNode.TEXT]?.takeIf { type.def.cls == "PreviewAny" && it.isNotBlank() }?.let { Text(it) }
        if (settings.isNotEmpty()) AsPorts(node, type, settings.map { it.key }) { onSetParam(node.id, ComfyCanvas.AS_PORTS, it) }
    }
}

/** ⭐ The setting tapped on the canvas is brought into sight. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun Wanted(wanted: Boolean, id: String, content: @Composable () -> Unit) {
    val here = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    if (wanted) LaunchedEffect(id) { runCatching { here.bringIntoView() } }
    androidx.compose.foundation.layout.Box(Modifier.bringIntoViewRequester(here)) { content() }
}

@Composable
private fun ComfyKnob(node: Node, type: ComfyCanvasNode, s: ComfyCanvasNode.Slot, label: String, wanted: Boolean, onSet: (String) -> Unit) {
    val i = s.input
    val tip = i.tip?.let { ComfyWords.note(LocalContext.current, it) }
    val w = type.widgets.first { it.name == s.key }
    val current = node.params[s.key]?.ifEmpty { null } ?: w.default.orEmpty()
    val range = if (i.type == "INT" || i.type == "FLOAT") track(i) else null
    when {
        i.type == "BOOLEAN" -> BoolKnobRow(label, tip, current == "true", { onSet(it.toString()) })
        i.type == "COMBO" -> {
            val found = ComfyLists.of(type, s.key) ?: remember(s.key) { ComfyCanvas.fixed(i) }
            val all = found.orEmpty()
            // ⭐ A list always, as in ComfyUI: names as they are written, never chips with a word made of them.
            Chooser(
                label, if (found != null && all.isEmpty() && current.isEmpty()) stringResource(R.string.comfy_none_here) else tip,
                // ⚠ One that is not on this phone stays in sight: the flow may have come from another.
                if (current.isEmpty() || current in all) all else listOf(current) + all, current, onSet, variesInLength = true,
            )
        }
        range != null && s.key != type.seedInput -> SliderRow(
            Widget(s.key, if (i.type == "INT") "int" else "float", w.default, range.first, range.second, hint = tip), current, onSet, label = label,
        )
        else -> ComfyField(node.id + "|" + s.key, label, current, i, wanted, onSet)
    }
}

/** A text or a number that is typed. ⚠ It holds what is being typed itself: a half-typed number is no value yet. */
@Composable
private fun ComfyField(id: String, label: String, current: String, i: In, wanted: Boolean, onSet: (String) -> Unit) {
    var typed by remember(id) { mutableStateOf(current) }
    var focused by remember(id) { mutableStateOf(false) }
    val number = i.type == "INT" || i.type == "FLOAT"
    // ⚠ Changed from outside (a seed after a Run, another flow): only while nobody types here.
    LaunchedEffect(current, focused) { if (!focused && typed != current) typed = current }
    val focus = remember { FocusRequester() }
    if (wanted) LaunchedEffect(id) { runCatching { focus.requestFocus() } }
    OutlinedTextField(
        value = typed,
        onValueChange = { v ->
            typed = v
            if (!number) onSet(v)
            else v.trim().let { t -> if ((if (i.type == "INT") t.toBigIntegerOrNull() else t.toDoubleOrNull()) != null) onSet(t) }
        },
        label = { Text(label) },
        supportingText = i.tip?.let { tip -> ComfyWords.note(LocalContext.current, tip) }?.let { { Text(it, style = NoteTextStyle) } },
        isError = number && typed.isNotBlank() && typed.trim().toDoubleOrNull() == null,
        singleLine = !i.multiline,
        minLines = if (i.multiline) 4 else 1,
        maxLines = if (i.multiline) 12 else 1,
        keyboardOptions = KeyboardOptions(keyboardType = if (number) KeyboardType.Number else KeyboardType.Text),
        modifier = Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { focused = it.isFocused },
    )
}

/** ⭐ ComfyUI's "convert widget to input": a chip for each setting, on when it is a port that takes a wire. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AsPorts(node: Node, type: ComfyCanvasNode, keys: List<String>, onSet: (String) -> Unit) {
    var open by remember(node.id) { mutableStateOf(false) }
    MoreOptionsHeader(open, keys.filter { type.isPort(node, it) }, { open = !open }, title = R.string.comfy_as_ports, minHeight = 48.dp)
    if (!open) return
    Text(stringResource(R.string.comfy_as_ports_hint), style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (k in keys) {
            val on = type.isPort(node, k)
            // ⚠ A wired one is let go by taking the wire off, not from here.
            FilterChip(selected = on, onClick = { onSet(type.withPort(node, k, !on)) }, label = { Text(ComfyWords.word(LocalContext.current, k)) }, enabled = k !in node.inputs)
        }
    }
}
