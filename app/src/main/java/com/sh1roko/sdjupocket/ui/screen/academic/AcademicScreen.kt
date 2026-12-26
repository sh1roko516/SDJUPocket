package com.sh1roko.sdjupocket.ui.screen.academic

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.data.remote.jwgl.Credits
import com.sh1roko.sdjupocket.data.remote.jwgl.ExamGroup
import com.sh1roko.sdjupocket.data.remote.jwgl.Fields
import com.sh1roko.sdjupocket.data.remote.jwgl.GradeTerm
import com.sh1roko.sdjupocket.data.remote.jwgl.TrainingPlan
import com.sh1roko.sdjupocket.ui.component.AppCard
import com.sh1roko.sdjupocket.ui.component.InkScaffold
import com.sh1roko.sdjupocket.ui.component.RefreshAction
import com.sh1roko.sdjupocket.ui.component.SegmentedTextSwitch
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.ui.component.pageInteraction
import com.sh1roko.sdjupocket.ui.component.pageWidth
import com.sh1roko.sdjupocket.ui.component.slideBetweenTabs
import com.sh1roko.sdjupocket.ui.viewmodel.AcademicViewModel
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.basic.ArrowRight
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun AcademicScreen(plan: Boolean, onBack: () -> Unit, model: AcademicViewModel = viewModel()) {
    val exams by model.exams.collectAsState()
    val grades by model.grades.collectAsState()
    val training by model.plan.collectAsState()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val state = when {
        plan -> training
        tab == 0 -> exams
        else -> grades
    }
    val refresh = when {
        plan -> model::loadPlan
        tab == 0 -> model::loadExams
        else -> model::loadGrades
    }
    LaunchedEffect(plan, tab) { if (state.needsRefresh()) refresh() }
    val examScroll = rememberLazyListState()
    val gradeScroll = rememberLazyListState()
    val examRows = remember { mutableStateMapOf<Any, Boolean>() }
    val gradeRows = remember { mutableStateMapOf<Any, Boolean>() }
    val planRows = remember { mutableStateMapOf<Any, Boolean>() }
    val transitions = remember { mutableStateMapOf<String, Animatable<Float, AnimationVector1D>>() }
    val scope = rememberCoroutineScope()
    val window = LocalWindowInfo.current.containerSize.height / with(LocalDensity.current) { 64.dp.roundToPx() } + 2
    fun toggle(section: PlanSection) {
        val path = section.number
        val opening = planRows[path] != true
        planRows[path] = opening
        if (section.children.isEmpty() && section.courses.isEmpty()) return
        val motion = transitions.getOrPut(path) { Animatable(if (opening) 0f else 1f) }
        scope.launch {
            // Reversing a gesture cancels the previous animateTo and continues at its current height.
            motion.animateTo(if (opening) 1f else 0f, tween(if (opening) 290 else 225))
            transitions.remove(path)
        }
    }
    var search by remember { mutableStateOf(TextFieldValue()) }
    val query = search.text.trim()
    val modules = remember(training.data, query) {
        training.data?.modules?.planSections(query)
    }
    InkScaffold(
        title = if (plan) "培养方案" else "考试与成绩",
        onBack = onBack,
        actions = { RefreshAction(state.loading, onClick = refresh) },
    ) { insets ->
        Column(Modifier.fillMaxSize().padding(top = insets.calculateTopPadding()).pageWidth().imePadding()) {
            if (!plan) {
                SegmentedTextSwitch(
                    listOf("考试安排", "成绩"), tab, { tab = it },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    equalWidth = true,
                )
            }
            AnimatedContent(
                targetState = tab,
                modifier = Modifier.fillMaxSize().clipToBounds(),
                transitionSpec = { slideBetweenTabs(targetState > initialState) },
                label = "academic tab",
            ) { page ->
                val expanded = if (plan) planRows else if (page == 0) examRows else gradeRows
                val pageState = if (plan) training else if (page == 0) exams else grades
                LazyColumn(
                    modifier = Modifier.fillMaxSize().pageInteraction(page == tab),
                    state = if (page == 0) examScroll else gradeScroll,
                    contentPadding = PaddingValues(
                        start = 16.dp, end = 16.dp, top = 8.dp,
                        bottom = insets.calculateBottomPadding() + 24.dp,
                    ),
                    verticalArrangement = if (plan) Arrangement.Top else Arrangement.spacedBy(12.dp),
                ) {
                    if (pageState.error != null) {
                        item {
                            RecordCard(modifier = if (plan) Modifier.padding(bottom = 12.dp) else Modifier) {
                                Text(pageState.error)
                                pageState.updated?.let { Meta("当前数据更新于 $it") }
                                TopBarAction("重试", enabled = !pageState.loading, onClick = refresh)
                            }
                        }
                    }
                    if (pageState.data == null && pageState.error == null) {
                        item { RecordCard { Meta("正在读取教务数据…") } }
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
                                val searching = query.isNotBlank()
                                val rows = modules.visiblePlanRows(expanded, searching, transitions.keys, window)
                                items(rows, key = { it.key }, contentType = { it.course == null }) { row ->
                                    val motion = row.revealing?.let { transitions[it] }
                                    val modifier = Modifier.branchGuide(row.levels, row.course != null)
                                        .planReveal(motion, row.order)
                                    if (row.course != null) {
                                        CourseCard(row, expanded, modifier)
                                    } else {
                                        ModuleCard(row, expanded, searching, modifier) { toggle(row.section) }
                                    }
                                }
                            }
                        }
                        page == 0 -> exams.data?.let { examList(it, expanded) }
                        else -> grades.data?.let { gradeList(it, expanded) }
                    }
                    pageState.updated?.let { updated ->
                        item(key = "updated") {
                            Meta("教务系统  ·  更新于 $updated", if (plan) Modifier.padding(top = 12.dp) else Modifier)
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

private fun LazyListScope.examList(groups: List<ExamGroup>, expanded: MutableMap<Any, Boolean>) {
    if (groups.isEmpty()) item { RecordCard { Meta("暂无考试安排") } }
    groups.forEach { group ->
        val open = expanded[group.finished] ?: (!group.finished || groups.none { !it.finished && it.entries.isNotEmpty() })
        val name = if (group.finished) "已结束" else "待参加"
        item {
            Row(
                Modifier.fillMaxWidth().clickable { expanded[group.finished] = !open }.padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Heading(name + "  ·  " + group.entries.size + " 场", Modifier.weight(1f))
                TopBarAction(if (open) "收起" else "展开") { expanded[group.finished] = !open }
            }
        }
        if (open) {
            if (group.entries.isEmpty()) item { RecordCard { Meta("暂无" + name + "的考试") } }
            items(group.entries) { exam ->
                RecordCard {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Heading(exam.title, Modifier.weight(1f))
                        Badge(exam.type)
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
            if (group.notes.isNotEmpty()) item {
                RecordCard {
                    Heading("考试须知")
                    group.notes.forEach { Meta(it) }
                }
            }
        }
    }
}

private fun LazyListScope.gradeList(terms: List<GradeTerm>, expanded: MutableMap<Any, Boolean>) {
    if (terms.isEmpty()) item { RecordCard { Meta("暂无已公布的成绩") } }
    terms.forEach { term ->
        val visible = expanded[term.semester] != false
        item {
            Row(
                Modifier.fillMaxWidth().clickable { expanded[term.semester] = !visible }.padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val count = if (term.problem == null) "  ·  " + term.entries.size + " 门" else ""
                Heading(term.name + count, Modifier.weight(1f))
                TopBarAction(if (visible) "收起" else "展开") { expanded[term.semester] = !visible }
            }
        }
        if (!visible) return@forEach
        if (term.entries.isEmpty() || term.problem != null) {
            item { RecordCard { Meta(term.problem ?: "该学期暂无已公布的成绩") } }
        }
        itemsIndexed(term.entries) { index, grade ->
            val gradeKey = listOf(term.semester, index, grade.title, grade.fields["教学班"])
            val open = expanded[gradeKey] == true
            RecordCard(onClick = { expanded[gradeKey] = !open }) {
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
                        grade.points.takeIf { it.isNotBlank() }?.let { "绩点 $it" },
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
private fun Modifier.planReveal(motion: Animatable<Float, AnimationVector1D>?, order: Int): Modifier {
    if (motion == null) return padding(top = 12.dp)
    return clipToBounds().layout { measurable, constraints ->
        val card = measurable.measure(constraints)
        val fraction = planRowFraction(motion.value, order)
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

/** Each flag says whether this level has a following sibling. End the rail at its last node. */
@Composable
private fun Modifier.branchGuide(levels: List<Boolean>, course: Boolean = false): Modifier {
    if (levels.isEmpty()) return this
    val color = MiuixTheme.colorScheme.primary
    val rail = color.copy(alpha = 0.28f)
    val steps = levels.size.coerceAtMost(3)
    return drawBehind {
        val stroke = 1.5.dp.toPx()
        val anchor = 40.dp.toPx()
        val rtl = layoutDirection == LayoutDirection.Rtl
        fun start(dp: Int) = if (rtl) size.width - dp.dp.toPx() else dp.dp.toPx()
        for (i in 0 until steps) {
            val here = i == steps - 1
            val continues = if (here) (i..levels.lastIndex).any { levels[it] } else levels[i]
            if (!continues && !here) continue
            val x = start(i * 20 + 9)
            val bottom = if (continues) size.height else minOf(size.height, anchor)
            drawLine(rail, Offset(x, 0f), Offset(x, bottom), stroke)
            if (here && size.height >= anchor) {
                val point = Offset(x, anchor)
                val appear = ((size.height - anchor) / 16.dp.toPx()).coerceIn(0f, 1f)
                drawLine(rail, point, Offset(start(steps * 20), anchor), stroke, StrokeCap.Round, alpha = appear)
                drawCircle(color, (if (course) 2.dp else 3.5.dp).toPx() * appear, point)
            }
        }
    }.padding(start = (steps * 20).dp)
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
