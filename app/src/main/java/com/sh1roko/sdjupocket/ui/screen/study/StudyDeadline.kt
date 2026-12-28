package com.sh1roko.sdjupocket.ui.screen.study

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.contracts.study.StudyAssignment
import com.sh1roko.sdjupocket.data.remote.study.studyTimeZone
import java.time.Duration
import java.time.Instant
import java.time.format.DateTimeFormatter
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal val studyDateFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(studyTimeZone)

internal fun StudyAssignment.deadlineLabel(): String {
    val prefix = if (approximateDeadline) "预计截止" else "截止"
    return "$prefix ${studyDateFormat.format(deadline)}"
}

internal fun StudyAssignment.remainingLabel(now: Instant): String {
    val minutes = Duration.between(now, deadline).toMinutes()
    if (minutes <= 0L) return "不足 1 分钟"
    val hours = minutes / 60
    return when {
        hours >= 24 -> "剩余 ${hours / 24} 天 ${hours % 24} 小时"
        hours > 0 -> "剩余 $hours 小时 ${minutes % 60} 分钟"
        else -> "剩余 $minutes 分钟"
    }
}

@Composable
internal fun AssignmentCountdown(assignment: StudyAssignment, now: Instant, align: TextAlign = TextAlign.Start) {
    DeadlineCountdown(assignment.remainingLabel(now), assignment.isUrgent(now), align)
}

@Composable
internal fun DeadlineCountdown(remaining: String, urgent: Boolean, align: TextAlign = TextAlign.Start) {
    val colors = MiuixTheme.colorScheme
    Text(
        remaining,
        modifier = if (urgent) Modifier.background(colors.error.copy(alpha = 0.10f), RoundedCornerShape(8.dp))
            .padding(horizontal = 7.dp, vertical = 3.dp)
        else Modifier,
        style = MiuixTheme.textStyles.footnote2,
        color = if (urgent) colors.error else colors.onSurfaceVariantSummary,
        textAlign = align,
    )
}
