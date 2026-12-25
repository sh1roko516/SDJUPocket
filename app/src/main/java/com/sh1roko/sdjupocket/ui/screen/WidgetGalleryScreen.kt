package com.sh1roko.sdjupocket.ui.screen

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.widget.FrameLayout
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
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
import com.sh1roko.sdjupocket.data.model.ScheduleEntry
import com.sh1roko.sdjupocket.data.model.ScheduleIndex
import com.sh1roko.sdjupocket.data.model.ScheduleRules
import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.ui.component.InkScaffold
import com.sh1roko.sdjupocket.ui.component.PageContent
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.widget.WidgetAgenda
import com.sh1roko.sdjupocket.widget.WidgetData
import com.sh1roko.sdjupocket.widget.WidgetKind
import com.sh1roko.sdjupocket.widget.WidgetPower
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.time.LocalDateTime

private const val MANUAL_ADD = "长按桌面空白处，在小组件中找到「口袋电机」并拖到桌面。"

@Composable
internal fun WidgetGalleryScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val manager = remember(context) { AppWidgetManager.getInstance(context) }
    val canPin = remember(manager) { manager.isRequestPinAppWidgetSupported }
    val sample = remember { previewData() }
    val add: (WidgetKind) -> Unit = { kind ->
        val requested = runCatching {
            manager.requestPinAppWidget(ComponentName(context, kind.provider), null, null)
        }.getOrDefault(false)
        if (!requested) Toast.makeText(context, MANUAL_ADD, Toast.LENGTH_LONG).show()
    }
    InkScaffold(title = "桌面小组件", onBack = onBack) { insets ->
        PageContent(insets, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                if (canPin) "以下为示例。点击「添加」，在桌面确认放置。" else MANUAL_ADD,
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for (kind in listOf(WidgetKind.Next, WidgetKind.Power)) {
                    WidgetPreview(kind, sample, canPin, add, Modifier.weight(1f))
                }
            }
            WidgetPreview(WidgetKind.Day, sample, canPin, add)
            WidgetPreview(WidgetKind.Week, sample, canPin, add)
            Text(
                "小组件显示本机缓存，点击可打开对应页面。开启应用锁后，桌面会隐藏具体内容。",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}

@Composable
private fun WidgetPreview(
    kind: WidgetKind,
    sample: WidgetData,
    canPin: Boolean,
    add: (WidgetKind) -> Unit,
    modifier: Modifier = Modifier,
) {
    val height = if (kind == WidgetKind.Week) 296 else 144
    val label = stringResource(kind.title)
    Column(modifier) {
        key(kind, LocalConfiguration.current.uiMode) {
            AndroidView(
                modifier = Modifier.fillMaxWidth().height(height.dp).semantics { contentDescription = label },
                factory = { context ->
                    kind.build(context, sample, height, preview = true).apply(context, FrameLayout(context))
                },
            )
        }
        Row(
            Modifier.fillMaxWidth().height(48.dp).semantics(mergeDescendants = true) { contentDescription = label },
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(kind.cells, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            if (canPin) TopBarAction("添加") { add(kind) }
        }
    }
}

// Use the launcher's actual layout and rendering code, with a fixed, fictional teaching week.
private fun previewData(): WidgetData {
    val semester = Semester.Legacy
    val dates = semester.datesOf(5)
    val builder = ScheduleIndex.Builder(semester)
    fun lesson(day: Int, slot: Int, name: String, place: String = "") {
        val (start, end) = ScheduleEntry.TIME_SLOTS[slot - 1]
        builder.add(dates[day - 1].toString(), 5, name, place, start, end)
    }
    lesson(1, 1, "大学英语")
    lesson(1, 4, "机械制图")
    lesson(2, 2, "大学物理")
    lesson(2, 3, "体育")
    lesson(3, 1, "程序设计", "机房 201")
    lesson(3, 2, "高等数学", "C 教学楼 203")
    lesson(3, 4, "大学英语", "B 教学楼 305")
    lesson(4, 1, "高等数学")
    lesson(4, 5, "创新实践")
    lesson(5, 2, "机械制图")
    lesson(5, 3, "大学物理")
    val now = LocalDateTime.of(dates[2], java.time.LocalTime.of(9, 50))
    return WidgetData(
        WidgetAgenda.from(builder.build(), ScheduleRules(emptyList(), semester), now),
        WidgetPower(86.5, now.toLocalDate().toString(), 4.2),
        roomConfigured = true,
    )
}
