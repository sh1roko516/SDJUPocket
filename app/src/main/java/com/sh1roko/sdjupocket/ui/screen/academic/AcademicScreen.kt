package com.sh1roko.sdjupocket.ui.screen.academic

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sh1roko.sdjupocket.contracts.academic.Credits
import com.sh1roko.sdjupocket.contracts.academic.ExamGroup
import com.sh1roko.sdjupocket.contracts.academic.Fields
import com.sh1roko.sdjupocket.contracts.academic.GradeTerm
import com.sh1roko.sdjupocket.contracts.academic.TrainingPlan
import com.sh1roko.sdjupocket.ui.component.AnimatedReading
import com.sh1roko.sdjupocket.ui.component.AppCard
import com.sh1roko.sdjupocket.ui.component.InkScaffold
import com.sh1roko.sdjupocket.ui.component.InkScrollPane
import com.sh1roko.sdjupocket.ui.component.QueryPlaceholder
import com.sh1roko.sdjupocket.ui.component.RefreshAction
import com.sh1roko.sdjupocket.ui.component.SegmentedTextSwitch
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.ui.component.pageInteraction
import com.sh1roko.sdjupocket.ui.component.pageWidth
import com.sh1roko.sdjupocket.ui.component.resultEntrance
import com.sh1roko.sdjupocket.ui.component.slideBetweenTabs
import com.sh1roko.sdjupocket.ui.theme.TabScheduleIcon
import com.sh1roko.sdjupocket.ui.theme.TabStudyIcon
import com.sh1roko.sdjupocket.ui.viewmodel.AcademicState
import com.sh1roko.sdjupocket.ui.viewmodel.AcademicViewModel
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.basic.ArrowRight
import top.yukonga.miuix.kmp.theme.MiuixTheme

// Exams and grades share a tab animation. The plan is a separate destination and can be
// populated by Overview even when only the results page is open.
@Composable
private fun <T> StateFlow<AcademicState<T>>.collectSection(shown: Boolean): AcademicState<T> =
    if (shown) collectAsStateWithLifecycle().value else remember { AcademicState<T>() }

