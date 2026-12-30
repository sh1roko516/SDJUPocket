package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.ui.semantics.clearAndSetSemantics
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.widget.FrameLayout
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.animation.animateContentSize
import com.sh1roko.sdjupocket.ui.component.SegmentedTextSwitch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.sh1roko.sdjupocket.data.local.SettingsStore
import com.sh1roko.sdjupocket.data.local.WidgetAppearance
import com.sh1roko.sdjupocket.data.model.ScheduleIndex
import com.sh1roko.sdjupocket.data.model.ScheduleRules
import com.sh1roko.sdjupocket.data.model.SchoolCalendar
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.ui.component.AnimatedDetailPage
import com.sh1roko.sdjupocket.ui.component.InkScaffold
import com.sh1roko.sdjupocket.ui.component.SettingSwitchRow
import com.sh1roko.sdjupocket.ui.component.SettingsRowDivider
import com.sh1roko.sdjupocket.ui.component.SettingsSection
import com.sh1roko.sdjupocket.widget.supportsWidgetMonet
import com.sh1roko.sdjupocket.ui.component.PageContent
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.widget.disabledMessage
import com.sh1roko.sdjupocket.widget.supportedWidgets
import com.sh1roko.sdjupocket.widget.WidgetAgenda
import com.sh1roko.sdjupocket.widget.WidgetData
import com.sh1roko.sdjupocket.widget.WidgetKind
import com.sh1roko.sdjupocket.widget.WidgetPower
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.time.LocalDate
import java.time.LocalTime

private const val MANUAL_ADD = "长按桌面空白处，在小组件中找到「口袋电机」并拖到桌面。"

