package com.sh1roko.sdjupocket.ui.screen.study

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sh1roko.sdjupocket.contracts.study.StudyAssignment
import com.sh1roko.sdjupocket.contracts.study.StudyExam
import com.sh1roko.sdjupocket.data.remote.study.StudyWebClient
import com.sh1roko.sdjupocket.ui.component.AppCard
import com.sh1roko.sdjupocket.ui.component.LocalTabSettled
import com.sh1roko.sdjupocket.ui.component.MetricText
import com.sh1roko.sdjupocket.ui.component.QueryPlaceholder
import com.sh1roko.sdjupocket.ui.component.SegmentedTextSwitch
import com.sh1roko.sdjupocket.ui.component.pageInteraction
import com.sh1roko.sdjupocket.ui.component.rememberCampusClock
import com.sh1roko.sdjupocket.ui.component.slideBetweenTabs
import com.sh1roko.sdjupocket.ui.theme.TabScheduleIcon
import com.sh1roko.sdjupocket.ui.theme.TabStudyIcon
import com.sh1roko.sdjupocket.ui.theme.pageBackgroundColor
import com.sh1roko.sdjupocket.ui.util.LocalInkBars
import com.sh1roko.sdjupocket.ui.viewmodel.StudyUiState
import com.sh1roko.sdjupocket.ui.viewmodel.StudyViewModel
import java.text.Collator
import java.time.Instant
import java.util.Locale
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Link
import top.yukonga.miuix.kmp.icon.extended.Recent
import top.yukonga.miuix.kmp.icon.extended.Tasks
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal enum class StudyTab(val label: String, val icon: ImageVector) {
    Homework("作业", MiuixIcons.Tasks), Exams("考试", TabScheduleIcon),
}
internal enum class AssignmentOrder(val label: String) { Urgency("按紧急度"), Course("按课程") }
private const val STUDY_APP_PACKAGE = "com.chaoxing.mobile"

