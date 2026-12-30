package com.sh1roko.sdjupocket.dev

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sh1roko.sdjupocket.platform.runtime.NativePage
import com.sh1roko.sdjupocket.platform.runtime.PageEvent
import com.sh1roko.sdjupocket.platform.runtime.PageNode
import com.sh1roko.sdjupocket.platform.runtime.PageSection
import com.sh1roko.sdjupocket.ui.component.*
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Only the list body belongs to the plugin. The title, origin, back and retry actions stay native. */
@Composable
@NonSkippableComposable
internal fun PluginPage(
    entry: Entry,
    page: NativePage?,
    busy: Boolean,
    error: String?,
    onEvent: (NativePage, PageEvent) -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    bundled: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    onAccount: (() -> Unit)? = null,
    syncing: Boolean = false,
    syncError: String? = null,
) = key(entry.digest) {
    val send = rememberUpdatedState(onEvent)
    val actions = remember { PageActions(send) }
    // Publish even structurally identical reloads. Only interactive controls read this in composition.
    actions.frame = if (busy) null else page
    InkScaffold(
        title = entry.spec.name,
        onBack = onBack,
        actions = {
            PluginOrigin(bundled, busy && page != null)
            if (onAccount != null) TopBarAction("账号", !busy && !syncing, onClick = onAccount)
            else if (onRefresh != null) TopBarAction(if (syncing) "同步中" else "同步", !busy && !syncing, syncing, onRefresh)
        },
    ) { insets ->
        InkScrollPane(insets, Modifier.pageWidth(), header = {
            if (syncError != null && (onRefresh != null || onAccount != null)) Hint(syncError)
            if (error != null) {
                AppCard(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    insideMargin = PaddingValues(0.dp),
                ) {
                    SettingsRow(
                        title = if (page == null) "插件页面未能打开" else "更新未完成",
                        subtitle = error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        trailing = { TopBarAction("重试", enabled = !busy, onClick = onRetry) },
                    )
                }
            }
        }) { padding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().guardPagePresses(actions),
                contentPadding = PaddingValues(
                    top = padding.calculateTopPadding() + 4.dp,
                    bottom = padding.calculateBottomPadding() + 24.dp,
                ),
            ) {
                if (page == null) {
                    if (busy) item { LoadingHint("正在打开插件…", Modifier.padding(24.dp)) }
                } else {
                    // Each section is bounded to 16 nodes. Retain the scroll anchor on partial updates.
                    items(page.sections, key = { it.id }) { section ->
                        PluginSection(section, actions, Modifier.animateItem())
                    }
                }
            }
        }
    }
}

private class PageActions(private val send: State<(NativePage, PageEvent) -> Unit>) {
    var frame by mutableStateOf<NativePage?>(null, referentialEqualityPolicy())

    // Capture the source at composition, never retarget a queued click to the latest frame.
    fun bind(node: PageNode): ((String) -> Unit)? {
        val source = frame ?: return null
        return { value ->
            val event = PageEvent(node.id, value)
            // A reused lazy row may hold an equal node from a full reload, but its frame must be exact.
            if (source === frame && source.sections.any { node in it.nodes } && source.accepts(event)) {
                send.value(source, event)
            }
        }
    }
}

/** A reusable clickable can change its onClick mid-press, even if Compose coalesces the busy state. */
private fun Modifier.guardPagePresses(actions: PageActions) = pointerInput(actions) {
    awaitPointerEventScope {
        val starts = mutableMapOf<PointerId, NativePage?>()
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            event.changes.forEach { change ->
                if (change.changedToDownIgnoreConsumed()) starts[change.id] = actions.frame
                if (change.changedToUpIgnoreConsumed() && change.id in starts) {
                    val source = starts.remove(change.id)
                    if (source == null || source !== actions.frame) change.consume()
                }
            }
            // Once the list claims a drag let it finish normally, including the fling.
            awaitPointerEvent(PointerEventPass.Final).changes.forEach { change ->
                if (change.isConsumed && change.previousPressed && change.position != change.previousPosition) {
                    starts.remove(change.id)
                }
            }
        }
    }
}

@Composable
private fun PluginOrigin(bundled: Boolean, busy: Boolean) {
    var shine by remember { mutableStateOf(false) }
    LaunchedEffect(busy) {
        if (busy) delay(160)
        shine = busy
    }
    val accent = MiuixTheme.colorScheme.primary
    Text(
        text = if (bundled) "内置插件" else "本地插件",
        style = MiuixTheme.textStyles.footnote2,
        color = accent,
        modifier = Modifier.padding(end = 12.dp)
            .background(accent.copy(alpha = 0.10f), RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 1.dp)
            .semantics { if (busy) stateDescription = "正在更新" }
            .busyShine(shine),
    )
}

@Composable
private fun PluginSection(section: PageSection, actions: PageActions, modifier: Modifier) {
    val nodes: @Composable ColumnScope.() -> Unit = {
        Column(Modifier.fillMaxWidth().animateContentSize(tween(180))) {
            section.nodes.forEachIndexed { index, node ->
                key(node.id) {
                    if (index != 0) SettingsRowDivider()
                    PluginRow(node, actions)
                }
            }
        }
    }
    if (section.title.isNotEmpty()) {
        SettingsSection(section.title, modifier, nodes)
    } else {
        AppCard(
            modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 12.dp),
            insideMargin = PaddingValues(vertical = 2.dp),
            content = nodes,
        )
    }
}

