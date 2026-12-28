package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.automation.ReminderKind
import com.sh1roko.sdjupocket.automation.sourceModule
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.modules.ModuleStore
import com.sh1roko.sdjupocket.ui.component.ActionDialog
import com.sh1roko.sdjupocket.ui.component.AnimatedDetailPage
import com.sh1roko.sdjupocket.ui.component.FeatureIcon
import com.sh1roko.sdjupocket.ui.component.SettingNavRow
import com.sh1roko.sdjupocket.ui.component.SettingSwitchRow
import com.sh1roko.sdjupocket.ui.component.SettingValueRow
import com.sh1roko.sdjupocket.ui.component.SettingsReveal
import com.sh1roko.sdjupocket.ui.component.SettingsRow
import com.sh1roko.sdjupocket.ui.component.SettingsRowDivider
import com.sh1roko.sdjupocket.ui.component.SettingsSection
import com.sh1roko.sdjupocket.ui.component.SubPageScaffold
import com.sh1roko.sdjupocket.ui.theme.ElectricityIcon
import com.sh1roko.sdjupocket.ui.theme.TabScheduleIcon
import com.sh1roko.sdjupocket.ui.theme.TabStudyIcon
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.BankCards
import top.yukonga.miuix.kmp.icon.extended.GridView
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.Location
import top.yukonga.miuix.kmp.icon.extended.Notes
import top.yukonga.miuix.kmp.icon.extended.Recent
import top.yukonga.miuix.kmp.icon.extended.Store
import top.yukonga.miuix.kmp.icon.extended.Tasks
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal val managedModules = Builtin.entries.filterNot { it == Builtin.Host }

private val Builtin.icon: ImageVector
    get() = when (this) {
        Builtin.Clock -> MiuixIcons.Recent
        Builtin.Notice -> MiuixIcons.Info
        Builtin.ScheduleData -> TabStudyIcon
        Builtin.ScheduleView -> TabScheduleIcon
        Builtin.Study -> MiuixIcons.Tasks
        Builtin.Academic -> MiuixIcons.Notes
        Builtin.Electricity -> ElectricityIcon
        Builtin.Card -> MiuixIcons.BankCards
        Builtin.Station -> MiuixIcons.Store
        Builtin.Map -> MiuixIcons.Location
        else -> MiuixIcons.GridView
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
            SubPageScaffold("模块管理", onBack) {
                SettingsSection("内置模块 · 已启用 ${managedModules.count { snapshot.enabled(it) }} / ${managedModules.size} 项") {
                    managedModules.forEachIndexed { index, item ->
                        if (index > 0) SettingsRowDivider(startInset = 64.dp)
                        SettingNavRow(
                            item.title,
                            subtitle = item.summary,
                            value = when {
                                snapshot.enabled(item) -> "已启用"
                                item.id in snapshot.disabled -> "已停用"
                                else -> "缺少依赖"
                            },
                            leading = { FeatureIcon(item.icon) },
                        ) { selection = item.id }
                    }
                }
                Text(
                    "设置对本机所有账号生效。停用模块会保留本地数据和布局，重新启用后即可恢复。",
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(horizontal = 28.dp, vertical = 12.dp),
                )
            }
        } else {
            ModuleDetail(module, snapshot, store, active && module == selected, backToList)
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
    val enabled = snapshot.enabled(module)
    val blockers = snapshot.blockers(module)
    // Keep an immutable preview. A second window may change a dependency while it is open.
    var preview by remember { mutableStateOf<ModuleSnapshot?>(null) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    fun applyChange(expected: ModuleSnapshot, target: Boolean) {
        if (!active || saving) return
        error = null
        saving = true
        scope.launch {
            try {
                if (!store.setEnabled(module, target, expected)) {
                    error = if (store.current !== expected) "模块状态已有变化，请核对后重试。"
                    else "设置未保存，请检查可用空间后重试。"
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = "暂时无法更新模块，请核对当前状态后重试。"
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
        SettingsSection("内置模块") {
            SettingSwitchRow(
                title = if (saving) "正在更新…" else "启用模块",
                checked = enabled,
                subtitle = if (blockers.isEmpty()) module.summary
                else "需要先启用" + blockers.joinToString("、") { "“${it.title}”" } + "。打开开关可一并启用。",
                enabled = active && !saving,
                onCheckedChange = { target ->
                    if (!target || snapshot.affected(module, target).isNotEmpty()) preview = snapshot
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
            SettingValueRow("来源", "口袋电机内置")
            SettingsRowDivider()
            SettingValueRow("依赖模块", module.requires.joinToString("、") { it.title }.ifEmpty { "无" })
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
            add("上课提醒仍按原有规则运行。点按通知可前往模块管理。")
        }
        add(if (enable) "将沿用原有设置。" else "本机所有账号都会受影响。已有数据和布局将保留。")
    }.joinToString("\n\n")
}
