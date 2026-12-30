package com.abrah.nightmare.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.LoraLibrary
import com.abrah.nightmare.LoraSpec
import com.abrah.nightmare.ModelCatalog
import com.abrah.nightmare.ModelSpec
import com.abrah.nightmare.PromptLoras
import com.abrah.nightmare.R
import com.abrah.nightmare.Res
import com.abrah.nightmare.canvas.ChoiceDropdown
import com.abrah.nightmare.canvas.LoraSuggestions
import com.abrah.nightmare.canvas.PromptExpandButton
import com.abrah.nightmare.canvas.ProseLabel
import com.abrah.nightmare.canvas.RunFrame
import com.abrah.nightmare.canvas.RunLogState
import com.abrah.nightmare.canvas.TagSuggestions
import com.abrah.nightmare.canvas.formatMs
import com.abrah.nightmare.create.CreateForm
import kotlin.math.roundToInt

/** ⭐ What the text-to-image page shows, apart from its form. */
class CreateView(
    val spec: ModelSpec?,
    val models: List<ModelSpec>,
    /** What [spec] renders on this phone, for a model with a list of sizes. */
    val sizes: List<Res> = spec?.resolutions.orEmpty(),
    val takesLoras: Boolean = false,
    /** A picture is being made: [run] counts it, [frame] is what there is of it. */
    val generating: Boolean = false,
    val run: RunLogState = RunLogState(),
    val frame: ImageBitmap? = null,
    val turn: Pair<Int, Int> = 1 to 1,
    /** Something else has the engine: Generate waits for it. */
    val busyElsewhere: Boolean = false,
    /** The last Generate's pictures, and which is shown. */
    val shots: List<ImageBitmap?> = emptyList(),
    val shown: Int = 0,
    val favourite: Boolean = false,
    /** ⚠ False for the moment between a picture's arrival and its place in the gallery: nothing to act on yet. */
    val kept: Boolean = false,
    val enlarging: Boolean = false,
    val lastSeed: Long? = null,
    val estimateMs: Long? = null,
    val error: String? = null,
    /** ⭐ Finish now ([com.abrah.nightmare.FinishNow]): null while the engine does not offer it, false where a tap would do nothing any more. */
    val finish: Boolean? = null,
)

class CreateActions(
    val edit: ((CreateForm) -> CreateForm) -> Unit = {},
    val model: (ModelSpec) -> Unit = {},
    val generate: () -> Unit = {},
    val cancel: () -> Unit = {},
    val finish: () -> Unit = {},
    val show: (Int) -> Unit = {},
    val open: () -> Unit = {},
    val favourite: () -> Unit = {},
    val save: () -> Unit = {},
    val share: () -> Unit = {},
    val enlarge: () -> Unit = {},
    val delete: () -> Unit = {},
    val loras: () -> Unit = {},
    val nodes: () -> Unit = {},
    val models: () -> Unit = {},
    val settings: () -> Unit = {},
    val dismissError: () -> Unit = {},
)

/**
 * ⭐⭐ The text-to-image page, in the order of A1111's txt2img tab: the checkpoint, the two prompts, the sampling, Hires. fix, the
 * size, the batch, CFG and the seed. The picture is on top, where Generate leaves the eye.
 */
@Composable
fun CreateScreen(form: CreateForm, view: CreateView, act: CreateActions, modifier: Modifier = Modifier) {
    val scroll = rememberScrollState()
    val focus = LocalFocusManager.current
    // ⭐ To the picture as it starts forming, however far down the page Generate was reached from.
    LaunchedEffect(view.generating) { if (view.generating) scroll.animateScrollTo(0) }
    Column(modifier.fillMaxSize().imePadding()) {
        PageBar(title = { BrandMark(Modifier.weight(1f)) }, actions = { SettingsButton(act.settings) })
        if (view.models.isEmpty()) {
            NoModel(act.models, Modifier.weight(1f))
            return@Column
        }
        val sheet = Modifier.padding(horizontal = SCREEN_GUTTER)
        val go = { focus.clearFocus(); act.generate() }
        if (shortWindow()) Row(Modifier.weight(1f).fillMaxWidth()) {
            // ⭐ Sideways: the picture and the button beside the settings, not above them.
            Column(Modifier.weight(1f).fillMaxHeight().padding(start = SCREEN_GUTTER), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f).fillMaxWidth()) { Picture(form, view, act, Modifier.fillMaxSize()) }
                GenerateBar(view, act, go, Modifier.windowInsetsPadding(BottomSafe))
            }
            Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(scroll).then(sheet), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Settings(form, view, act)
            }
        } else {
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).then(sheet).padding(bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Picture(form, view, act, Modifier.fillMaxWidth())
                Settings(form, view, act)
            }
            GenerateBar(view, act, go, sheet.padding(vertical = 8.dp).windowInsetsPadding(BottomSafe))
        }
    }
}

