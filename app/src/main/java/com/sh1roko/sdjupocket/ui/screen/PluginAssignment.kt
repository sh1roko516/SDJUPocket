package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.contracts.study.StudyAssignment
import com.sh1roko.sdjupocket.extensions.visibleCourseName
import com.sh1roko.sdjupocket.ui.screen.study.DeadlineCountdown
import com.sh1roko.sdjupocket.ui.screen.study.deadlineLabel
import com.sh1roko.sdjupocket.ui.screen.study.remainingLabel
import com.sh1roko.sdjupocket.ui.viewmodel.StudyUiState
import java.time.Duration
import java.time.Instant
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Only display fields reach the renderer. No course IDs, reminders or service errors. */
internal class AssignmentDisplay(
    val notice: String? = null,
    val next: PendingAssignment? = null,
) {
    companion object {
        val loading = AssignmentDisplay("正在读取作业")
        val example = AssignmentDisplay(next = PendingAssignment(
            "实验报告", "示例物理", "截止 2027-01-04 08:30", "剩余 30 分钟", urgent = true, count = 2,
        ))
    }
}

internal class PendingAssignment(
    val title: String,
    val course: String,
    val deadline: String,
    val remaining: String,
    val urgent: Boolean,
    val count: Int,
)

internal class AssignmentFrame(
    val display: AssignmentDisplay,
    val refreshing: Boolean = false,
    val canRefresh: Boolean = false,
    val nextTickMillis: Long? = null,
)

internal fun StudyUiState.needsAssignments() = connected && !accountBusy && !signingIn &&
    !refreshing && assignments == null && assignmentError == null

internal fun StudyUiState.assignmentFrame(now: Instant): AssignmentFrame {
    if (!connected) return AssignmentFrame(AssignmentDisplay("登录学习通后查看待交作业"))
    val canRefresh = !accountBusy && !signingIn
    if (assignments == null) {
        val display = if (assignmentError != null && !refreshing) {
            AssignmentDisplay("暂时无法读取作业，请在学习页刷新")
        } else AssignmentDisplay.loading
        return AssignmentFrame(display, refreshing, canRefresh)
    }

    // Preserve source order on ties. Recompute even stale counts as deadlines pass.
    var first: StudyAssignment? = null
    var count = 0
    for (item in assignments) {
        if (!item.isDue(now)) continue
        count++
        if (first == null || item.deadline < first.deadline) first = item
    }
    val next = first?.let {
        PendingAssignment(
            visibleCourseName(it.title).ifEmpty { "未命名作业" }, visibleCourseName(it.course),
            it.deadlineLabel(), it.remainingLabel(now), it.isUrgent(now), count,
        )
    }
    val notice = when {
        next == null && assignmentError != null -> "暂无待交作业 · 上次结果，更新失败"
        next == null -> "暂无待交作业"
        assignmentError != null -> "上次结果，更新失败"
        else -> null
    }
    // The final local check also lets an active window recover after a clock adjustment.
    val tick = when {
        first != null -> nextAssignmentTick(Duration.between(now, first.deadline))
        assignments.isNotEmpty() -> 60_000L
        else -> null
    }
    return AssignmentFrame(AssignmentDisplay(notice, next), refreshing, canRefresh, tick)
}

/** Whole-minute labels floor the remaining time. Wake just after each boundary. */
private fun nextAssignmentTick(left: Duration): Long =
    left.seconds % 60 * 1000L + left.nano / 1_000_000 + 1L

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AssignmentContent(display: AssignmentDisplay) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        display.next?.let {
            FlowRow(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                OverviewDetail("${it.count} 项待交")
                DeadlineCountdown(it.remaining, it.urgent)
            }
            Text(it.title, style = MiuixTheme.textStyles.body1)
            if (it.course.isNotEmpty()) OverviewDetail(it.course)
            OverviewDetail(it.deadline)
        }
        display.notice?.let { OverviewDetail(it) }
    }
}
