package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.automation.ReminderKind
import com.sh1roko.sdjupocket.automation.sourceModule
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.modules.ModuleStore
import com.sh1roko.sdjupocket.ui.component.ActionDialog
import com.sh1roko.sdjupocket.ui.component.AnimatedDetailPage
import com.sh1roko.sdjupocket.ui.component.FeatureIcon
import com.sh1roko.sdjupocket.ui.component.InkScaffold
import com.sh1roko.sdjupocket.ui.component.InkScrollPane
import com.sh1roko.sdjupocket.ui.component.SegmentedTextSwitch
import com.sh1roko.sdjupocket.ui.component.SettingNavRow
import com.sh1roko.sdjupocket.ui.component.SettingSwitchRow
import com.sh1roko.sdjupocket.ui.component.SettingValueRow
import com.sh1roko.sdjupocket.ui.component.SettingsReveal
import com.sh1roko.sdjupocket.ui.component.SettingsRow
import com.sh1roko.sdjupocket.ui.component.SettingsRowDivider
import com.sh1roko.sdjupocket.ui.component.SettingsSection
import com.sh1roko.sdjupocket.ui.component.SubPageScaffold
import com.sh1roko.sdjupocket.ui.component.pageInteraction
import com.sh1roko.sdjupocket.ui.component.pageWidth
import com.sh1roko.sdjupocket.ui.component.slideBetweenTabs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal val managedModules = Builtin.entries.filterNot { it == Builtin.Host }

private enum class ComponentFilter(val title: String) {
    All("全部"), Active("已启用"), Disabled("手动停用"), Blocked("等待依赖"),
}

private fun ModuleSnapshot.statusOf(module: Builtin) = when {
    !supported(module) -> ComponentFilter.Blocked
    enabled(module) -> ComponentFilter.Active
    module.id in disabled -> ComponentFilter.Disabled
    else -> ComponentFilter.Blocked
}

internal fun ModuleSnapshot.componentStatus(module: Builtin): String =
    if (supported(module)) statusOf(module).title else "本校未提供"

private fun Builtin.business() = when (this) {
    Builtin.Host -> "基础功能"
    Builtin.Clock -> "概览"
    Builtin.Notice, Builtin.Academic -> "学校事务"
    Builtin.ScheduleData, Builtin.ScheduleView -> "课表"
    Builtin.Study, Builtin.StudyView -> "学习通"
    Builtin.Electricity, Builtin.ElectricityView -> "宿舍用电"
    Builtin.Card, Builtin.CardView, Builtin.Payment -> "校园卡与达达码"
    Builtin.Station, Builtin.StationView -> "菜鸟驿站"
    Builtin.Map, Builtin.MapView, Builtin.MapLocation -> "校园地图"
    Builtin.Seats, Builtin.SeatsView, Builtin.SeatBooking -> "座位预约"
}

private fun Builtin.roleTitle() = when (this) {
    Builtin.Host -> "应用基础"
    Builtin.Clock -> "概览卡片"
    Builtin.Notice, Builtin.Academic -> "服务与页面"
    Builtin.ScheduleData, Builtin.Study, Builtin.Electricity, Builtin.Card,
    Builtin.Station, Builtin.Map, Builtin.Seats -> "数据服务"
    Builtin.ScheduleView, Builtin.StudyView, Builtin.ElectricityView, Builtin.CardView,
    Builtin.StationView, Builtin.MapView, Builtin.SeatsView -> "页面入口"
    Builtin.Payment, Builtin.MapLocation, Builtin.SeatBooking -> "可选操作"
}

@Composable
internal fun ModuleScreen(onBack: () -> Unit, active: Boolean) {
    val store = ModuleStore.get(LocalContext.current)
    val snapshot by store.state.collectAsState()
    var selection by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = managedModules.firstOrNull { it.id == selection }
    val backToList = { selection = null }
    AnimatedDetailPage(
        target = selected,
        isDetail = { it != null },
        label = "module settings",
        active = active,
        retainBase = true,
        previousPage = { null },
        onBack = backToList,
    ) { module ->
        if (module == null) {
            ComponentList(snapshot, active && selected == null, onBack) { selection = it.id }
        } else {
            ModuleDetail(module, snapshot, store, active && module == selected, backToList)
        }
    }
}