@Composable
private fun NoModel(onModels: () -> Unit, modifier: Modifier) = Box(modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.widthIn(max = 420.dp)) {
        Icon(CubeLineIcon, contentDescription = null, modifier = Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(stringResource(R.string.create_no_model), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(stringResource(R.string.create_no_model_note), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        StudioButton(onModels) { Text(stringResource(R.string.create_open_models)) }
    }
}

// ---- the picture -----------------------------------------------------------------------------------------------------

@Composable
private fun Picture(form: CreateForm, view: CreateView, act: CreateActions, modifier: Modifier) {
    val done = view.shots.getOrNull(view.shown)
    view.error?.let { ErrorNotice(it, Modifier.fillMaxWidth(), reportable = true, onClose = act.dismissError) }
    if (!view.generating && done == null) return
    val short = shortWindow()
    // ⚠ Never the whole screen: a tall picture leaves the prompt under it in sight.
    val most = (LocalConfiguration.current.screenHeightDp * 0.5f).dp
    Surface(modifier, shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            val box = if (short) Modifier.weight(1f).fillMaxWidth() else Modifier.fillMaxWidth().heightIn(max = most)
            if (view.generating) {
                RunFrame(view.run, form.width.toFloat() / form.height, box, fullLogOnTap = false, forming = view.frame)
                if (view.turn.second > 1) Text(
                    stringResource(R.string.create_turn, view.turn.first, view.turn.second), style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            } else if (done != null) {
                Box(box, contentAlignment = Alignment.Center) {
                    Image(
                        done, contentDescription = stringResource(R.string.create_picture_cd), contentScale = ContentScale.Fit,
                        modifier = Modifier.aspectRatio(done.width.toFloat() / done.height, matchHeightConstraintsFirst = done.height > done.width)
                            .clip(RoundedCornerShape(18.dp)).clickable(enabled = view.kept, onClick = act.open),
                    )
                }
                if (view.shots.size > 1) Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    view.shots.forEachIndexed { i, b ->
                        val name = stringResource(R.string.create_shot_cd, i + 1, view.shots.size)
                        val on = i == view.shown
                        Surface(
                            onClick = { act.show(i) }, shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            border = if (on) androidx.compose.foundation.BorderStroke(3.dp, MaterialTheme.studio.accentText) else null,
                            modifier = Modifier.size(56.dp).semantics { contentDescription = name; selected = on },
                        ) { b?.let { Image(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) } }
                    }
                }
                val enlarge = if (view.enlarging) R.string.create_enlarging else R.string.create_enlarge
                val words = listOf(R.string.create_favourite, R.string.create_save, R.string.create_share, enlarge, R.string.delete).map { stringResource(it) }
                // ⭐ The words under the icons all or none: on a small phone some languages' do not fit a fifth of the row,
                // and a word cut to "Down…" says less than its icon.
                val pen = androidx.compose.ui.text.rememberTextMeasurer()
                val style = MaterialTheme.typography.labelSmall
                androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val slot = constraints.maxWidth / words.size
                    val named = remember(words, slot, style) { words.all { pen.measure(it, style, softWrap = false, maxLines = 1).size.width <= slot } }
                    Row(Modifier.fillMaxWidth()) {
                        val able = view.kept && !view.enlarging
                        Act(if (view.favourite) Icons.Filled.Star else StarLineIcon, words[0], named, able, act.favourite, on = view.favourite)
                        Act(DownloadIcon, words[1], named, able, act.save)
                        Act(ShareIcon, words[2], named, able, act.share)
                        Act(UpscaleIcon, words[3], named, able && !view.busyElsewhere, act.enlarge)
                        Act(Icons.Filled.Delete, words[4], named, able, act.delete)
                    }
                }
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.Act(icon: ImageVector, word: String, named: Boolean, enabled: Boolean, onClick: () -> Unit, on: Boolean? = null) {
    val ink = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.38f)
    if (!named) {
        HintIconButton(onClick, word, Modifier.weight(1f).height(48.dp).semantics { if (on != null) selected = on }, enabled = enabled) {
            Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(24.dp))
        }
        return
    }
    Column(
        Modifier.weight(1f).height(56.dp).clip(RoundedCornerShape(16.dp)).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { if (on != null) selected = on },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(22.dp))
        Text(word, style = MaterialTheme.typography.labelSmall, color = ink, maxLines = 1)
    }
}

/** ⭐ The page's one yellow button, with what it costs; while it works, the way to stop it, and beside that the way to have the picture as it is. */
@Composable
private fun GenerateBar(view: CreateView, act: CreateActions, onGenerate: () -> Unit, modifier: Modifier) {
    val finish = view.finish.takeIf { view.generating } ?: return GenerateButton(view, act.cancel, onGenerate, modifier.fillMaxWidth())
    Row(modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        GenerateButton(view, act.cancel, onGenerate, Modifier.weight(1f))
        Surface(
            onClick = act.finish, enabled = finish, shape = CircleShape,
            color = if (finish) MaterialTheme.studio.action else MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = if (finish) MaterialTheme.studio.onAction else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).height(56.dp).semantics { role = Role.Button },
        ) {
            Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), Arrangement.Center, Alignment.CenterVertically) {
                Text(stringResource(R.string.finish_now), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun GenerateButton(view: CreateView, onCancel: () -> Unit, onGenerate: () -> Unit, modifier: Modifier) {
    val on = !view.generating && !view.busyElsewhere
    Surface(
        onClick = if (view.generating) onCancel else onGenerate, enabled = on || view.generating, shape = CircleShape,
        color = when { view.generating -> MaterialTheme.colorScheme.surfaceContainer; on -> MaterialTheme.studio.action; else -> MaterialTheme.colorScheme.surfaceContainerHighest },
        contentColor = when { view.generating -> MaterialTheme.colorScheme.onSurface; on -> MaterialTheme.studio.onAction; else -> MaterialTheme.colorScheme.onSurfaceVariant },
        border = if (view.generating) androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.studio.controlBorder) else null,
        modifier = modifier.height(56.dp).semantics { role = Role.Button },
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = 20.dp), Arrangement.Center, Alignment.CenterVertically) {
            Text(
                stringResource(
                    when {
                        view.generating -> R.string.cancel
                        view.busyElsewhere -> R.string.create_busy
                        view.shots.isNotEmpty() -> R.string.create_again
                        else -> R.string.create_generate
                    },
                ),
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (on) view.estimateMs?.let {
                Text(stringResource(R.string.create_about, about(it)), style = MaterialTheme.typography.bodyMedium, maxLines = 1, modifier = Modifier.padding(start = 10.dp))
            }
        }
    }
}

/** `40 s`, `3 min`: ⚠ rounded, since it is a guess from the last picture. */
@Composable
private fun about(ms: Long): String {
    val s = (ms / 1000).toInt()
    return if (s < 90) stringResource(R.string.create_seconds, ((s + 2) / 5 * 5).coerceAtLeast(5)) else stringResource(R.string.create_minutes, (s + 30) / 60)
}

// ---- the settings ----------------------------------------------------------------------------------------------------

@Composable
private fun Card(content: @Composable ColumnScope.() -> Unit) =
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Settings(form: CreateForm, view: CreateView, act: CreateActions) {
    val spec = view.spec ?: return
    Card {
        ModelChoice(spec, view.models, act.model, act.models)
        Prompt(R.string.create_prompt, form.prompt, spec, { t -> act.edit { it.copy(prompt = t) } }, note = null, lines = 3)
        Prompt(
            R.string.create_negative, form.negative, spec, { t -> act.edit { it.copy(negative = t) } }, lines = 1,
            // ⭐ Said, not hidden: at CFG 1 the engine never reads it, as in WebUI.
            note = if (form.cfg <= 1.0) stringResource(R.string.create_negative_off) else null,
        )
        if (view.takesLoras) Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
        ) {
            StudioTextButton(act.loras) { Text(stringResource(R.string.create_lora)) }
            for (l in form.loras) Pill("${l.name} ${LoraSpec.number(l.strength)}", act.loras)
        } else Text(stringResource(R.string.create_lora_none, spec.label), style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Card {
        val samplers = remember(spec.id) { CreateForm.samplers(spec) }
        val schedules = remember(spec.id, form.sampler) { CreateForm.schedules(spec, form.sampler) }
        Pair2(
            { ChoiceDropdown(stringResource(R.string.create_sampler), null, samplers.map(CreateForm::samplerLabel), CreateForm.samplerLabel(form.sampler), { l ->
                val s = samplers.first { CreateForm.samplerLabel(it) == l }
                val has = CreateForm.schedules(spec, s)
                act.edit { it.copy(sampler = s, schedule = if (it.schedule in has) it.schedule else has.first()) }
            }) },
            { ChoiceDropdown(stringResource(R.string.create_schedule), null, schedules.map(CreateForm::scheduleLabel), CreateForm.scheduleLabel(form.schedule), { l ->
                act.edit { it.copy(schedule = schedules.first { s -> CreateForm.scheduleLabel(s) == l }) }
            }) },
        )
        Dial(R.string.create_steps, form.steps.toDouble(), 1.0, CreateForm.STEPS_TOP.toDouble(), 1.0) { v -> act.edit { it.copy(steps = v.toInt()) } }
        Dial(R.string.create_cfg, form.cfg, 1.0, CreateForm.CFG_TOP, 0.1) { v -> act.edit { it.copy(cfg = v) } }
    }
    Card { Size(form, spec, view.sizes, act.edit) }
    Card { Hires(form, spec, act.edit) }
    Card {
        Dial(R.string.create_count, form.count.toDouble(), 1.0, CreateForm.COUNT_TOP.toDouble(), 1.0) { v -> act.edit { it.copy(count = v.toInt()) } }
        Seed(form.seed, view.lastSeed) { s -> act.edit { it.copy(seed = s) } }
        StudioTextButton(act.nodes) { Icon(GraphLineIcon, null, Modifier.size(18.dp)); Text(stringResource(R.string.create_open_nodes), Modifier.padding(start = 8.dp)) }
    }
}

/** ⭐ Two controls side by side where they fit, one under the other where they do not. */
@Composable
private fun Pair2(a: @Composable () -> Unit, b: @Composable () -> Unit) = BoxWithConstraints {
    if (maxWidth < 300.dp) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { a(); b() }
    else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Box(Modifier.weight(1f)) { a() }; Box(Modifier.weight(1f)) { b() } }
}

/** ⭐ "Stable Diffusion checkpoint": what is on the phone, and the way to more. */
@Composable
private fun ModelChoice(spec: ModelSpec, models: List<ModelSpec>, onPick: (ModelSpec) -> Unit, onMore: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val name = stringResource(R.string.create_model)
    Box {
        Surface(
            onClick = { open = true }, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest,
            modifier = Modifier.fillMaxWidth().semantics { role = Role.DropdownList; contentDescription = name; stateDescription = spec.label },
        ) {
            Row(Modifier.heightIn(min = 52.dp).padding(horizontal = 14.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Icon(CubeLineIcon, null, Modifier.size(20.dp))
                Column(Modifier.weight(1f)) {
                    Text(spec.label, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(spec.family.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
                Icon(ChevronDownIcon, null, Modifier.size(20.dp))
            }
        }
        DropdownMenu(open, { open = false }) {
            for (m in models) DropdownMenuItem(
                text = { Text(m.label, fontWeight = if (m.id == spec.id) FontWeight.Bold else null) },
                onClick = { open = false; onPick(m) }, modifier = Modifier.semantics { selected = m.id == spec.id },
            )
            DropdownMenuItem(text = { Text(stringResource(R.string.create_more_models)) }, onClick = { open = false; onMore() })
        }
    }
}

/** ⭐ A prompt box: tag and LoRA suggestions under it while it is written in, its token count in its label. */
@Composable
private fun Prompt(label: Int, text: String, spec: ModelSpec, onSet: (String) -> Unit, note: String?, lines: Int) {
    var value by remember { mutableStateOf(TextFieldValue(text, TextRange(text.length))) }
    var focused by remember { mutableStateOf(false) }
    // ⚠ The form changed somewhere else (a LoRA picked, another model's prompt): the box follows, its caret at the end.
    if (value.text != text && !focused) value = TextFieldValue(text, TextRange(text.length))
    LaunchedEffect(text) { if (value.text != text) value = TextFieldValue(text, TextRange(text.length)) }
    val put: (TextFieldValue) -> Unit = { v -> val changed = v.text != value.text; value = v; if (changed) onSet(v.text) }
    val name = stringResource(label)
    Column {
        Box {
            OutlinedTextField(
                value, put, minLines = lines, maxLines = 8,
                label = { ProseLabel(name, null, com.abrah.nightmare.PromptTokens.count(value.text, com.abrah.nightmare.PromptTokens.budgetForModel(spec))) },
                supportingText = note?.takeIf { !focused }?.let { { Text(it, style = NoteTextStyle) } },
                modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
            )
            Box(Modifier.align(Alignment.TopEnd)) { PromptExpandButton(name, value.text) { put(TextFieldValue(it, TextRange(it.length))) } }
        }
        if (focused) {
            val at = value.selection.start
            val tag = PromptLoras.openTagAt(value.text, at)
            if (tag != null) {
                val hint = remember(spec.id) { PromptLoras.Hint(emptySet(), listOfNotNull(LoraLibrary.Base.of(spec)).toSet()) }
                LoraSuggestions(tag, hint) { file ->
                    val (t, from, to) = PromptLoras.complete(value.text, tag, at, file)
                    put(TextFieldValue(t, TextRange(from, to)))
                }
            } else TagSuggestions(value) { range, word ->
                com.abrah.nightmare.TagDictionary.complete(value.text, range, word)?.let { (t, caret) -> put(TextFieldValue(t, TextRange(caret))) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Size(form: CreateForm, spec: ModelSpec, sizes: List<Res>, edit: ((CreateForm) -> CreateForm) -> Unit) {
    val any = CreateForm.anySize(spec)
    val shapes = remember(spec.id, sizes) { CreateForm.shapes(spec, sizes) }
    fun set(w: Int, h: Int) = edit { it.copy(width = w, height = h) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("${form.width} × ${form.height}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        if (form.width != form.height && (any || shapes.any { it.second.width == form.height && it.second.height == form.width })) {
            HintIconButton({ set(form.height, form.width) }, stringResource(R.string.create_swap)) { Icon(TurnIcon, null, Modifier.size(20.dp)) }
        }
    }
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((name, r) in shapes) Pill(name, { set(r.width, r.height) }, on = r.width == form.width && r.height == form.height, said = "$name, ${r.width} × ${r.height}")
    }
    if (any) {
        val top = ModelCatalog.ditMax(spec.family)
        // ⚠ The other side gives way where the two together are more than the engine renders ([ModelCatalog.keptSize]).
        Dial(R.string.create_width, form.width.toDouble(), 512.0, top.toDouble(), 64.0) { v -> ModelCatalog.keptSize(spec, v.toInt(), form.height).let { set(it.width, it.height) } }
        Dial(R.string.create_height, form.height.toDouble(), 512.0, top.toDouble(), 64.0) { v -> ModelCatalog.keptSize(spec, form.width, v.toInt()).let { set(it.width, it.height) } }
    }
}

@Composable
private fun Hires(form: CreateForm, spec: ModelSpec, edit: ((CreateForm) -> CreateForm) -> Unit) {
    val fits = { scale: Double -> CreateForm.hiresSize(form.copy(hiresScale = scale), spec) }
    val scales = remember(form.width, form.height, spec.id) { listOf(1.25, 1.5, 1.75, 2.0).filter { fits(it) != null } }
    val to = if (form.hires) fits(form.hiresScale) else null
    SwitchRow(
        stringResource(R.string.create_hires),
        when {
            scales.isEmpty() -> stringResource(R.string.create_hires_none, spec.label)
            to != null -> stringResource(R.string.create_hires_to, form.width, form.height, to.width, to.height)
            else -> stringResource(R.string.create_hires_note)
        },
        checked = form.hires && scales.isNotEmpty(), enabled = scales.isNotEmpty(),
        onChange = { on -> edit { it.copy(hires = on, hiresScale = if (it.hiresScale in scales) it.hiresScale else scales.filter { s -> s <= 1.5 }.maxOrNull() ?: scales.first()) } },
    )
    if (!form.hires || scales.isEmpty()) return
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.create_hires_scale), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        for (s in scales) Pill("${LoraSpec.number(s)}×", { edit { it.copy(hiresScale = s) } }, on = s == form.hiresScale)
    }
    Dial(R.string.create_hires_steps, form.hiresSteps.toDouble(), 0.0, CreateForm.STEPS_TOP.toDouble(), 1.0) { v -> edit { it.copy(hiresSteps = v.toInt()) } }
    Dial(R.string.create_denoise, form.hiresDenoise, 0.05, 1.0, 0.05) { v -> edit { it.copy(hiresDenoise = v) } }
}

/** ⭐ As A1111: the number, a die back to -1, and the last picture's seed again. */
@Composable
private fun Seed(seed: Long, last: Long?, onSet: (Long) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    var text by remember(seed) { mutableStateOf(seed.toString()) }
    OutlinedTextField(
        text, { t ->
            text = t.filterIndexed { i, c -> c.isDigit() || (i == 0 && c == '-') }.take(11)
            text.toLongOrNull()?.takeIf { it in CreateForm.RANDOM..(CreateForm.SEED_TOP - CreateForm.COUNT_TOP) }?.let(onSet)
        },
        label = { Text(stringResource(R.string.create_seed)) }, singleLine = true,
        supportingText = { Text(stringResource(if (seed < 0) R.string.create_seed_random else R.string.create_seed_fixed), style = NoteTextStyle) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        modifier = Modifier.weight(1f).onFocusChanged { if (!it.isFocused) text = seed.toString() },
    )
    HintIconButton({ onSet(CreateForm.RANDOM) }, stringResource(R.string.create_seed_roll), enabled = seed >= 0) { Icon(DiceIcon, null) }
    HintIconButton({ last?.let(onSet) }, stringResource(R.string.create_seed_reuse), enabled = last != null && last != seed) { Icon(ReuseIcon, null) }
}

@Composable
private fun Pill(text: String, onClick: () -> Unit, on: Boolean = false, said: String? = null) = Surface(
    onClick = onClick, shape = CircleShape,
    color = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.surfaceContainerHighest,
    contentColor = if (on) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface,
    modifier = Modifier.semantics { selected = on; if (said != null) contentDescription = said },
) {
    Box(Modifier.heightIn(min = 40.dp).padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** ⭐ A number as WebUI has it: a slider, and a box to type it in. */
@Composable
private fun Dial(label: Int, value: Double, from: Double, to: Double, step: Double, onSet: (Double) -> Unit) {
    val whole = step >= 1.0
    fun snap(v: Double) = (Math.round(v / step) * step).coerceIn(from, to).let { if (whole) it else Math.round(it * 100) / 100.0 }
    fun say(v: Double) = if (whole) v.roundToInt().toString() else LoraSpec.number(v)
    val name = stringResource(label)
    val focus = LocalFocusManager.current
    var typed by remember(value) { mutableStateOf(say(value)) }
    val settle = { typed.replace(',', '.').toDoubleOrNull()?.let { onSet(snap(it)) }; typed = say(value) }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            BasicTextField(
                typed, { t -> typed = t.filter { it.isDigit() || (!whole && (it == '.' || it == ',')) }.take(6) }, singleLine = true,
                textStyle = metaValueStyle().copy(color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center),
                cursorBrush = SolidColor(MaterialTheme.studio.accentText),
                keyboardOptions = KeyboardOptions(keyboardType = if (whole) KeyboardType.Number else KeyboardType.Decimal, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { settle(); focus.clearFocus() }),
                modifier = Modifier.width(64.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .padding(vertical = 8.dp).semantics { contentDescription = name }.onFocusChanged { if (!it.isFocused && typed != say(value)) settle() },
            )
        }
        Slider(
            value.coerceIn(from, to).toFloat(), { onSet(snap(it.toDouble())) }, valueRange = from.toFloat()..to.toFloat(),
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = name; stateDescription = say(value) },
        )
    }
}
