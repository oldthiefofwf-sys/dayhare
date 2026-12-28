package com.abrah.nightmare.ui

import com.abrah.nightmare.ui.StudioOutlinedButton
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.abrah.nightmare.R

/** ⭐ A model's state: what the checkpoint the flow needs is doing. */
enum class LoadState { IDLE, LOADING, LOADED, NONE }

/**
 * ⭐ What the Run bar's RAM pill and the text-to-image page show — built in `MainActivity` from
 * the view model's `CanvasLoad` ([model] is the name, never with "(idle)" glued on any more).
 */
data class ShellLoad(
    val model: String,
    val state: LoadState,
    val ramFree: String,
    val ramTotal: String,
    /** ⭐ The battery temperature, whole °C, or null ([com.abrah.nightmare.HarnessViewModel.CanvasLoad.batteryTempC]). */
    val tempC: String? = null,
    /** ⭐ The chip's CPU, GPU and NPU, whole °C, when Settings asks for them ([com.abrah.nightmare.ChipTemps], GitHub #78). */
    val chip: List<String>? = null,
)

/** ⭐ THE RAM line, the same wherever it stands: free / total, and the temperature when the phone gives one. */
@Composable
internal fun ramLine(load: ShellLoad): String =
    load.chip?.let { (c, g, n) -> stringResource(R.string.shell_ram_chip, load.ramFree, load.ramTotal, c, g, n, load.tempC ?: "?") }
        ?: load.tempC?.let { stringResource(R.string.shell_ram_temp, load.ramFree, load.ramTotal, it) }
        ?: stringResource(R.string.shell_ram, load.ramFree, load.ramTotal)

/** Where this app comes from. ⚠ CC BY-NC 4.0 asks for the name, the licence and that it was changed, where people see it. */
internal const val ORIGIN_URL = "https://github.com/AbrahamPaulJ/nightmare-mobile"
internal const val LICENCE_URL = "https://creativecommons.org/licenses/by-nc/4.0/"

/** ⭐ Settings' last page: the app and its build, whose work it is built on, this phone, and support for that work's author. */
@Composable
internal fun AboutPage(version: String, onDevice: () -> Unit) {
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    var supporting by remember { mutableStateOf(false) }
    var reading by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        StudioCard {
            BrandMark()
            Text("v$version", style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.about_origin), style = MaterialTheme.typography.bodyMedium)
        }
        AboutRow(FileIcon, "Nightmare Mobile", stringResource(R.string.about_origin_link)) { runCatching { uri.openUri(ORIGIN_URL) } }
        AboutRow(FileIcon, "CC BY-NC 4.0", stringResource(R.string.about_licence)) { runCatching { uri.openUri(LICENCE_URL) } }
        AboutRow(FileIcon, stringResource(R.string.about_notices), stringResource(R.string.about_notices_note)) { reading = true }
        AboutRow(ChipIcon, stringResource(R.string.drawer_about), stringResource(R.string.about_device), onDevice)
        AboutRow(Icons.Filled.Favorite, stringResource(R.string.support_title)) { supporting = true }
    }
    if (supporting) SupportDialog { supporting = false }
    if (reading) NoticesDialog { reading = false }
}

/** The links the Support popup opens. The original author's, not Dayhare's. */
internal const val COFFEE_URL = "https://buymeacoffee.com/abrahampaulj"
/** ⭐ The second way, for supporters in China (README, the user 2026-11-29). */
internal const val AFDIAN_URL = "https://afdian.com/a/abrahampj"
internal const val NPUFORGE_URL = "https://github.com/AbrahamPaulJ/npuforge"
internal const val FACEFUSION_URL = "https://github.com/AbrahamPaulJ/facefusion-mobile"

/**
 * ⭐ Why support helps, the coffee link, and the author's other two apps (the user's words,
 * 2026-10-14). Links open in the browser; nothing is sent from the app.
 */
@Composable
internal fun SupportDialog(onDismiss: () -> Unit) {
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    fun open(url: String) = runCatching { uri.openUri(url) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.support_title)) },
        text = {
            // ⚠ Scrolls: an AlertDialog does not scroll its own text slot (as [BatchSheet]).
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.support_body), style = MaterialTheme.typography.bodyMedium)
                com.abrah.nightmare.ui.StudioButton(onClick = { open(COFFEE_URL) }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.Favorite, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.support_coffee))
                }
                com.abrah.nightmare.ui.StudioOutlinedButton(onClick = { open(AFDIAN_URL) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.support_afdian))
                }
                DrawerLabel(stringResource(R.string.support_more))
                for ((name, body, url) in listOf(
                    Triple("npuforge", R.string.support_npuforge, NPUFORGE_URL),
                    Triple("FaceFusion Mobile", R.string.support_facefusion, FACEFUSION_URL),
                )) {
                    Surface(
                        onClick = { open(url) },
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(name, style = MaterialTheme.typography.titleSmall)
                                Text(stringResource(body), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = { com.abrah.nightmare.ui.StudioButton(onClick = onDismiss) { Text(stringResource(R.string.ok)) } },
    )
}

/** ⭐ A row that leads somewhere: icon, name, what it is, ›. */
@Composable
private fun AboutRow(icon: ImageVector, label: String, note: String? = null, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.bodyLarge)
                if (note != null) Text(note, style = NoteTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** ⭐ A section's name: small capitals in the accent colour. */
@Composable
private fun DrawerLabel(text: String) {
    Text(
        text.uppercase(), style = MaterialTheme.typography.labelLarge.copy(letterSpacing = 1.sp),
        color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 2.dp),
    )
}

/** ⭐ A state as an outlined badge in its colour — Unsaved (amber), Idle (green), Loaded (violet). */
@Composable
internal fun StateBadge(text: String, color: Color) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = color.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, color),
        contentColor = color,
    ) {
        Text(text, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
    }
}