@Composable
internal fun WidgetGalleryScreen(onBack: () -> Unit, active: Boolean) {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(AppWidgetManager::class.java) }
    val canPin = remember(manager) {
        try {
            manager?.isRequestPinAppWidgetSupported == true
        } catch (_: RuntimeException) {
            false
        }
    }
    val visit by ServiceLocator.schoolChanges.collectAsState()
    val modules by ServiceLocator.modules.state.collectAsState()
    val kinds = remember(modules) { modules.supportedWidgets() }
    if (kinds.isEmpty()) {
        InkScaffold(title = "桌面小组件", onBack = onBack) { insets ->
            PageContent(insets) {
                Text("本校暂未提供可用的小组件，已保留原有设置。", style = MiuixTheme.textStyles.body1)
            }
        }
        return
    }
    val sample = remember(visit) { previewData(ServiceLocator.schoolCalendar) }
    val add: (WidgetKind) -> Unit = add@{ kind ->
        if (!active || !visit.current() || kind.disabledMessage(ServiceLocator.modules.current) != null) return@add
        val requested = runCatching {
            manager?.requestPinAppWidget(ComponentName(context, kind.provider), null, null) == true
        }.getOrDefault(false)
        if (!requested) Toast.makeText(context, MANUAL_ADD, Toast.LENGTH_LONG).show()
    }
    val store = remember(context) { SettingsStore.get(context) }
    val settings by store.settings.collectAsState()
    val style = settings.widgets
    var configuring by rememberSaveable { mutableStateOf(false) }
    AnimatedDetailPage(
        target = configuring, isDetail = { it }, label = "widget settings",
        previousPage = { false }, active = active, onBack = { configuring = false },
    ) { detail ->
        InkScaffold(
            title = if (detail) "小组件设置" else "桌面小组件",
            onBack = { if (detail) configuring = false else onBack() },
            actions = {
                if (!detail) TopBarAction("设置") { configuring = true }
            },
        ) { insets ->
            PageContent(insets, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (detail) {
                    WidgetOptions(kinds, style, sample, store::setWidgetAppearance)
                    return@PageContent
                }
                Text(
                    when {
                        manager == null -> "当前系统不支持桌面小组件，仍可预览和调整外观。"
                        canPin -> "以下为示例。点击「添加」，在桌面确认放置。"
                        else -> MANUAL_ADD
                    },
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
                val pin = if (!canPin) null else add
                val compact = kinds.filter { it == WidgetKind.Next || it == WidgetKind.Power }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)) {
                    for (kind in compact) {
                        val size = if (compact.size == 1) Modifier.widthIn(max = 180.dp) else Modifier.weight(1f)
                        WidgetPreview(kind, sample, style, pin, size)
                    }
                }
                for (kind in kinds) if (kind !in compact) WidgetPreview(kind, sample, style, pin)
                Text(
                    "小组件显示本机缓存，点击可打开对应页面。开启应用锁后，桌面会隐藏具体内容。",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
    }
}

@Composable
private fun WidgetOptions(
    kinds: List<WidgetKind>, style: WidgetAppearance, sample: WidgetData, update: (WidgetAppearance) -> Unit,
) {
    var selectedKind by rememberSaveable { mutableStateOf(WidgetKind.Next) }
    val kind = selectedKind.takeIf { it in kinds } ?: kinds.first()
    val options = kind.options
    if (kinds.size > 1) SegmentedTextSwitch(
        options = kinds.map {
            when (it) {
                WidgetKind.Next -> "下节课"
                WidgetKind.Day -> "今日"
                WidgetKind.Week -> "本周"
                WidgetKind.Power -> "电量"
            }
        },
        selectedIndex = kinds.indexOf(kind),
        onSelect = { selectedKind = kinds[it] },
        modifier = Modifier.fillMaxWidth(),
        equalWidth = true,
    )
    Column(Modifier.fillMaxWidth().animateContentSize(tween(200)), horizontalAlignment = Alignment.CenterHorizontally) {
        Crossfade(kind, animationSpec = tween(180), label = "widget preview type") { selected ->
            val compact = selected == WidgetKind.Next || selected == WidgetKind.Power
            WidgetPreview(selected, sample, style, null, if (compact) Modifier.widthIn(max = 180.dp) else Modifier.fillMaxWidth())
        }
    }
    Text(
        "示例预览 · 修改即生效，同款小组件共用内容设置。",
        style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
    )
    Column(Modifier.animateContentSize(tween(180))) {
        key(kind) {
            SettingsSection(stringResource(kind.title)) {
                options.forEachIndexed { i, option ->
                    if (i > 0) SettingsRowDivider()
                    SettingSwitchRow(
                        title = option.title, checked = style[option],
                        onCheckedChange = { update(style.set(option, it)) },
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    TopBarAction("恢复本款默认内容", enabled = options.any { it in style.changes }) {
                        update(style.copy(changes = style.changes - options.toSet()))
                    }
                }
            }
        }
    }
    SettingsSection("所有小组件的外观") {
        SettingSwitchRow(
            title = "Monet 配色",
            subtitle = if (supportsWidgetMonet) {
                "背景、文字和图标跟随系统桌面壁纸的动态配色，独立于应用主题。"
            } else "需要 Android 12 或更高版本。",
            enabled = supportsWidgetMonet,
            checked = supportsWidgetMonet && style.monet,
            onCheckedChange = { update(style.copy(monet = it)) },
        )
        SettingsRowDivider()
        SettingSwitchRow(
            title = "显示标题图标",
            checked = style.showIcons,
            onCheckedChange = { update(style.copy(showIcons = it)) },
        )
    }
}

@Composable
private fun WidgetPreview(
    kind: WidgetKind,
    sample: WidgetData,
    style: WidgetAppearance,
    add: ((WidgetKind) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val height = if (kind == WidgetKind.Week) 296 else 144
    val label = stringResource(kind.title)
    Column(modifier) {
        key(kind, LocalConfiguration.current, sample) {
            Crossfade(
                targetState = style,
                modifier = Modifier.fillMaxWidth().height(height.dp).clearAndSetSemantics { contentDescription = label },
                animationSpec = tween(215),
                label = "widget appearance",
            ) { shown ->
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { context ->
                        kind.build(context, sample, height, shown, preview = true).apply(context, FrameLayout(context))
                    },
                )
            }
        }
        if (add != null) Row(
            Modifier.fillMaxWidth().height(48.dp).semantics(mergeDescendants = true) { contentDescription = label },
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(kind.cells, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            val modules by ServiceLocator.modules.state.collectAsState()
            val paused = kind.disabledMessage(modules) != null
            TopBarAction(if (paused) "模块已停用" else "添加", enabled = !paused) { add(kind) }
        }
    }
}

// Use the launcher's actual layout and rendering code, with a fixed, fictional teaching week.
private fun previewData(calendar: SchoolCalendar): WidgetData {
    val semester = calendar.suggested(calendar.current(LocalDate.now(calendar.zone)))
    val week = minOf(5, semester.teachingWeeks)
    val dates = semester.datesOf(week)
    val builder = ScheduleIndex.Builder(semester, calendar)
    fun lesson(day: Int, slot: Int, name: String, place: String = "") {
        val (start, end) = calendar.slots.getOrNull(slot - 1) ?: return
        builder.add(dates[day - 1].toString(), week, name, place, start, end)
    }
    lesson(1, 1, "大学英语")
    lesson(1, 4, "机械制图")
    lesson(2, 2, "大学物理")
    lesson(2, 3, "体育")
    lesson(3, 1, "程序设计", "机房 201")
    lesson(3, 2, "高等数学", "C 教学楼 203")
    lesson(3, 4, "大学英语", "B 教学楼 305")
    lesson(4, 1, "高等数学")
    if (calendar.slots.size > 1) lesson(4, calendar.slots.size, "创新实践")
    lesson(5, 2, "机械制图")
    lesson(5, 3, "大学物理")
    val start = LocalTime.parse((calendar.slots.getOrNull(1) ?: calendar.slots.first()).first)
    val now = dates[2].atTime(start).minusMinutes(10).coerceAtLeast(dates[2].atStartOfDay())
    return WidgetData(
        WidgetAgenda.from(builder.build(), ScheduleRules(emptyList(), semester, calendar), now),
        WidgetPower(86.54, now.toLocalDate().toString(), 4.26),
        roomConfigured = true,
    )
}