@Composable
private fun PluginRow(node: PageNode, actions: PageActions) {
    when (node) {
        is PageNode.Text -> SettingsRow(node.label, subtitle = node.hint)
        is PageNode.Progress -> PluginProgress(node)
        is PageNode.Toggle -> {
            val action = if (node.enabled) actions.bind(node) else null
            SettingsRow(
                title = node.label,
                subtitle = node.hint,
                modifier = Modifier.toggleable(node.checked, enabled = action != null, role = Role.Switch) {
                    action?.invoke(if (it) "1" else "0")
                },
                // Disable the interactive row immediately, without flashing a grey switch on each tap.
                trailing = { Switch(checked = node.checked, enabled = node.enabled, onCheckedChange = null) },
            )
        }
        is PageNode.Choice -> PluginChoice(node, actions)
        is PageNode.Button -> {
            val action = if (node.enabled) actions.bind(node) else null
            val colors = MiuixTheme.colorScheme
            Column(
                Modifier.fillMaxWidth()
                    .clickable(enabled = action != null, role = Role.Button) { action?.invoke("") }
                    .heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
            ) {
                Text(
                    node.label, textAlign = TextAlign.Center, fontWeight = FontWeight.Medium,
                    style = MiuixTheme.textStyles.body1,
                    color = if (node.enabled) colors.primary else colors.onSurfaceVariantSummary,
                )
                if (node.hint.isNotEmpty()) Text(
                    node.hint, textAlign = TextAlign.Center, style = MiuixTheme.textStyles.footnote2,
                    color = colors.onSurfaceVariantSummary,
                )
            }
        }
    }
}

@Composable
private fun PluginProgress(node: PageNode.Progress) {
    val accent = MiuixTheme.colorScheme.primary
    val fraction = node.value / 100f
    val progress = animateFloatAsState(fraction, tween(260), label = "Page progress")
    SettingsRow(node.label, subtitle = node.hint, trailing = {
        AnimatedReading(node.value.toString() + "%") {
            Text(it, style = MiuixTheme.textStyles.title2, color = accent)
        }
    })
    Spacer(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp)
            .height(8.dp).progressSemantics(fraction).drawBehind {
                val radius = CornerRadius(size.height / 2)
                drawRoundRect(accent.copy(alpha = 0.12f), cornerRadius = radius)
                val width = size.width * progress.value
                val start = if (layoutDirection == LayoutDirection.Rtl) size.width - width else 0f
                drawRoundRect(accent, Offset(start, 0f), Size(width, size.height), radius)
            },
    )
}

@Composable
private fun PluginChoice(node: PageNode.Choice, actions: PageActions) {
    SettingsRow(node.label, subtitle = node.hint)
    val colors = MiuixTheme.colorScheme
    val thumb = colors.primary.copy(alpha = 0.14f)
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 12.dp)) {
        val count = node.options.size
        val cell = (maxWidth - 8.dp) / count
        // Fall back to a vertical group for long labels, large text and narrow windows.
        val glyph = with(LocalDensity.current) { 15.sp.toDp() }
        val stacked = cell < maxOf(48.dp, glyph * node.options.maxOf { it.length } + 16.dp)
        val group = Modifier.fillMaxWidth().selectableGroup().cardControlSurface().padding(4.dp)
        val action = if (node.enabled) actions.bind(node) else null
        val option: @Composable (Int, Modifier) -> Unit = { index, modifier ->
            val selected = index == node.selected
            Box(
                modifier.heightIn(min = 48.dp)
                    .selectable(selected, enabled = action != null, role = Role.RadioButton) {
                        if (!selected) action?.invoke(index.toString())
                    }
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    node.options[index],
                    textAlign = TextAlign.Center,
                    style = MiuixTheme.textStyles.footnote1,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = when {
                        !node.enabled -> colors.onSurfaceVariantSummary
                        selected -> colors.primary
                        else -> colors.onSurface
                    },
                )
            }
        }
        if (stacked) {
            Column(group) {
                for (index in node.options.indices) {
                    val background = if (index == node.selected) {
                        Modifier.background(thumb, RoundedCornerShape(10.dp))
                    } else Modifier
                    option(index, Modifier.fillMaxWidth().then(background))
                }
            }
        } else {
            val selection = key(node.options) {
                animateFloatAsState(node.selected.toFloat(), tween(210), label = "Page choice")
            }
            Row(group.drawBehind {
                val width = size.width / count
                val position = if (layoutDirection == LayoutDirection.Rtl) count - 1 - selection.value else selection.value
                drawRoundRect(thumb, Offset(width * position, 0f), Size(width, size.height), CornerRadius(10.dp.toPx()))
            }) {
                for (index in node.options.indices) option(index, Modifier.weight(1f))
            }
        }
    }
}