@Composable
private fun ComponentList(
    snapshot: ModuleSnapshot,
    active: Boolean,
    onBack: () -> Unit,
    onOpen: (Builtin) -> Unit,
) {
    var filter by rememberSaveable { mutableStateOf(ComponentFilter.All) }
    val byStatus = remember(snapshot) { managedModules.groupBy(snapshot::statusOf) }
    val limited = remember(snapshot) { managedModules.any { !snapshot.supported(it) } }
    val schoolName = remember(snapshot) { ServiceLocator.schoolCalendar.schoolName }
    // Keep four segments even on narrow phones. A blocked row explains its own cause.
    fun label(option: ComponentFilter) = if (limited && option == ComponentFilter.Blocked) "暂不可用" else option.title
    InkScaffold("内置组件", onBack) { insets ->
        InkScrollPane(insets, Modifier.pageWidth(), header = {
            SegmentedTextSwitch(
                options = ComponentFilter.entries.map { label(it) },
                selectedIndex = filter.ordinal,
                onSelect = { filter = ComponentFilter.entries[it] },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                equalWidth = true,
                enabled = active,
            )
        }) { padding ->
            AnimatedContent(
                targetState = filter,
                modifier = Modifier.fillMaxSize().clipToBounds(),
                transitionSpec = { slideBetweenTabs(targetState.ordinal > initialState.ordinal) },
                label = "component filter",
            ) { page ->
                val groups = remember(snapshot, page) {
                    val visible = if (page == ComponentFilter.All) managedModules else byStatus[page].orEmpty()
                    visible.groupBy { it.business() }.toList()
                }
                LazyColumn(
                    modifier = Modifier.fillMaxSize().pageInteraction(active && page == filter),
                    contentPadding = PaddingValues(
                        top = padding.calculateTopPadding(),
                        bottom = padding.calculateBottomPadding() + 24.dp,
                    ),
                ) {
                    item(key = "summary") {
                        val guidance = when (page) {
                            ComponentFilter.All -> "当前学校为$schoolName。开关对本机所有账号生效，停用会保留数据和布局。"
                            ComponentFilter.Active -> "只想隐藏页面时，可单独停用页面入口，保留数据服务。"
                            ComponentFilter.Disabled -> if (groups.isEmpty()) "没有手动停用的组件。"
                                else "点开组件即可重新启用。只恢复依赖项不会打开手动停用的组件。"
                            ComponentFilter.Blocked -> when {
                                limited -> "本校未提供的服务会保留设置。等待依赖的组件可点开查看所需服务。"
                                groups.isEmpty() -> "没有因依赖而暂停的组件。"
                                else -> "恢复依赖后这些组件会自动启用。也可直接点开组件，一并启用所需的依赖。"
                            }
                        }
                        Text(
                            ComponentFilter.entries.drop(1).joinToString(" · ") {
                                "${label(it)} ${byStatus[it].orEmpty().size}"
                            } + "\n" + guidance,
                            style = MiuixTheme.textStyles.footnote2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.padding(horizontal = 28.dp, vertical = 8.dp),
                        )
                    }
                    items(groups, key = { it.first }) { (business, components) ->
                        SettingsSection(business, Modifier.animateItem()) {
                            components.forEachIndexed { index, item ->
                                if (index > 0) SettingsRowDivider(startInset = 64.dp)
                                val summary = when {
                                    !snapshot.supported(item) -> "已保留原有设置"
                                    snapshot.statusOf(item) == ComponentFilter.Blocked ->
                                        "需要启用" + snapshot.blockers(item).joinToString("、") { "“${it.title}”" }
                                    else -> item.displaySummary()
                                }
                                SettingNavRow(
                                    item.title,
                                    subtitle = "${item.roleTitle()} · $summary",
                                    value = snapshot.componentStatus(item),
                                    leading = { FeatureIcon(item.icon()) },
                                ) { onOpen(item) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModuleDetail(
    module: Builtin,
    snapshot: ModuleSnapshot,
    store: ModuleStore,
    active: Boolean,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val supported = snapshot.supported(module)
    val enabled = snapshot.enabled(module)
    val blockers = snapshot.blockers(module)
    val dependents = remember(module) { managedModules.filter { module in it.requires } }
    // The direct graph and the actual change differ for chains and manually disabled children.
    val affected = remember(module, snapshot) { if (supported) snapshot.affected(module, !enabled) else emptyList() }
    // Keep an immutable preview. A second window may change a dependency while it is open.
    var preview by remember(module, snapshot) { mutableStateOf<ModuleSnapshot?>(null) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    fun applyChange(expected: ModuleSnapshot, target: Boolean) {
        if (!active || saving || !supported) return
        error = null
        saving = true
        scope.launch {
            try {
                if (!store.setEnabled(module, target, expected)) {
                    error = if (store.current !== expected) "组件状态已有变化，请核对后重试。"
                    else "设置未保存，请检查可用空间后重试。"
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = "暂时无法更新组件，请核对当前状态后重试。"
            } finally {
                saving = false
            }
        }
    }
    if (active) preview?.let { expected ->
        val target = !expected.enabled(module)
        val action = if (target) "启用" else "停用"
        ActionDialog(
            title = "$action“${module.title}”？",
            message = expected.previewMessage(module, target),
            action = action,
            enabled = !saving,
            onDismiss = { preview = null },
        ) {
            preview = null
            applyChange(expected, target)
        }
    }
    SubPageScaffold(module.title, onBack) {
        SettingsSection("${module.business()} · ${module.roleTitle()} · ${snapshot.componentStatus(module)}") {
            if (!supported) {
                SettingsRow(
                    title = "当前学校暂未提供此服务",
                    subtitle = "已保留组件设置和布局。切换到支持此服务的学校后，将沿用原有设置。",
                )
                return@SettingsSection
            }
            SettingSwitchRow(
                title = if (saving) "正在更新…" else "启用组件",
                checked = enabled,
                subtitle = module.displaySummary(),
                enabled = active && !saving,
                onCheckedChange = { target ->
                    if (!target || affected.isNotEmpty()) preview = snapshot
                    else applyChange(snapshot, target = true)
                },
            )
            SettingsReveal(error != null) {
                Text(
                    error.orEmpty(), color = MiuixTheme.colorScheme.error, style = MiuixTheme.textStyles.footnote1,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                )
            }
            SettingsRowDivider()
            SettingValueRow("生效范围", "本机所有账号")
        }
        if (supported) SettingsSection(if (enabled) "停用影响" else "启用影响") {
            val effect = when {
                affected.isEmpty() -> "其他组件状态不变"
                enabled -> "以下组件将一同暂停"
                else -> "以下组件将一同启用"
            }
            val guidance = when {
                enabled && affected.isNotEmpty() -> "重新启用时会自动恢复这些组件，手动停用的组件保持关闭。"
                enabled -> "保留本地数据和布局，可随时重新启用。"
                blockers.isNotEmpty() -> "打开开关后可一并启用所需的依赖，沿用原有设置。"
                else -> "恢复后将沿用原有设置。"
            }
            SettingsRow(
                title = effect,
                subtitle = if (affected.isEmpty()) guidance
                else affected.joinToString("、") { it.title } + "\n" + guidance,
            )
        }
        if (module.requires.isNotEmpty() || dependents.isNotEmpty()) {
            SettingsSection("依赖关系") {
                fun describe(items: List<Builtin>) = items.joinToString("\n") {
                    "${it.title} · ${snapshot.componentStatus(it)}"
                }
                if (module.requires.isNotEmpty()) {
                    SettingsRow(title = "需要的组件", subtitle = describe(module.requires))
                }
                if (dependents.isNotEmpty()) {
                    if (module.requires.isNotEmpty()) SettingsRowDivider()
                    SettingsRow(title = "依赖此组件", subtitle = describe(dependents))
                }
            }
        }
        val entries = remember(module) {
            listOf(
                "页面" to module.pages.map { it.title },
                "概览卡片" to module.cards.map { it.title },
                "桌面小组件" to module.widgets,
                "设置" to module.settings.map { it.title },
                "快捷操作" to module.actions.map { it.title },
                "后台任务" to module.tasks.map { it.title },
                "本地提醒" to ReminderKind.entries.filter { it.sourceModule == module }.map { it.title },
                "提供的服务" to module.services.map { it.title },
            ).filter { it.second.isNotEmpty() }
        }
        if (entries.isNotEmpty()) {
            SettingsSection("关联功能") {
                entries.forEachIndexed { index, (label, items) ->
                    if (index > 0) SettingsRowDivider()
                    SettingsRow(title = label, subtitle = items.joinToString("、"))
                }
            }
        }
    }
}

internal fun ModuleSnapshot.previewMessage(module: Builtin, enable: Boolean): String {
    val others = affected(module, enable)
    val changed = listOf(module) + others
    return buildList {
        if (others.isNotEmpty()) {
            val action = if (enable) "同时启用" else "同时暂停"
            add(action + others.joinToString("、") { "“${it.title}”" } + "。")
        }
        val entries = changed.flatMap { it.pages + it.cards + it.actions + it.settings }.map { it.title }.distinct()
        if (entries.isNotEmpty()) {
            add((if (enable) "恢复入口、卡片和设置" else "隐藏入口、卡片和设置") + "\n" + entries.joinToString("、"))
        }
        val widgets = changed.flatMap { it.widgets }.distinct()
        if (widgets.isNotEmpty()) {
            add((if (enable) "恢复桌面小组件内容" else "暂停显示桌面小组件内容") + "\n" + widgets.joinToString("、"))
        }
        val tasks = changed.flatMap { it.tasks }.map { it.title }.distinct()
        if (tasks.isNotEmpty()) {
            add((if (enable) "恢复后台任务" else "暂停后台任务") + "\n" + tasks.joinToString("、"))
        }
        val reminders = ReminderKind.entries.filter { it.sourceModule in changed }
        if (reminders.isNotEmpty()) {
            val effect = if (enable) "按原有规则恢复本地提醒" else "暂停相关本地提醒"
            add(effect + "\n" + reminders.joinToString("、") { it.title })
        } else if (!enable && module == Builtin.ScheduleView) {
            add("上课提醒仍按原有规则运行。点按通知可前往内置组件。")
        } else if (!enable && module == Builtin.StudyView) {
            add("作业卡片和截止提醒仍按原有设置运行。点按通知可前往内置组件。")
        } else if (!enable && module == Builtin.ElectricityView) {
            add("概览电量、桌面小组件、低电量提醒和后台续期仍按原有设置运行。要暂停这些功能，请停用宿舍用电数据。")
        } else if (!enable && module == Builtin.CardView) {
            add("概览余额和达达码仍按原有设置运行。要暂停查询和付款码，请停用校园卡数据。")
        } else if (!enable && module == Builtin.Payment) {
            add("停止显示付款码和接收付款提示。保留二维码样式，校园卡查询不受影响。")
        } else if (!enable && module == Builtin.MapLocation) {
            add("不再请求定位或显示位置和朝向。仍可切换校区、浏览离线地图。")
        } else if (!enable && module == Builtin.SeatBooking) {
            add("关闭应用内的学校表单，仍可查询场地、空位和预约记录。已提交的预约不会取消。")
        } else if (!enable && module in listOf(Builtin.SeatsView, Builtin.Seats)) {
            add("已提交的预约不会取消。")
        } else if (!enable && module == Builtin.StationView) {
            add("概览中的待取件数仍按原有设置更新。要暂停查询，请停用驿站数据。")
        }
        add(if (enable) "将沿用原有设置。" else "本机所有账号都会受影响。已有数据和布局将保留。")
    }.joinToString("\n\n")
}

@Composable
private fun Builtin.displaySummary(): String = if (this == Builtin.Notice) noticeSubtitle() else summary