@Composable
internal fun AcademicScreen(plan: Boolean, active: Boolean, onBack: () -> Unit, model: AcademicViewModel) {
    val exams = model.exams.state.collectSection(!plan)
    val grades = model.grades.state.collectSection(!plan)
    val training = model.plan.state.collectSection(plan)
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var sources by remember(model) { mutableStateOf(false) }
    if (sources && !plan && tab == 0 && active) ExamSourceDialog(model) { sources = false }
    val state = when {
        plan -> training
        tab == 0 -> exams
        else -> grades
    }
    val column = when {
        plan -> model.plan
        tab == 0 -> model.exams
        else -> model.grades
    }
    if (active) LaunchedEffect(column) { column.observe() }
    val examScroll = rememberLazyListState()
    val gradeScroll = rememberLazyListState()
    val examRows = remember { mutableStateMapOf<Any, Boolean>() }
    val gradeRows = remember { mutableStateMapOf<Any, Boolean>() }
    val planRows = remember { mutableStateMapOf<Any, Boolean>() }
    val scope = rememberCoroutineScope()
    val window = LocalWindowInfo.current.containerSize.height / with(LocalDensity.current) { 64.dp.roundToPx() } + 2
    val transitions = remember(scope, window) { GroupTransitions(scope, window) }
    fun toggle(section: PlanSection) {
        val path = section.number
        val opening = planRows[path] != true
        planRows[path] = opening
        if (section.children.isEmpty() && section.courses.isEmpty()) return
        transitions.start(path, opening)
    }
    var search by remember { mutableStateOf(TextFieldValue()) }
    val query = search.text.trim()
    val modules = remember(training.data, query) {
        training.data?.modules?.planSections(query)
    }
    val searching = query.isNotBlank()
    val rows by remember(modules, searching, window) {
        derivedStateOf { modules.orEmpty().visiblePlanRows(planRows, searching, transitions.active.keys, window) }
    }
    InkScaffold(
        title = if (plan) "培养方案" else "考试与成绩",
        onBack = onBack,
        actions = {
            RefreshAction(state.loading, enabled = active, onClick = column::refresh)
            if (!plan && tab == 0) TopBarAction("来源", enabled = active) { sources = true }
        },
    ) { insets ->
        InkScrollPane(insets, Modifier.pageWidth(), header = {
            if (!plan) {
                SegmentedTextSwitch(
                    listOf("考试安排", "成绩"), tab, { tab = it },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    equalWidth = true, icons = listOf(TabScheduleIcon, TabStudyIcon),
                )
            }
        }) { padding ->
            AnimatedContent(
                targetState = tab,
                modifier = Modifier.fillMaxSize().clipToBounds(),
                transitionSpec = { slideBetweenTabs(targetState > initialState) },
                label = "academic tab",
            ) { page ->
                val expanded = if (plan) planRows else if (page == 0) examRows else gradeRows
                val pageState = if (plan) training else if (page == 0) exams else grades
                // Cached tabs already have a page transition. Only reveal the first asynchronous result.
                val waitingAtEntry = remember { pageState.data == null }
                val arrival = if (waitingAtEntry && pageState.data != null) Modifier.resultEntrance() else Modifier
                LazyColumn(
                    modifier = Modifier.fillMaxSize().imePadding().pageInteraction(page == tab).then(arrival)
                        .then(if (plan) Modifier.planGuides(examScroll, rows, padding.calculateTopPadding()) else Modifier),
                    state = if (page == 0) examScroll else gradeScroll,
                    contentPadding = PaddingValues(
                        start = ListInset, end = ListInset, top = padding.calculateTopPadding() + 8.dp,
                        bottom = padding.calculateBottomPadding() + 24.dp,
                    ),
                ) {
                    pageState.sourceHint?.let { hint ->
                        item(key = "source") { Meta(hint, Modifier.padding(bottom = 10.dp)) }
                    }
                    if (pageState.error != null) {
                        item(key = "error") {
                            RecordCard(modifier = Modifier.animateItem().padding(bottom = 12.dp)) {
                                Text(pageState.error)
                                pageState.updated?.let { Meta("当前数据更新于 $it") }
                                TopBarAction(
                                    "重试", enabled = active && page == tab && !pageState.loading,
                                    onClick = column::refresh,
                                )
                            }
                        }
                    }
                    if (pageState.data == null && pageState.error == null) {
                        item(key = "loading") { QueryPlaceholder("正在读取教务数据…", Modifier.animateItem()) }
                    }
                    when {
                        plan -> training.data?.let { data ->
                            item { PlanSummary(data, expanded) }
                            item {
                                TextField(
                                    value = search, onValueChange = { search = it },
                                    label = "搜索模块、课程或课程代码", useLabelAsPlaceholder = true,
                                    singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                                )
                            }
                            if (modules.isNullOrEmpty()) {
                                item {
                                    Meta(
                                        if (query.isBlank()) "暂无课程模块" else "未找到对应课程或模块",
                                        Modifier.padding(top = 12.dp),
                                    )
                                }
                            } else {
                                items(rows, key = { it.key }, contentType = { it.course == null }) { row ->
                                    val motion = row.revealing?.let { transitions.active[it] }
                                    val modifier = Modifier.padding(start = GuideWidth * row.lanes)
                                        .groupReveal(motion, row.order)
                                    if (row.course != null) {
                                        CourseCard(row, expanded, modifier)
                                    } else {
                                        ModuleCard(row, expanded, searching, modifier) { toggle(row.section) }
                                    }
                                }
                            }
                        }
                        page == 0 -> exams.data?.let { examList(it, expanded, transitions) }
                        else -> grades.data?.let { gradeList(it, expanded, transitions) }
                    }
                    pageState.updated?.let { updated ->
                        item(key = "updated") {
                            Meta("教务系统  ·  更新于 $updated", Modifier.padding(top = 12.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RecordCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    AppCard(modifier = modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        val action = if (onClick == null) Modifier else Modifier.clickable(onClick = onClick)
        Column(
            Modifier.fillMaxWidth().then(action).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
            content = content,
        )
    }
}

@Composable
private fun Meta(text: String, modifier: Modifier = Modifier) {
    if (text.isBlank()) return
    Text(text, modifier, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
}

@Composable
private fun Heading(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MiuixTheme.textStyles.title4, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun Badge(text: String, color: Color = MiuixTheme.colorScheme.primary) {
    if (text.isNotBlank()) {
        Text(
            text, modifier = Modifier.background(color.copy(alpha = 0.12f), CircleShape)
                .padding(horizontal = 10.dp, vertical = 4.dp),
            style = MiuixTheme.textStyles.footnote2, color = color,
        )
    }
}

@Composable
private fun Details(fields: Fields) {
    fields.forEach { (label, value) ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Meta(label, Modifier.weight(0.32f))
            Text(value, Modifier.weight(0.68f), style = MiuixTheme.textStyles.footnote1)
        }
    }
}

@Composable
private fun Disclosure(open: Boolean, fields: Fields, label: String) {
    val angle = animateFloatAsState(if (open) -90f else 90f, tween(210), label = "detail arrow")
    // Keep disclosures local to the card. Expanding a module must not compose its entire course list.
    Column(Modifier.fillMaxWidth()) {
        if (fields.isNotEmpty()) {
            AnimatedVisibility(
                visible = open,
                enter = expandVertically(tween(240), expandFrom = Alignment.Top) + fadeIn(tween(170)),
                exit = shrinkVertically(tween(190), shrinkTowards = Alignment.Top) + fadeOut(tween(120)),
            ) {
                Column(Modifier.padding(bottom = 7.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Details(fields)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Meta(label, Modifier.weight(1f, fill = false))
            Icon(
                MiuixIcons.Basic.ArrowRight,
                contentDescription = null,
                modifier = Modifier.size(13.dp).graphicsLayer { rotationZ = angle.value },
                tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}

private class GroupTransitions(private val scope: CoroutineScope, val window: Int) {
    val active = mutableStateMapOf<String, Animatable<Float, AnimationVector1D>>()

    fun start(key: String, opening: Boolean) {
        val motion = active.getOrPut(key) { Animatable(if (opening) 0f else 1f) }
        scope.launch {
            // A second tap reverses the running animation at its current height.
            motion.animateTo(if (opening) 1f else 0f, tween(if (opening) 290 else 225))
            active.remove(key)
        }
    }
}

private fun LazyListScope.academicGroup(
    id: String,
    title: String,
    open: Boolean,
    count: Int,
    transitions: GroupTransitions,
    onChange: (Boolean) -> Unit,
    summary: (@Composable () -> Unit)? = null,
    content: @Composable (Int, Modifier) -> Unit,
) {
    item(key = id) {
        val toggle = {
            onChange(!open)
            transitions.start(id, !open)
        }
        val action = if (count > 0) Modifier.clickable(onClick = toggle) else Modifier.padding(vertical = 10.dp)
        Column(Modifier.fillMaxWidth().padding(top = 4.dp).then(action).padding(horizontal = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Heading(title, Modifier.weight(1f))
                if (count > 0) {
                    Crossfade(open, animationSpec = tween(155), label = "group action") { shown ->
                        TopBarAction(if (shown) "收起" else "展开", onClick = toggle)
                    }
                }
            }
            summary?.invoke()
        }
    }
    val motion = transitions.active[id]
    // Zero-height children otherwise cause LazyColumn to measure an entire long semester.
    val visibleCount = groupRowCount(count, open, motion != null, transitions.window)
    items(visibleCount, key = { "$id/$it" }) { index ->
        content(index, Modifier.groupReveal(motion, index))
    }
}

private fun LazyListScope.examList(
    groups: List<ExamGroup>, expanded: MutableMap<Any, Boolean>, transitions: GroupTransitions,
) {
    if (groups.isEmpty()) item { RecordCard { Meta("暂无考试安排") } }
    groups.forEach { group ->
        val open = expanded[group.finished] ?: (!group.finished || groups.none { !it.finished && it.entries.isNotEmpty() })
        val name = if (group.finished) "已结束" else "待参加"
        val exams = group.entries.size.coerceAtLeast(1)
        academicGroup(
            id = "exam:${group.finished}", title = "$name  ·  ${group.entries.size} 场", open = open,
            count = exams + if (group.notes.isNotEmpty()) 1 else 0,
            transitions = transitions, onChange = { expanded[group.finished] = it },
        ) { index, modifier ->
            when {
                index == exams -> RecordCard(modifier) {
                    Heading("考试须知")
                    group.notes.forEach { Meta(it) }
                }
                group.entries.isEmpty() -> RecordCard(modifier) { Meta("暂无" + name + "的考试") }
                else -> {
                    val exam = group.entries[index]
                    RecordCard(modifier) {
                        if (exam.type.length > 5) {
                            Heading(exam.title)
                            Meta(exam.type)
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Heading(exam.title, Modifier.weight(1f))
                                Badge(exam.type)
                            }
                        }
                        Text(
                            exam.time.ifBlank { "考试时间待公布" }, style = MiuixTheme.textStyles.body1,
                            color = if (group.finished) MiuixTheme.colorScheme.onSurfaceVariantSummary else MiuixTheme.colorScheme.primary,
                            fontWeight = FontWeight.Medium,
                        )
                        Meta(exam.place.ifBlank { "考试地点待公布" })
                        Details(exam.fields)
                    }
                }
            }
        }
    }
}

@Composable
private fun TermSummary(term: GradeTerm) {
    val gpa = term.gpa
    val coverage = when {
        term.entries.isEmpty() -> term.problem ?: "暂无已公布成绩"
        gpa.average == null -> "暂无可计入的课程"
        else -> "计入 ${gpa.count} 门 · ${gpa.credits.stripTrailingZeros().toPlainString()} 学分"
    }
    Row(
        Modifier.fillMaxWidth().padding(bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AnimatedReading("GPA " + (gpa.average?.toPlainString() ?: "—")) { Badge(it) }
        val cached = term.problem != null && term.entries.isNotEmpty()
        Meta(if (cached) "$coverage · 上次记录" else coverage, Modifier.weight(1f))
    }
}

private fun LazyListScope.gradeList(
    terms: List<GradeTerm>, expanded: MutableMap<Any, Boolean>, transitions: GroupTransitions,
) {
    if (terms.isEmpty()) item { RecordCard { Meta("暂无已公布的成绩") } }
    terms.forEach { term ->
        val visible = expanded[term.semester] != false
        val hint = term.problem?.takeIf { term.entries.isNotEmpty() }
        val offset = if (hint != null) 1 else 0
        val count = if (term.problem == null) "  ·  " + term.entries.size + " 门" else ""
        academicGroup(
            id = "term:${term.semester}", title = term.name + count, open = visible,
            count = term.entries.size + offset, transitions = transitions,
            onChange = { expanded[term.semester] = it },
            summary = { TermSummary(term) },
        ) { position, modifier ->
            if (position == 0 && hint != null) {
                RecordCard(modifier) { Meta(hint) }
                return@academicGroup
            }
            val index = position - offset
            val grade = term.entries[index]
            val gradeKey = listOf(term.semester, index, grade.title, grade.fields["教学班"])
            val open = expanded[gradeKey] == true
            RecordCard(modifier, onClick = if (!visible || grade.fields.isEmpty()) null else ({ expanded[gradeKey] = !open })) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Heading(grade.title, Modifier.weight(1f))
                    Text(
                        grade.score.ifBlank { "—" },
                        style = MiuixTheme.textStyles.title2,
                        color = if (grade.passed == false) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.primary,
                    )
                }
                Meta(
                    listOfNotNull(
                        grade.credits.takeIf { it.isNotBlank() }?.let { "$it 学分" },
                        term.gpa.convertedPoints(index)?.let { "折算绩点 $it" }
                            ?: grade.points.takeIf { it.isNotBlank() }?.let { "绩点 $it" },
                        if (term.gpa.includes(index)) null else "未计入 GPA",
                        grade.fields["修读要求"], grade.fields["修读方式"],
                        grade.passed?.let { if (it) "通过" else "未通过" },
                    ).joinToString("  ·  "),
                )
                if (grade.fields.isNotEmpty()) {
                    Disclosure(open, grade.fields, if (open) "收起明细" else "查看明细")
                }
            }
        }
    }
}

@Composable
private fun PlanSummary(plan: TrainingPlan, expanded: MutableMap<Any, Boolean>) {
    val totals = plan.totals
    val open = expanded["summary"] == true
    RecordCard(onClick = { expanded["summary"] = !open }) {
        Heading(plan.title)
        Meta("已完成学分 / 要求学分")
        Text(
            totals.passed.ifBlank { "—" } + " / " + totals.required.ifBlank { "—" },
            style = MiuixTheme.textStyles.title1, color = MiuixTheme.colorScheme.primary,
        )
        CreditBar(totals)
        Meta(totals.subtitle())
        if (totals.details.isNotEmpty()) {
            Disclosure(open, totals.details, if (open) "收起学分明细" else "查看学分明细")
        }
    }
}

private fun Credits.subtitle() = listOfNotNull(
    taking.takeIf(String::isNotBlank)?.let { "在读 $it 学分" },
    failed.takeIf(String::isNotBlank)?.let { "未完成 $it 学分" },
).joinToString("  ·  ")

@Composable
internal fun CreditBar(credits: Credits) {
    val fraction = credits.fraction ?: return
    val primary = MiuixTheme.colorScheme.primary
    Box(Modifier.fillMaxWidth().height(7.dp).background(primary.copy(alpha = 0.13f), CircleShape)) {
        val progress = animateFloatAsState(fraction, tween(320), label = "earned credits")
        Box(Modifier.fillMaxWidth().height(7.dp).graphicsLayer {
            transformOrigin = TransformOrigin(0f, 0.5f)
            scaleX = progress.value
        }.background(primary, CircleShape))
    }
}

// Animate measured space instead of moving cards independently. Clip even on translucent
// themes so a child can never be drawn over its parent or over the following sibling.
private fun Modifier.groupReveal(motion: Animatable<Float, AnimationVector1D>?, order: Int): Modifier {
    if (motion == null) return padding(top = 12.dp)
    return clipToBounds().layout { measurable, constraints ->
        val card = measurable.measure(constraints)
        val fraction = groupRowFraction(motion.value, order)
        val gap = 12.dp.roundToPx()
        val visible = ((card.height + gap) * fraction).roundToInt()
        layout(card.width, visible) {
            if (visible > 0) {
                card.placeRelativeWithLayer(0, gap) {
                    alpha = fraction
                }
            }
        }
    }
}

@Composable
private fun ModuleTitle(section: PlanSection, root: Boolean) {
    val primary = MiuixTheme.colorScheme.primary
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) { heading() },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (root) {
            Box(
                modifier = Modifier.background(primary.copy(alpha = 0.12f), RoundedCornerShape(9.dp))
                    .defaultMinSize(minWidth = 28.dp, minHeight = 28.dp).padding(horizontal = 6.dp, vertical = 3.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    section.number, style = MiuixTheme.textStyles.footnote1,
                    fontWeight = FontWeight.SemiBold, color = primary,
                )
            }
            Heading(section.module.title, Modifier.weight(1f))
        } else {
            Text(
                section.number, style = MiuixTheme.textStyles.footnote1,
                fontWeight = FontWeight.SemiBold, color = primary,
            )
            Text(
                section.module.title, Modifier.weight(1f),
                style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.SemiBold,
            )
        }
        Badge(section.module.status)
    }
}

@Composable
private fun ModuleCard(
    row: PlanRow,
    expanded: Map<Any, Boolean>,
    searching: Boolean,
    modifier: Modifier,
    onToggle: () -> Unit,
) {
    val section = row.section
    val open = searching || expanded[section.number] == true
    val credits = section.module.credits
    RecordCard(
        modifier = modifier,
        onClick = if (searching || row.revealing != null || !section.canExpand) null else onToggle,
    ) {
        ModuleTitle(section, root = row.levels.isEmpty())
        val amount = credits.passed.ifBlank { "—" } +
            if (credits.required.isBlank()) " 学分" else " / " + credits.required + " 学分"
        Text("已完成 $amount", style = MiuixTheme.textStyles.body1)
        CreditBar(credits)
        Meta(credits.subtitle())
        val summary = listOfNotNull(
            section.children.size.takeIf { it > 0 }?.let { "$it 个子模块" },
            section.courses.size.takeIf { it > 0 }?.let { "$it 门课程" },
            if (searching || !section.canExpand) null else if (open) "收起" else "展开",
        ).joinToString("  ·  ")
        if (searching) {
            Details(credits.details)
            Meta(summary)
        } else if (section.canExpand) {
            Disclosure(open, credits.details, summary)
        }
    }
}

@Composable
private fun CourseCard(row: PlanRow, expanded: MutableMap<Any, Boolean>, modifier: Modifier) {
    val (index, course) = requireNotNull(row.course)
    val courseKey = listOf(row.section.number, index, course.title, course.code)
    val show = expanded[courseKey] == true
    RecordCard(
        modifier = modifier,
        onClick = if (row.revealing != null || course.details.isEmpty()) null else ({ expanded[courseKey] = !show }),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(course.title, Modifier.weight(1f), style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.Medium)
            Badge(
                course.status,
                when (course.status) {
                    "未通过" -> MiuixTheme.colorScheme.error
                    "未修", "跳过" -> MiuixTheme.colorScheme.onSurfaceVariantSummary
                    else -> MiuixTheme.colorScheme.primary
                },
            )
        }
        Meta(listOf(course.code, course.kind, course.credits.let { if (it.isBlank()) "" else "$it 学分" })
            .filter(String::isNotBlank).joinToString("  ·  "))
        if (course.terms.isNotBlank()) Meta("建议学期  " + course.terms)
        if (course.details.isNotEmpty()) {
            Disclosure(show, course.details, if (show) "收起课程明细" else "查看课程明细")
        }
    }
}
