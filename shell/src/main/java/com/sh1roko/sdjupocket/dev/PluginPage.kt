package com.sh1roko.sdjupocket.dev

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.sh1roko.sdjupocket.platform.runtime.NativePage
import com.sh1roko.sdjupocket.platform.runtime.PageEvent
import com.sh1roko.sdjupocket.platform.runtime.PageNode
import com.sh1roko.sdjupocket.platform.runtime.PageSection
import com.sh1roko.sdjupocket.ui.component.*
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.icon.basic.ArrowRight
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Link
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Plugin actions always refer to the approved frame. Local imports keep a host-owned origin and exit. */
@Composable
@NonSkippableComposable
internal fun PluginPage(
    neighbours: PagerWindow,
    entry: Entry,
    page: NativePage?,
    busy: Boolean,
    error: String?,
    onEvent: (NativePage, PageEvent) -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    bundled: Boolean = false,
    simulated: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    onAccount: (() -> Unit)? = null,
    accountLabel: String = "账号",
    syncing: Boolean = false,
    syncError: String? = null,
    onExternal: (() -> Unit)? = null,
    externalLabel: String = "",
    onTick: (() -> Unit)? = null,
) = key(entry.digest) {
    val send = rememberUpdatedState(onEvent)
    val actions = remember { PageActions(send) }
    // Publish even structurally identical reloads. Only interactive controls read this in composition.
    actions.frame = if (busy) null else page
    if (onTick != null && page != null && !busy && !syncing && error == null) {
        val tick by rememberUpdatedState(onTick)
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    delay(60_000L - System.currentTimeMillis() % 60_000L)
                    tick()
                }
            }
        }
    }
    if (page != null && (page.title.isNotEmpty() || page.actions.isNotEmpty())) {
        PluginWorkspace(entry, page, neighbours, actions, bundled, simulated, busy, error, onRetry, onBack, onAccount, accountLabel)
    } else {
        val tabs = page?.sections?.firstOrNull()?.takeIf { it.title.isEmpty() }?.nodes?.singleOrNull() as? PageNode.Tabs
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // Keep the native origin visible. Reserve the longer sync label even before syncing.
            val inline = with(LocalDensity.current) {
                val backAndOrigin = 48.dp + 13.sp.toDp() * 4 + 32.dp
                val account = if (onAccount == null) 0.dp else 15.sp.toDp() * 2 + 24.dp
                val refresh = if (onRefresh == null) 0.dp else 15.sp.toDp() * 3 + 24.dp
                maxWidth >= maxOf(backAndOrigin, account + refresh) * 2 + 22.sp.toDp() * entry.spec.name.length + 24.dp
            }
            val controls: @Composable RowScope.() -> Unit = {
                if (!inline) {
                    PluginOrigin(bundled, busy && page != null)
                    Spacer(Modifier.weight(1f))
                }
                if (onAccount != null) TopBarAction(accountLabel, !busy && !syncing, onClick = onAccount)
                if (onRefresh != null) TopBarAction(if (syncing) "同步中" else "同步", !busy && !syncing, syncing, onRefresh)
            }
            InkScaffold(
                title = entry.spec.name, onBack = onBack, actions = { if (inline) controls() },
                navigationBadge = if (inline) { { PluginOrigin(bundled, busy && page != null) } } else null,
            ) { insets ->
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f)) {
                        InkScrollPane(insets, Modifier.pageWidth(), header = {
                            Column {
                                if (!inline) BoxWithConstraints(Modifier.fillMaxWidth().padding(start = 16.dp)) {
                                    Row(
                                        Modifier.horizontalScroll(rememberScrollState()).widthIn(min = maxWidth),
                                        verticalAlignment = Alignment.CenterVertically,
                                        content = controls,
                                    )
                                }
                                if (tabs != null) PluginSelection(
                                    tabs, actions,
                                    Modifier.guardPagePresses(actions).padding(horizontal = 16.dp, vertical = 4.dp),
                                )
                            }
                        }) { padding ->
                            val listPadding = PaddingValues(
                                top = padding.calculateTopPadding() + if (tabs != null) 0.dp else 4.dp,
                                bottom = if (onExternal != null) 8.dp else padding.calculateBottomPadding() + 24.dp,
                            )
                            PluginBody(
                                page, tabs, actions, listPadding, busy, error, onRetry,
                                syncError.takeIf { onRefresh != null || onAccount != null },
                            )
                        }
                    }
                    if (onExternal != null) {
                        val direction = LocalLayoutDirection.current
                        Button(
                            onClick = onExternal,
                            modifier = Modifier.padding(
                                start = insets.calculateStartPadding(direction),
                                end = insets.calculateEndPadding(direction),
                                bottom = insets.calculateBottomPadding(),
                            ).pageWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(MiuixIcons.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                                Text(externalLabel.ifBlank { "打开应用" })
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PluginWorkspace(
    entry: Entry,
    page: NativePage,
    neighbours: PagerWindow,
    actions: PageActions,
    bundled: Boolean,
    simulated: Boolean,
    busy: Boolean,
    error: String?,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    onAccount: (() -> Unit)?,
    accountLabel: String,
) {
    val nodes = remember(page.sections) { page.sections.flatMap { it.nodes } }
    val body = remember(page.sections, page.actions) {
        page.sections.mapNotNull { section ->
            val items = section.nodes.filterNot { it.id in page.actions }
            if (items.isEmpty()) null else section.copy(nodes = items)
        }
    }
    val controls = remember(body) { body.flatMap { it.nodes }.filterNot { it is PageNode.Text } }
    val calendar = controls.singleOrNull() as? PageNode.Calendar
    val table = remember(page) { page.timetable() }
    var refreshing by remember { mutableStateOf(false) }
    LaunchedEffect(busy) { if (!busy) refreshing = false }
    InkScaffold(
        title = if (bundled) page.title.ifEmpty { entry.spec.name } else entry.spec.name,
        onBack = onBack,
        navigationBadge = when {
            !bundled -> { { PluginOrigin(false, busy) } }
            simulated -> { { PluginOrigin(true, busy, simulated = true) } }
            else -> null
        },
        actions = {
            Row(Modifier.guardPagePresses(actions), verticalAlignment = Alignment.CenterVertically) {
                for (id in page.actions) key(id) {
                    val node = nodes.first { it.id == id }
                    val action = actions.bind(node)
                    when (node) {
                        is PageNode.Menu -> PluginMenu(node, action)
                        is PageNode.Button -> if (node.label == "刷新") {
                            RefreshAction(busy && refreshing, enabled = action != null && node.enabled) {
                                refreshing = true
                                action?.invoke("")
                            }
                        } else TopBarAction(node.label, enabled = action != null && node.enabled) { action?.invoke("") }
                        else -> Unit
                    }
                }
                if (!page.back && page.actions.isEmpty() && onAccount != null) {
                    TopBarAction(accountLabel, !busy, onClick = onAccount)
                }
            }
        },
    ) { insets ->
        if (calendar != null || table != null) {
            val messages = nodes.filterIsInstance<PageNode.Text>()
            val loading = table != null && refreshing && busy
            val feedback: @Composable () -> Unit = {
                if (loading || error != null || messages.isNotEmpty()) Column(
                    Modifier.fillMaxWidth().heightIn(max = 112.dp).verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                ) {
                    if (error != null) Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(error, modifier = Modifier.weight(1f), style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.error)
                        TopBarAction("重试", !busy, onClick = onRetry)
                    }
                    if (loading) Text(
                        "正在刷新…", style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(vertical = 2.dp).busyShine(true),
                    ) else for (message in messages) Text(
                        listOf(message.label, message.hint).filter(String::isNotEmpty).joinToString(" · "),
                        style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(vertical = 2.dp),
                    )
                }
            }
            val base = Modifier.fillMaxSize().guardPagePresses(actions)
            if (table != null) {
                TimetableGrid(table.grid, table.pager, neighbours, actions.bind(table.grid), actions.bind(table.pager),
                    base.padding(insets), feedback)
            } else if (calendar != null) {
                val hasFeedback = error != null || messages.isNotEmpty()
                val padding = if (hasFeedback) PaddingValues(bottom = insets.calculateBottomPadding()) else insets
                Column(base.padding(top = if (hasFeedback) insets.calculateTopPadding() else 0.dp)) {
                    feedback()
                    Box(Modifier.fillMaxWidth().weight(1f)) {
                        DateCalendar(calendar, actions.bind(calendar), padding)
                    }
                }
            }
        } else {
            val tabs = body.firstOrNull()?.takeIf { it.title.isEmpty() }?.nodes?.singleOrNull() as? PageNode.Tabs
            InkScrollPane(insets, Modifier.pageWidth(), header = {
                if (tabs != null) PluginSelection(
                    tabs, actions,
                    Modifier.guardPagePresses(actions).padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }) { padding ->
                PluginBody(page.copy(sections = body), tabs, actions, padding, busy, error, onRetry, null)
            }
        }
    }
}

@Composable
private fun PluginMenu(menu: PageNode.Menu, action: ((String) -> Unit)?) = key(menu) {
    var expanded by remember { mutableStateOf(false) }
    var height by remember { mutableIntStateOf(0) }
    val angle by animateFloatAsState(if (expanded) -90f else 90f, label = "Menu angle")
    val colors = MiuixTheme.colorScheme
    Box(Modifier.onSizeChanged { height = it.height }) {
        Row(
            Modifier.clickable(enabled = action != null && menu.enabled, role = Role.DropdownList) { expanded = true }
                .semantics { stateDescription = if (expanded) "已展开" else "已收起" }
                .heightIn(min = 48.dp).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(menu.label, modifier = Modifier.widthIn(max = 94.dp), color = colors.primary,
                style = MiuixTheme.textStyles.footnote1, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(MiuixIcons.Basic.ArrowRight, null, Modifier.size(14.dp).rotate(angle), tint = colors.primary)
        }
        TopBarMenu(expanded && action != null, height, onDismiss = { expanded = false }) {
            Card(modifier = Modifier.width(248.dp), insideMargin = PaddingValues(4.dp)) {
                LazyColumn(Modifier.heightIn(max = 280.dp).selectableGroup(), state = rememberLazyListState(menu.selected)) {
                    items(menu.options.size) { index ->
                        val checked = index == menu.selected
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                .background(if (checked) colors.primary.copy(alpha = .1f) else Color.Transparent)
                                .selectable(checked, role = Role.RadioButton) {
                                    expanded = false
                                    if (!checked) action?.invoke(index.toString())
                                }
                                .heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(menu.options[index], modifier = Modifier.weight(1f), style = MiuixTheme.textStyles.body2,
                                color = if (checked) colors.primary else colors.onSurface)
                            if (checked) Text("✓", color = colors.primary, modifier = Modifier.padding(start = 6.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PluginBody(
    page: NativePage?,
    tabs: PageNode.Tabs?,
    actions: PageActions,
    padding: PaddingValues,
    busy: Boolean,
    error: String?,
    onRetry: () -> Unit,
    syncError: String?,
) {
    val list: @Composable (List<PageSection>, LazyListState, Boolean) -> Unit = { sections, scroll, active ->
        val controls = rememberPluginControls(sections)
        val firstSection = sections.firstOrNull()?.id
        var anchor by remember { mutableStateOf(firstSection) }
        LaunchedEffect(firstSection) {
            // Navigation can replace all content, with no records to trigger pagination.
            if (active && anchor != null && firstSection != anchor) scroll.scrollToItem(0)
            anchor = firstSection
        }
        // Pagination can keep the same buttons at the bottom. Do not anchor a new batch to them.
        val records = remember(sections) {
            buildSet {
                for (section in sections) for (node in section.nodes) if (node is PageNode.Record) add(node.id)
            }
        }
        var previous by remember { mutableStateOf(records) }
        LaunchedEffect(records) {
            val reset = previous.isNotEmpty() && records.none { it in previous }
            previous = records
            if (active && reset) scroll.scrollToItem(0)
        }
        // A returned validation error may be above the form, even on a second identical submit.
        LaunchedEffect(busy, sections) {
            if (active && !busy && controls.drafts.isNotEmpty() && sections.any { section ->
                    section.nodes.any { it is PageNode.Record && it.tone == "urgent" }
                }) scroll.scrollToItem(0)
        }
        // Let even a long error scroll away on short screens. Make a new failure visible immediately.
        LaunchedEffect(error, syncError) {
            if (active && (error != null || syncError != null)) scroll.scrollToItem(0)
        }
        LazyColumn(
            // A first-load failure has no frame. Keep its native retry button tappable.
            modifier = Modifier.fillMaxSize().pageInteraction(active)
                .then(if (controls.drafts.isNotEmpty()) Modifier.imePadding() else Modifier)
                .then(if (page != null) Modifier.guardPagePresses(actions) else Modifier),
            state = scroll,
            contentPadding = padding,
        ) {
            if (syncError != null) item { Hint(syncError) }
            if (error != null) item {
                AppCard(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    insideMargin = PaddingValues(0.dp),
                ) {
                    SettingsRow(
                        title = if (page == null) "插件页面未能打开" else "更新未完成",
                        subtitle = error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        trailing = if (controls.drafts.isEmpty()) {
                            { TopBarAction("重试", enabled = !busy, onClick = onRetry) }
                        } else null,
                    )
                }
            }
            if (page == null && busy) item { LoadingHint("正在打开插件…", Modifier.padding(24.dp)) }
            if (tabs != null && tabs.hint.isNotEmpty()) item { Hint(tabs.hint) }
            items(sections, key = { it.id }) { section ->
                PluginSection(section, actions, controls, Modifier.animateItem(fadeOutSpec = null))
            }
        }
    }
    if (tabs == null || page == null) {
        list(page?.sections.orEmpty(), rememberLazyListState(), true)
    } else key(tabs.id, tabs.options) {
        // Keep independent anchors across tab switches. A patch within the same tab updates in place.
        val scrolls = List(tabs.options.size) { rememberLazyListState() }
        AnimatedContent(
            targetState = tabs.selected to page.sections.drop(1),
            contentKey = { it.first },
            transitionSpec = { slideBetweenTabs(targetState.first > initialState.first) },
            label = "Plugin tab",
        ) { (selected, sections) ->
            list(sections, scrolls[selected], selected == tabs.selected)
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
private fun PluginOrigin(bundled: Boolean, busy: Boolean, simulated: Boolean = false) {
    var shine by remember { mutableStateOf(false) }
    LaunchedEffect(busy) {
        if (busy) delay(160)
        shine = busy
    }
    val accent = MiuixTheme.colorScheme.primary
    Text(
        text = if (simulated) "模拟" else if (bundled) "内置插件" else "本地插件",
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
private fun PluginSection(section: PageSection, actions: PageActions, controls: PluginControls, modifier: Modifier) {
    val link = section.nodes.first() as? PageNode.Button
    val toggle = section.nodes.getOrNull(1) as? PageNode.Toggle
    if (link != null && toggle != null && section.nodes.size == 2) {
        val open = actions.bind(link)
        val change = actions.bind(toggle)
        val row: @Composable ColumnScope.() -> Unit = {
            SettingsRow(link.label, subtitle = link.hint, onClick = if (link.enabled && open != null) ({ open("") }) else null,
                trailing = {
                    Switch(toggle.checked, enabled = toggle.enabled && change != null,
                        onCheckedChange = { change?.invoke(if (it) "1" else "0") },
                        modifier = Modifier.semantics { contentDescription = toggle.label })
                })
        }
        if (section.title.isNotEmpty()) SettingsSection(section.title, modifier, row)
        else AppCard(modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 12.dp),
            insideMargin = PaddingValues(vertical = 2.dp), content = row)
        return
    }
    val switch = section.nodes.singleOrNull() as? PageNode.Tabs
    if (switch != null && section.title.isEmpty()) {
        Column(modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 12.dp)) {
            PluginSelection(switch, actions)
            if (switch.hint.isNotEmpty()) Hint(switch.hint)
        }
        return
    }
    val nodes: @Composable ColumnScope.() -> Unit = {
        Column(Modifier.fillMaxWidth().animateContentSize(tween(180))) {
            section.nodes.forEachIndexed { index, node ->
                key(node.id) {
                    if (node is PageNode.Text && node.hint.isEmpty() &&
                        section.nodes.getOrNull(index - 1) is PageNode.Metrics
                    ) {
                        // A short caption directly under a metrics group needs no separate settings row.
                        Text(node.label, style = MiuixTheme.textStyles.footnote2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 10.dp))
                    } else {
                        if (index != 0) SettingsRowDivider()
                        PluginRow(node, actions, controls)
                    }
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
private fun PluginRow(node: PageNode, actions: PageActions, controls: PluginControls) {
    when (node) {
        is PageNode.Calendar -> Box(Modifier.fillMaxWidth().height(440.dp)) {
            DateCalendar(node, actions.bind(node), PaddingValues(0.dp))
        }
        is PageNode.Menu -> PluginMenu(node, actions.bind(node))
        is PageNode.Pager -> PluginPager(node, actions.bind(node))
        is PageNode.Grid -> PluginGrid(node, actions.bind(node), controls.pager, controls.pager?.let(actions::bind))
        is PageNode.Form -> PluginForm(node, controls.drafts.getValue(node), actions.bind(node))
        is PageNode.Text -> SettingsRow(node.label, subtitle = node.hint)
        is PageNode.Record -> PluginRecord(node)
        is PageNode.Metrics -> PluginMetrics(node)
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
        is PageNode.Selection -> {
            if (node is PageNode.Choice) SettingsRow(node.label, subtitle = node.hint)
            PluginSelection(
                node, actions, Modifier.padding(horizontal = 16.dp)
                    .padding(top = if (node is PageNode.Tabs) 10.dp else 0.dp, bottom = 12.dp),
            )
            if (node is PageNode.Tabs && node.hint.isNotEmpty()) Hint(node.hint)
        }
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PluginRecord(node: PageNode.Record) {
    val colors = MiuixTheme.colorScheme
    val urgent = node.tone == "urgent"
    val accent = if (urgent) colors.error else colors.primary
    val caption = MiuixTheme.textStyles.footnote2
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)
            .semantics(mergeDescendants = true) { if (urgent) stateDescription = "紧急" },
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(node.label, style = MiuixTheme.textStyles.title4, color = colors.onSurface)
        if (node.hint.isNotEmpty()) Text(node.hint, style = caption, color = colors.onSurfaceVariantSummary)
        if (node.detail.isNotEmpty() || node.badge.isNotEmpty()) {
            FlowRow(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                if (node.detail.isNotEmpty()) Text(
                    node.detail, style = caption, color = if (urgent) accent else colors.onSurfaceVariantSummary,
                )
                if (node.badge.isNotEmpty()) AnimatedReading(node.badge) {
                    Text(
                        it, style = caption, color = accent, fontWeight = FontWeight.Medium,
                        modifier = Modifier.background(accent.copy(alpha = 0.10f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun PluginMetrics(node: PageNode.Metrics) {
    val colors = MiuixTheme.colorScheme
    val caption = MiuixTheme.textStyles.footnote2
    val reading = MiuixTheme.textStyles.title2
    val measurer = rememberTextMeasurer()
    val sizes = remember(node, measurer, caption, reading) {
        node.labels.indices.map {
            measurer.measure(node.labels[it], caption).size.width to measurer.measure(node.values[it], reading).size.width
        }
    }
    BoxWithConstraints(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)
            .semantics { contentDescription = node.label },
    ) {
        val gap = 12.dp
        val count = node.labels.size
        val available = (maxWidth - gap * (count - 1)) / count
        val horizontal = with(LocalDensity.current) { sizes.maxOf { it.first + it.second }.toDp() + 10.dp }
        val vertical = with(LocalDensity.current) { sizes.maxOf { maxOf(it.first, it.second) }.toDp() }
        val stacked = available < vertical
        val cell: @Composable (Int, Modifier) -> Unit = { index, modifier ->
            val label: @Composable () -> Unit = {
                Text(node.labels[index], style = caption, color = colors.onSurfaceVariantSummary)
            }
            val content = modifier.semantics(mergeDescendants = true) {}
            if (horizontal <= if (stacked) maxWidth else available) {
                Row(content, horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    label()
                    MetricText(node.values[index], reading)
                }
            } else Column(content, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                label()
                MetricText(node.values[index], reading)
            }
        }
        if (stacked) Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            for (index in node.labels.indices) cell(index, Modifier.fillMaxWidth())
        } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
            for (index in node.labels.indices) cell(index, Modifier.weight(1f))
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
private fun PluginSelection(node: PageNode.Selection, actions: PageActions, modifier: Modifier = Modifier) {
    val colors = MiuixTheme.colorScheme
    val thumb = colors.primary.copy(alpha = 0.14f)
    val tabs = node is PageNode.Tabs
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val count = node.options.size
        val cell = (maxWidth - 8.dp) / count
        // Keep tabs in a single scrollable strip. Ordinary choices may stack on a narrow screen.
        val glyph = with(LocalDensity.current) { 15.sp.toDp() }
        val stacked = !tabs && cell < maxOf(48.dp, glyph * node.options.maxOf { it.length } + 16.dp)
        val track = if (tabs) {
            val scroll = rememberScrollState()
            LaunchedEffect(node.selected, count, scroll.maxValue, scroll.viewportSize) {
                val extent = scroll.maxValue
                if (extent in 1 until Int.MAX_VALUE) {
                    val center = (extent + scroll.viewportSize) * ((node.selected + 0.5f) / count)
                    scroll.animateScrollTo((center - scroll.viewportSize / 2f).roundToInt().coerceIn(0, extent))
                }
            }
            Modifier.semantics { contentDescription = node.label }.horizontalScroll(scroll)
                .widthIn(min = maxWidth).width(IntrinsicSize.Max)
        } else Modifier.fillMaxWidth()
        val group = track.selectableGroup().cardControlSurface().padding(4.dp)
        val action = if (node.enabled) actions.bind(node) else null
        val option: @Composable (Int, Modifier) -> Unit = { index, modifier ->
            val selected = index == node.selected
            Box(
                modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .selectable(selected, enabled = action != null, role = if (tabs) Role.Tab else Role.RadioButton) {
                        if (!selected) action?.invoke(index.toString())
                    }
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    node.options[index],
                    textAlign = TextAlign.Center,
                    style = if (tabs) MiuixTheme.textStyles.body1 else MiuixTheme.textStyles.footnote1,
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