@Composable
internal fun StudyScreen(
    active: Boolean = true,
    contentPadding: PaddingValues,
    viewModel: StudyViewModel,
    tab: StudyTab,
    onSelectTab: (StudyTab) -> Unit,
    onOpenAccount: () -> Unit,
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    var order by rememberSaveable { mutableStateOf(AssignmentOrder.Urgency) }
    val clock = rememberCampusClock(active && tab == StudyTab.Homework && !state.assignments.isNullOrEmpty())
    val density = LocalDensity.current
    var tabsHeight by remember { mutableIntStateOf(0) }
    var buttonHeight by remember { mutableIntStateOf(0) }
    val bars = LocalInkBars.current
    val topInset = contentPadding.calculateTopPadding()
    val bottomInset = contentPadding.calculateBottomPadding()
    val tabsHeightDp = with(density) { tabsHeight.toDp() }
    val buttonHeightDp = with(density) { buttonHeight.toDp() }
    val controlBackground = pageBackgroundColor()
    LaunchedEffect(viewModel, active) {
        if (active) viewModel.linkChanges.collect { viewModel.loadIfNeeded() }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        val viewport = Modifier.fillMaxSize().padding(
            top = if (bars.top) 0.dp else topInset + tabsHeightDp,
            bottom = if (bars.bottom) 0.dp else bottomInset + buttonHeightDp,
        ).clipToBounds()
        val listPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = (if (bars.top) topInset + tabsHeightDp else 0.dp) + 8.dp,
            bottom = (if (bars.bottom) bottomInset + buttonHeightDp else 0.dp) + 8.dp,
        )
        if (!state.connected) {
            // Both tabs show the same account prompt, with no lists or nested page transition.
            Column(viewport.verticalScroll(rememberScrollState()).padding(listPadding)) {
                StudyNotice(state.accountMessage ?: "登录学习通后可查看作业和考试。") {
                    Button(onClick = onOpenAccount) { Text("管理学习通账号") }
                }
            }
        } else if ((tabsHeight > 0 && buttonHeight > 0) || LocalTabSettled.current) {
            // During entry, measure the fixed controls first. Otherwise LazyColumn
            // composes against a taller viewport and immediately measures again.
            val homeworkScroll = rememberLazyListState()
            val examScroll = rememberLazyListState()
            AnimatedContent(
                targetState = tab,
                modifier = viewport,
                transitionSpec = { slideBetweenTabs(targetState.ordinal > initialState.ordinal) },
                label = "study tab",
            ) { page ->
                val source = if (page == StudyTab.Homework) state.assignments else null
                val assignments = remember(source, order, clock) {
                    source?.let { assignmentRows(it, order, clock) }
                }?.value
                LazyColumn(
                    modifier = Modifier.fillMaxSize().pageInteraction(page == tab),
                    state = if (page == StudyTab.Homework) homeworkScroll else examScroll,
                    contentPadding = listPadding,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (page == StudyTab.Homework) {
                        item { AssignmentSummary(state, assignments?.size) }
                        item {
                            SegmentedTextSwitch(
                                options = AssignmentOrder.entries.map { it.label },
                                selectedIndex = order.ordinal,
                                onSelect = { order = AssignmentOrder.entries[it] },
                            )
                        }
                        state.assignmentError?.let { message -> item(key = "error") { Box(Modifier.animateItem()) { StudyNotice(message) } } }
                        if (assignments.isNullOrEmpty() && state.assignmentError == null) {
                            item(key = if (assignments == null) "loading" else "empty") {
                                if (assignments == null) QueryPlaceholder("正在读取作业…", Modifier.animateItem())
                                else Box(Modifier.animateItem()) { StudyNotice("暂无待交作业") }
                            }
                        }
                        if (!assignments.isNullOrEmpty()) {
                            items(assignments, key = { it.key }) { row ->
                                Box(Modifier.animateItem(fadeInSpec = tween(210), placementSpec = tween(280), fadeOutSpec = null)) {
                                    AssignmentCard(row.value, clock)
                                }
                            }
                        }
                    } else {
                        state.examError?.let { message -> item(key = "error") { Box(Modifier.animateItem()) { StudyNotice(message) } } }
                        val exams = state.exams
                        if (exams.isNullOrEmpty() && state.examError == null) {
                            item(key = if (exams == null) "loading" else "empty") {
                                if (exams == null) QueryPlaceholder("正在读取考试…", Modifier.animateItem())
                                else Box(Modifier.animateItem()) { StudyNotice("暂无考试") }
                            }
                        }
                        if (!exams.isNullOrEmpty()) {
                            items(exams.size, key = { "exam-$it" }) { index ->
                                Box(Modifier.animateItem(fadeInSpec = tween(205), fadeOutSpec = null)) {
                                    ExamCard(exams[index])
                                }
                            }
                        }
                    }
                }
            }
        }
        Box(
            modifier = Modifier.align(Alignment.TopCenter)
                .padding(top = contentPadding.calculateTopPadding())
                .background(if (bars.top) controlBackground else Color.Transparent)
                .onSizeChanged { tabsHeight = it.height },
        ) {
            StudyTabs(selected = tab, onSelect = onSelectTab)
        }
        Box(
            modifier = Modifier.align(Alignment.BottomCenter)
                .padding(bottom = bottomInset)
                .background(if (bars.bottom) controlBackground else Color.Transparent)
                .onSizeChanged { buttonHeight = it.height }
                .fillMaxWidth(),
        ) {
            Button(
                onClick = { openStudyApp(context) },
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 8.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(MiuixIcons.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text("打开学习通")
                }
            }
        }
    }
}

