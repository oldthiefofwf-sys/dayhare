package com.abrah.nightmare.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.abrah.nightmare.MainView
import com.abrah.nightmare.R
import kotlinx.coroutines.launch

/** ⭐ The four places the app has, in the bar's order. Every [MainView] is in one of them ([shellTabOf]). */
enum class ShellTab(@androidx.annotation.StringRes val label: Int, val icon: ImageVector) {
    CREATE(R.string.tab_create, DrawIcon),
    NODES(R.string.tab_nodes, GraphLineIcon),
    GALLERY(R.string.nav_results, GalleryIcon),
    MODELS(R.string.nav_models, CubeLineIcon),
}

fun shellTabOf(v: MainView): ShellTab = when (v) {
    MainView.CREATE -> ShellTab.CREATE
    MainView.RESULTS -> ShellTab.GALLERY
    MainView.MODELS -> ShellTab.MODELS
    // ⭐ The saved and ready-made flows are opened from the nodes and land on them.
    MainView.FLOWS, MainView.AGENT, MainView.NODES, MainView.GRAPH -> ShellTab.NODES
}

/**
 * ⭐⭐ Dayhare's shell: one page and, under it, the bar that leads to the four of them. Sideways the bar stands on the left,
 * where a phone has room. ⚠ With the keyboard up the bar is gone: the text being typed needs the height, and nobody
 * changes page mid-word.
 * ⚠ The bar owns the bottom edge, so what the page would keep clear of it is consumed here; without the bar the page keeps
 * its own.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DayhareShell(
    tab: ShellTab,
    onTab: (ShellTab) -> Unit,
    modifier: Modifier = Modifier,
    /** ⭐ The page a picture is being made for: a dot on its tab, seen from the others. */
    working: ShellTab? = null,
    content: @Composable () -> Unit,
) {
    val sideways = shortWindow()
    val bar = !WindowInsets.isImeVisible
    if (sideways) Row(modifier.fillMaxSize()) {
        ShellBar(tab, onTab, working, rail = true)
        Box(Modifier.weight(1f).fillMaxHeight()) { content() }
    } else Column(modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth().then(if (bar) Modifier.consumeWindowInsets(BottomSafe) else Modifier)) { content() }
        if (bar) ShellBar(tab, onTab, working, rail = false)
    }
}

@Composable
private fun ShellBar(tab: ShellTab, onTab: (ShellTab) -> Unit, working: ShellTab?, rail: Boolean) {
    // ⭐ The tap lights its tab at once and the page follows a frame later: drawing a whole page in the tap's own frame
    // held the highlight back.
    var tapped by remember { mutableStateOf<ShellTab?>(null) }
    LaunchedEffect(tab) { tapped = null }
    val scope = rememberCoroutineScope()
    val go: (ShellTab) -> Unit = { t ->
        tapped = t
        scope.launch { withFrameNanos { }; onTab(t); tapped = null }
    }
    val shown = tapped ?: tab
    val shape = if (rail) RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp) else RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    Surface(shape = shape, color = MaterialTheme.colorScheme.surfaceContainer) {
        if (rail) Column(
            Modifier.fillMaxHeight().width(76.dp).statusBarsPadding().selectableGroup().padding(vertical = 8.dp),
            verticalArrangement = Arrangement.SpaceEvenly,
        ) { for (t in ShellTab.entries) ShellItem(t, t == shown, t == working, Modifier.fillMaxWidth()) { go(t) } }
        else Row(
            Modifier.fillMaxWidth().windowInsetsPadding(BottomSafe).selectableGroup().padding(horizontal = 8.dp, vertical = 6.dp),
        ) { for (t in ShellTab.entries) ShellItem(t, t == shown, t == working, Modifier.weight(1f)) { go(t) } }
    }
}

@Composable
private fun ShellItem(tab: ShellTab, selected: Boolean, working: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val ink = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
    val busyWord = stringResource(R.string.tab_working)
    Column(
        modifier.height(54.dp).clip(RoundedCornerShape(16.dp))
            .selectable(selected, remember { MutableInteractionSource() }, androidx.compose.material3.ripple(), role = Role.Tab, onClick = onClick)
            .semantics { if (working) stateDescription = busyWord },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier.width(56.dp).height(30.dp).clip(CircleShape)
                .background(if (selected) MaterialTheme.colorScheme.primaryContainer else androidx.compose.ui.graphics.Color.Transparent),
            contentAlignment = Alignment.Center,
        ) {
            Icon(tab.icon, contentDescription = null, tint = ink, modifier = Modifier.size(22.dp))
            if (working) Box(
                Modifier.align(Alignment.TopEnd).offset(x = (-10).dp, y = 3.dp).size(8.dp).clip(CircleShape)
                    .background(MaterialTheme.studio.action),
            )
        }
        Text(
            stringResource(tab.label), style = MaterialTheme.typography.labelSmall, color = ink, maxLines = 1,
            overflow = TextOverflow.Ellipsis, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        )
    }
}

/** ⭐ The top of a page: what it is on the left, what it can do on the right, clear of the status bar. */
@Composable
fun PageBar(
    modifier: Modifier = Modifier,
    title: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
    actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) = Row(
    modifier.fillMaxWidth().statusBarsPadding().height(56.dp).padding(start = 16.dp, end = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    title()
    actions()
}

/** ⭐ The way into Settings, on every page's bar. */
@Composable
fun SettingsButton(onClick: () -> Unit) = HintIconButton(onClick = onClick, hint = stringResource(R.string.cd_settings)) {
    Icon(SlidersIcon, contentDescription = null)
}