private fun openStudyApp(context: Context) {
    val app = context.packageManager.getLaunchIntentForPackage(STUDY_APP_PACKAGE)
    if (app != null && runCatching { context.startActivity(app) }.isSuccess) return

    val web = Intent(Intent.ACTION_VIEW, StudyWebClient.PORTAL.toUri())
    if (runCatching { context.startActivity(web) }.isFailure) {
        Toast.makeText(context, "无法打开学习通", Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun StudyTabs(selected: StudyTab, onSelect: (StudyTab) -> Unit) {
    SegmentedTextSwitch(
        options = StudyTab.entries.map { it.label },
        selectedIndex = selected.ordinal,
        onSelect = { onSelect(StudyTab.entries[it]) },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        equalWidth = true,
        icons = StudyTab.entries.map { it.icon },
    )
}

@Composable
private fun AssignmentSummary(state: StudyUiState, pendingCount: Int?) {
    StudyCard {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxWidth()) {
            StudyMetric("待交作业", pendingCount, MiuixIcons.Tasks, Modifier.weight(1f))
            StudyMetric("课程总数", state.courseCount, TabStudyIcon, Modifier.weight(1f))
        }
        StudyMeta(
            label = state.assignmentsUpdatedAt?.let { "更新于 ${studyDateFormat.format(it)}" } ?: "尚未更新",
            icon = MiuixIcons.Recent,
        )
        state.courseError?.let { StudyDetail(it) }
    }
}

@Composable
private fun StudyMetric(label: String, count: Int?, icon: ImageVector, modifier: Modifier) {
    Column(
        modifier = modifier.background(MiuixTheme.colorScheme.primary.copy(alpha = 0.08f), RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        StudyMeta(label, icon)
        MetricText(count?.toString() ?: "—")
    }
}

internal class AssignmentRow(val key: Long, val value: StudyAssignment)

/** Membership is constant between consecutive deadlines, including for course-sorted rows.
 * Keep both ends so a clock correction can also bring expired assignments back. */
private class PendingRows(private val sorted: List<AssignmentRow>) {
    private var from: Instant? = null
    private var until: Instant? = null
    private var rows: List<AssignmentRow>? = null

    @Synchronized
    fun at(now: Instant): List<AssignmentRow> {
        rows?.let {
            if (from?.isAfter(now) != true && until?.isAfter(now) != false) return it
        }
        var previous: Instant? = null
        var next: Instant? = null
        val pending = buildList {
            for (row in sorted) {
                val deadline = row.value.deadline
                if (row.value.isDue(now)) {
                    add(row)
                    if (next?.isAfter(deadline) != false) next = deadline
                } else if (previous?.isBefore(deadline) != false) previous = deadline
            }
        }
        from = previous
        until = next
        rows = pending
        return pending
    }
}

internal fun assignmentRows(
    assignments: List<StudyAssignment>,
    order: AssignmentOrder,
    clock: State<Instant>,
): State<List<AssignmentRow>> {
    // Number duplicates before sorting or removing expired rows. Do not save raw course or
    // assignment identifiers in list keys. Collisions within the source also get distinct keys.
    val occurrences = mutableMapOf<Int, Int>()
    val rows = assignments.map { item ->
        val hash = item.hashCode()
        val occurrence = occurrences[hash] ?: 0
        occurrences[hash] = occurrence + 1
        AssignmentRow((hash.toLong() shl 32) or occurrence.toLong(), item)
    }
    val byUrgency = compareBy<StudyAssignment> { it.deadline }
    val collator by lazy(LazyThreadSafetyMode.NONE) { Collator.getInstance(Locale.SIMPLIFIED_CHINESE) }
    val byCourse = Comparator<StudyAssignment> { first, second ->
        if (first.course == second.course) 0 else collator.compare(first.course, second.course)
    }
    val comparator = if (order == AssignmentOrder.Course) byCourse.then(byUrgency).thenBy { it.title }
        else byUrgency.then(byCourse).thenBy { it.title }
    val pending = PendingRows(rows.sortedWith { a, b -> comparator.compare(a.value, b.value) })
    // A tick updates the visible countdowns. Only a deadline crossing changes list membership.
    return derivedStateOf(structuralEqualityPolicy()) {
        pending.at(clock.value)
    }
}

@Composable
private fun AssignmentCard(item: StudyAssignment, clock: State<Instant>) {
    StudyCard {
        Text(item.title, style = MiuixTheme.textStyles.title4)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            StudyDetail(item.course.ifBlank { "课程未标注" }, modifier = Modifier.weight(1.3f))
            Column(horizontalAlignment = Alignment.End, modifier = Modifier.weight(1f)) {
                LiveCountdown(item, clock)
                StudyDetail(item.deadlineLabel(), align = TextAlign.End)
            }
        }
    }
}

@Composable
private fun LiveCountdown(item: StudyAssignment, clock: State<Instant>) {
    AssignmentCountdown(item, clock.value, align = TextAlign.End)
}

@Composable
private fun ExamCard(item: StudyExam) {
    StudyCard {
        Text(item.title, style = MiuixTheme.textStyles.title4)
        StudyDetail(item.course.ifBlank { "课程未标注" })
        StudyMeta(item.time.ifBlank { "考试时间未标注" }, TabScheduleIcon)
        val colors = MiuixTheme.colorScheme
        Text(
            item.status.ifBlank { "状态未标注" },
            modifier = Modifier.background(colors.primary.copy(alpha = 0.10f), RoundedCornerShape(8.dp))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            style = MiuixTheme.textStyles.footnote2,
            color = colors.primary,
        )
    }
}

@Composable
private fun StudyMeta(label: String, icon: ImageVector) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(
            icon,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        StudyDetail(label)
    }
}

@Composable
private fun StudyDetail(
    label: String,
    modifier: Modifier = Modifier,
    align: TextAlign = TextAlign.Start,
) {
    Text(
        label,
        modifier = modifier,
        style = MiuixTheme.textStyles.footnote2,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        textAlign = align,
    )
}

@Composable
internal fun StudyNotice(message: String, action: @Composable (() -> Unit)? = null) {
    StudyCard {
        Text(message, style = MiuixTheme.textStyles.body1)
        action?.invoke()
    }
}

@Composable
private fun StudyCard(content: @Composable () -> Unit) {
    AppCard(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
    }
}
