package com.sh1roko.sdjupocket.ui.screen

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.ScheduleOrigin
import com.sh1roko.sdjupocket.data.model.SchoolCalendar
import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.data.repository.UnreadableCalendar
import com.sh1roko.sdjupocket.features.schedule.IcsPreview
import com.sh1roko.sdjupocket.ui.component.*
import com.sh1roko.sdjupocket.ui.viewmodel.ScheduleMergePreview
import com.sh1roko.sdjupocket.data.repository.ScheduleRevisions
import com.sh1roko.sdjupocket.ui.viewmodel.ScheduleSources
import com.sh1roko.sdjupocket.ui.viewmodel.ScheduleViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun ScheduleSourcesScreen(
    model: ScheduleViewModel, active: Boolean, onBack: () -> Unit, onSaving: (Boolean) -> Unit = {},
) {
    val state by model.uiState.collectAsState()
    // A picker result, a parsed document or a confirmation belongs to exactly one account and term.
    key(model, state.term) { TermSources(model, state.term, active, onBack, onSaving) }
}

private fun Exception.sourceMessage(fallback: String): String {
    if (this is CancellationException) throw this
    return (this as? IllegalArgumentException)?.message?.takeIf { it.isNotBlank() } ?: fallback
}

// Each visit owns a fresh draft, even when the previous visit is still animating out.
private sealed interface SourceEditor {
    class Prepare(val origin: ScheduleOrigin) : SourceEditor
    class Merge : SourceEditor
}

@Composable
private fun TermSources(
    model: ScheduleViewModel, term: AcademicTerm, active: Boolean, onBack: () -> Unit, onSaving: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val stillActive by rememberUpdatedState(active)
    var sources by remember { mutableStateOf<ScheduleSources?>(null) }
    var broken by remember { mutableStateOf<UnreadableCalendar?>(null) }
    var confirmReset by remember { mutableStateOf(false) }
    var readError by remember { mutableStateOf<String?>(null) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var committed by remember { mutableStateOf(false) }
    var editor by remember { mutableStateOf<SourceEditor?>(null) }
    var reload by remember { mutableIntStateOf(0) }

    // The parent owns horizontal back from the source list, including while an origin is switching.
    DisposableEffect(active && saving) {
        if (active && saving) onSaving(true)
        onDispose { onSaving(false) }
    }
    fun refresh() { reload++ }
    LaunchedEffect(active, reload) {
        if (!active) return@LaunchedEffect
        // A quick second visit can reuse a screen that hasn't finished its exit animation.
        sources = null
        editor = null
        committed = false
        readError = null
        broken = null
        confirmReset = false
        saveError = null
        try {
            sources = model.sources(term)
        } catch (e: Exception) {
            broken = e as? UnreadableCalendar
            readError = e.sourceMessage("无法读取本学期的课表来源，请重试。")
        }
    }
    val before = sources
    if (before == null) {
        SubPageScaffold("课表来源", onBack) {
            if (readError == null) QueryPlaceholder("正在读取课表来源…", Modifier.padding(16.dp))
            else SettingsSection(term.fullLabel) {
                SettingsRow("重新读取", subtitle = readError, onClick = if (active && !saving) ::refresh else null)
                if (broken != null) SettingsRow(
                    "重置本地课表", onClick = if (active && !saving) ({ confirmReset = true }) else null,
                )
            }
        }
        val damage = broken
        if (confirmReset && damage != null && active) ActionDialog(
            "重置本学期的本地课表？",
            "这会清除本学期的手动课表、ICS 课表、表格课表及其规则。教务课表不受影响。如有可用的新备份，建议先尝试恢复。",
            "重置", onDismiss = { confirmReset = false },
        ) {
            confirmReset = false
            saving = true
            scope.launch {
                try {
                    model.resetUnreadable(term, damage.revision)
                    refresh()
                } catch (e: Exception) {
                    readError = e.sourceMessage("重置失败，请重新读取")
                } finally {
                    saving = false
                }
            }
        }
        return
    }
    // A successful local write can publish before its saving coroutine resumes. Do not show
    // that publication as a conflict or silently replace an editor opened in another window.
    val changes by model.sourceChanges.collectAsState()
    val stale = !saving && !committed && changes[term] !== before.change
    fun canChange() = stillActive && !saving && !committed && sources === before &&
        model.uiState.value.term == term && model.sourceChanges.value[term] === before.change
    fun save(removing: Boolean = false, change: suspend () -> Unit) {
        if (!canChange()) return
        saving = true
        scope.launch {
            try {
                change()
                committed = true
                if (stillActive && model.uiState.value.term == term) {
                    if (removing) refresh() else onBack()
                }
            } catch (e: Exception) {
                saveError = e.sourceMessage("未能保存课表来源，请检查存储空间后重试。")
            } finally {
                saving = false
            }
        }
    }
    val back: () -> Unit = {
        when {
            saving -> Toast.makeText(context, "正在保存课表，请稍候", Toast.LENGTH_SHORT).show()
            editor != null -> editor = null
            else -> onBack()
        }
    }
    AnimatedDetailPage(
        target = editor, isDetail = { it != null }, previousPage = { null }, label = "schedule source setup",
        retainBase = true, active = active && !saving, onBack = back,
    ) { page ->
        val interactive = active && page == editor && !saving && !committed && !stale
        if (page is SourceEditor.Merge) {
            ScheduleMergeEditor(
                before, interactive, saving, back,
                model.schoolWrites.collectAsState().value[term], model.ruleChanges.collectAsState().value,
                notice = { SourceChangedNotice(stale, editing = true, reload = ::refresh) },
                read = { model.previewSources(before, it) },
                submit = { order, preview -> if (editor === page) save { model.setSources(before, order, preview) } },
            )
        } else if (page == null) {
            SubPageScaffold("课表来源", back) {
                if (saving) QueryPlaceholder("正在保存课表来源…", Modifier.padding(16.dp))
                SourceChangedNotice(stale, editing = false, reload = ::refresh)
                SourceChoices(
                    before, interactive, stale,
                    select = { save { model.selectSource(before, it) } },
                    merge = { if (canChange()) editor = SourceEditor.Merge() },
                    edit = { if (canChange()) editor = SourceEditor.Prepare(it) },
                    remove = { save(removing = true) { model.removeSource(before, it) } },
                )
            }
        } else if (page is SourceEditor.Prepare) {
            val manual = page.origin == ScheduleOrigin.MANUAL
            val initial = before.choices.firstOrNull { it.origin == page.origin }?.semester ?: before.suggested
            var draft by remember { mutableStateOf(initial) }
            val semester = draft
            val settings: @Composable () -> Unit = {
                SemesterSettings(model.calendar, term, semester, interactive) { draft = it }
            }
            if (manual) {
                SubPageScaffold("新建手动课表", back) {
                    SourceChangedNotice(stale, editing = true, reload = ::refresh)
                    settings()
                    SettingsSection("手动课表") {
                        SettingsRow(
                            when {
                                saving -> "正在创建…"
                                before.order.size > 1 -> "创建空课表并加入合并"
                                else -> "创建并使用空课表"
                            },
                            subtitle = "创建后点课表空格，或在「规则」中添加自定义课程。",
                            onClick = if (interactive) ({ save { model.createManual(before, semester) } }) else null,
                        )
                    }
                }
            } else if (page.origin == ScheduleOrigin.TABLE) {
                SubPageScaffold("导入表格课表", back) {
                    SourceChangedNotice(stale, editing = true, reload = ::refresh)
                    settings()
                    val merge = before.order.size > 1
                    RuleHint(
                        if (merge) "将表格加入已有来源的末尾，保留原有排序。可在「合并来源」中调整或移除。"
                        else "导入后使用这份课表，保留原有来源和规则。可在「课表来源」中切换回去或合并显示。"
                    )
                    ScheduleTableImport(
                        semester, interactive,
                        submitLabel = if (merge) "导入并加入合并" else "导入并使用表格课表",
                    ) { rows ->
                        if (editor === page) save { model.importTable(before, semester, rows) }
                    }
                }
            } else {
                IcsImport(
                    before, semester, interactive, saving, back, settings,
                    notice = { SourceChangedNotice(stale, editing = true, reload = ::refresh) },
                    read = { model.previewIcs(term, it, semester) },
                    submit = { save { model.importIcs(before, semester, it) } },
                )
            }
        }
    }
    BackHandler(enabled = active && saving, onBack = back)
    if (active) saveError?.let {
        val message = if (editor == null) it else "$it\n重新读取会丢弃未保存的编辑和导入预览。"
        ActionDialog("操作未完成", message, "重新读取", onDismiss = { saveError = null }, onConfirm = ::refresh)
    }
}

@Composable
private fun SourceChangedNotice(visible: Boolean, editing: Boolean, reload: () -> Unit) {
    SettingsReveal(visible) {
        val onReload = if (editing) {
            confirmAction("重新读取课表来源？", "未保存的编辑和导入预览将被丢弃。", "重新读取", reload)
        } else reload
        AppCard(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
            insideMargin = PaddingValues(0.dp),
        ) {
            SettingNavRow(
                "本学期课表来源已更新",
                if (editing) "当前草稿已保留，重新读取后才能继续编辑。" else "请先读取最新的课表来源。",
                "重新读取", onClick = onReload,
            )
        }
    }
}

private fun Semester.rangeLabel(): String {
    val last = mondayOf(teachingWeeks).plusDays(6)
    return "$firstMonday 至 $last · $teachingWeeks 周"
}

@Composable
private fun SourceChoices(
    sources: ScheduleSources, enabled: Boolean, stale: Boolean,
    select: (ScheduleOrigin) -> Unit, merge: () -> Unit, edit: (ScheduleOrigin) -> Unit, remove: (ScheduleOrigin) -> Unit,
) {
    val merged = sources.order.size > 1
    val canCombine = merged || sources.choices.count { it.setup == null && it.unavailable == null } > 1
    // A stale snapshot stays readable and scrollable until the user reloads it.
    SettingsSection("${sources.schoolName} · ${sources.term.fullLabel}", Modifier.pageInteraction(enabled || stale)) {
        val summary = when {
            merged -> sources.order.joinToString(" → ") { it.title }
            canCombine -> "一起显示多个来源的课程，调整优先级并预览"
            else -> "准备好至少两个来源后，即可合并显示课程"
        }
        if (canCombine && !stale) {
            SettingNavRow("合并来源", summary, if (merged) "管理" else null) { if (enabled) merge() }
        } else SettingsRow("合并来源", Modifier.semantics { disabled() }, subtitle = summary)
        SettingsRowDivider()
        Column(if (merged) Modifier else Modifier.selectableGroup()) {
            sources.choices.forEachIndexed { index, choice ->
                if (index > 0) SettingsRowDivider()
                val origin = choice.origin
                val selected = origin in sources.order
                val reason = choice.unavailable
                val subtitle = buildString {
                    when {
                        selected && merged -> append("优先级 ${sources.order.indexOf(origin) + 1} · ")
                        selected -> append(if (reason == null) "当前使用 · " else "已选择 · ")
                    }
                    append(if (reason == null) choice.summary else "暂不可用，$reason")
                    choice.semester?.let { append("\n").append(it.rangeLabel()) }
                }
                when {
                    reason != null || stale ->
                        SettingsRow(choice.title, Modifier.semantics { disabled() }, subtitle = subtitle)
                    choice.setup != null ->
                        SettingNavRow(choice.title, subtitle, choice.setup) { if (enabled) edit(origin) }
                    merged -> {
                        val useOnly = if (enabled) confirmAction(
                            "仅使用${choice.title}？",
                            "将结束本学期的课表合并。其他来源的课程和规则会保留。",
                            "仅使用",
                        ) { select(origin) } else ({})
                        SettingsRow(choice.title, subtitle = subtitle, trailing = {
                            TopBarAction("仅使用", enabled, onClick = useOnly)
                        })
                    }
                    else -> SettingChoiceRow(choice.title, selected, { if (enabled && !selected) select(origin) }, subtitle)
                }
            }
        }
    }
    if (stale) return
    RuleHint("选择仅对当前账号、学校和学期生效。切换会保留原有课程和规则，读取失败时不会自动换源。")
    if (sources.choices.any { it.origin in sources.order && it.unavailable != null }) {
        RuleHint(
            if (merged) "已保留合并顺序。可在「合并来源」中移除不可用项，或等待恢复。"
            else "已保留你的选择。可切换到其他可用来源，或等待原来源恢复。",
        )
    } else if (sources.active == ScheduleOrigin.MANUAL && !merged) {
        RuleHint("点课表空格或进入「规则」即可添加自定义课程。")
    }
    val replaceable = sources.choices.filter { it.canReplace && it.unavailable == null }
    val removable = sources.choices.filter { it.canRemove && it.origin !in sources.order }
    if (replaceable.isNotEmpty() || removable.isNotEmpty()) {
        SettingsSection("管理本地课表", Modifier.pageInteraction(enabled)) {
            replaceable.forEachIndexed { index, choice ->
                if (index > 0) SettingsRowDivider()
                SettingNavRow("重新导入 ${choice.title}", "确认后会替换本学期的课程，并清空该来源的规则。") {
                    if (enabled) edit(choice.origin)
                }
            }
            removable.forEachIndexed { index, choice ->
                if (replaceable.isNotEmpty() || index > 0) SettingsRowDivider()
                val ask = if (enabled) confirmAction(
                    "删除${choice.title}？",
                    "将永久删除${sources.term.fullLabel}的${choice.title}和对应的全部规则。其他来源不受影响。",
                    "删除",
                ) { remove(choice.origin) } else ({})
                SettingActionRow(choice.title, ask, danger = true, trailingText = "删除")
            }
        }
    }
    if (merged) RuleHint("要删除参与合并的本地课表，请先从合并中移除并保存。")
    else if (sources.active != ScheduleOrigin.SCHOOL) RuleHint("要删除正在使用的本地课表，请先切换到其他来源。")
}

@Composable
private fun ScheduleMergeEditor(
    sources: ScheduleSources, enabled: Boolean, saving: Boolean, back: () -> Unit,
    publication: ScheduleRevisions.Change?, rulesVersion: Long,
    notice: @Composable () -> Unit, read: suspend (List<ScheduleOrigin>) -> ScheduleMergePreview,
    submit: (List<ScheduleOrigin>, ScheduleMergePreview) -> Unit,
) {
    val options = remember(sources) {
        sources.choices.associate {
            it.origin to SourceOption(
                it.title, if (it.origin == ScheduleOrigin.SCHOOL) "预览使用本机缓存的教务课表" else it.summary,
                it.unavailable ?: it.setup?.let { action -> "请先返回「课表来源」$action" },
            )
        }
    }
    var draft by remember(sources) { mutableStateOf(sources.order) }
    val order = draft
    val valid = order.isNotEmpty() && order.all { it in options && options[it]?.unavailable == null }
    var retry by remember(order) { mutableIntStateOf(0) }
    // Changing order immediately invalidates both the visible totals and permission to save.
    val school = if (ScheduleOrigin.SCHOOL in order) publication to rulesVersion else null
    var preview by remember(order, retry, school) { mutableStateOf<ScheduleMergePreview?>(null) }
    var error by remember(order, retry, school) { mutableStateOf<String?>(null) }
    LaunchedEffect(order, retry, enabled, school) {
        if (!enabled || !valid || preview != null || error != null) return@LaunchedEffect
        delay(120)
        try {
            preview = read(order)
        } catch (e: Exception) {
            error = e.sourceMessage("无法预览本学期的课程，请重试。")
        }
    }
    val result = preview
    val ready = enabled && valid && result != null && order != sources.order
    val apply: () -> Unit = { if (ready && order == draft) submit(order, result) }
    val save = if (ready && order.size == 1 && sources.order.size > 1) {
        confirmAction("仅使用${order.single().title}？", "这将结束合并，其他来源的课程和规则会保留。", "仅使用", apply)
    } else apply
    InkScaffold("合并来源", back, actions = {
        TopBarAction(if (saving) "保存中" else "保存", enabled = ready, busy = saving, onClick = save)
    }) { insets ->
        InkScrollPane(insets, Modifier.pageWidth(), header = notice) { padding ->
            val scroll = rememberScrollState()
            Column(Modifier.verticalScroll(scroll).padding(padding).padding(bottom = 24.dp)) {
                RuleHint("拖动或点按右侧手柄排序，排在前面的来源优先。至少保留一项，移除不会删除课程。点「保存」后生效。")
                SourceOrderPicker(order, options, { it.name }, scroll, padding, enabled) { next ->
                    if (enabled && draft == order && next.isNotEmpty()) draft = next
                }
                SettingsSection(
                    "${sources.term.fullLabel} · 预览",
                    Modifier.animateContentSize().semantics { liveRegion = LiveRegionMode.Polite },
                ) {
                    when {
                        !valid -> SettingsRow("有来源暂不可用", subtitle = "请先移除不可用项，或等待恢复后重新读取。")
                        result != null -> ScheduleMergeSummary(result)
                        error != null && enabled -> SettingNavRow("重新预览", subtitle = error) { retry++ }
                        enabled -> SettingsRow("正在预览…")
                        else -> SettingsRow("暂无预览")
                    }
                }
                RuleHint("按实际日期对齐课程。不同来源在同一天的课程名称、时间和地点均相同时只显示一次，时间冲突的不同课程会同时保留。")
            }
        }
    }
}

@Composable
private fun ScheduleMergeSummary(result: ScheduleMergePreview) {
    val missing = result.missing.joinToString("、") { it.title }
    SettingsRow(
        if (missing.isEmpty()) "共 ${result.total} 次课" else "本地可预览 ${result.total} 次课",
        subtitle = buildString {
            append("已合并 ${result.duplicates} 次重复课程，${result.conflicts} 次课存在时间冲突。")
            if (missing.isNotEmpty()) append("\n${missing}暂无缓存，联网刷新后再计入。")
        },
    )
}

@Composable
private fun SemesterSettings(
    school: SchoolCalendar, term: AcademicTerm, semester: Semester, enabled: Boolean, update: (Semester) -> Unit,
) {
    val first = semester.firstMonday
    val weeks = semester.teachingWeeks
    SettingsSection(term.fullLabel) {
        SemesterStep("第一周周一", first.toString()) {
            TopBarAction("提前", enabled && school.containsStart(term, first.minusWeeks(1))) {
                update(semester.copy(firstMonday = first.minusWeeks(1)))
            }
            TopBarAction("推后", enabled && school.containsStart(term, first.plusWeeks(1))) {
                update(semester.copy(firstMonday = first.plusWeeks(1)))
            }
        }
        SettingsRowDivider()
        SemesterStep("教学周数 · $weeks 周", "至 ${semester.mondayOf(weeks).plusDays(6)}") {
            TopBarAction("减一", enabled && weeks > 1) { update(semester.copy(teachingWeeks = weeks - 1)) }
            TopBarAction("加一", enabled && weeks < 30) { update(semester.copy(teachingWeeks = weeks + 1)) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SemesterStep(label: String, value: String, actions: @Composable RowScope.() -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
            Text(label, style = MiuixTheme.textStyles.body1)
            Text(value, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
        Row(content = actions)
    }
}

// Re-selecting the same URI must read fresh bytes, even if the provider kept the document ID.
private class IcsDocument(val uri: Uri)

@Composable
private fun IcsImport(
    sources: ScheduleSources, semester: Semester, enabled: Boolean, saving: Boolean, back: () -> Unit,
    settings: @Composable () -> Unit, notice: @Composable () -> Unit,
    read: suspend (Uri) -> IcsPreview, submit: (IcsPreview) -> Unit,
) {
    val context = LocalContext.current
    var picking by remember(enabled) { mutableStateOf(false) }
    var document by remember { mutableStateOf<IcsDocument?>(null) }
    var preview by remember(document, semester) { mutableStateOf<IcsPreview?>(null) }
    var error by remember(document, semester) { mutableStateOf<String?>(null) }
    var confirming by remember(document, semester, enabled) { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (picking && enabled && uri != null) document = IcsDocument(uri)
        picking = false
    }
    LaunchedEffect(document, semester, enabled) {
        val file = document ?: return@LaunchedEffect
        if (!enabled || preview != null) return@LaunchedEffect
        // Group successive week adjustments into one read. The old preview is already gone.
        delay(180)
        try {
            preview = read(file.uri)
        } catch (e: Exception) {
            error = e.sourceMessage("无法读取日历文件，请检查文件内容和访问权限后重新选择。")
        }
    }
    val result = preview
    val ready = enabled && !picking && !result?.lessons.isNullOrEmpty()
    InkScaffold("导入 ICS", back, actions = {
        TopBarAction(if (saving) "导入中" else "导入", enabled = ready, busy = saving) { confirming = true }
    }) { insets ->
        InkScrollPane(insets, Modifier.pageWidth(), header = notice) { padding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 24.dp),
            ) {
                item { settings() }
                item {
                    SettingsSection("日历文件") {
                        SettingNavRow(
                            if (document == null) "选择 .ics 文件" else "重新选择 .ics 文件",
                            "请选择 1 MiB 以内的 UTF-8 日历文件。只导入教学周内的课程，调整日期或周数后会重新预览。",
                        ) {
                            if (enabled && !picking) {
                                picking = true
                                try {
                                    picker.launch(arrayOf("text/calendar", "application/ics", "text/plain", "application/octet-stream"))
                                } catch (_: Exception) {
                                    picking = false
                                    Toast.makeText(context, "无法打开文件选择器，请检查系统文件应用。", Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                    }
                    if (error != null) RuleHint(error.orEmpty())
                    else if (enabled && document != null && result == null) QueryPlaceholder("正在读取课程…", Modifier.padding(16.dp))
                    if (result != null) {
                        SettingsSection("导入预览") {
                            SettingsRow(
                                "可导入 ${result.lessons.size} 次课 · 跳过 ${result.skipped} 个日程 · 去重 ${result.duplicates} 次课",
                                subtitle = when {
                                    result.lessons.isEmpty() -> "请检查教学周范围或重新选择文件。"
                                    sources.ics != null -> "确认导入后将替换本学期的 ICS 课表并清空原有 ICS 规则。"
                                    else -> "核对下方课程，点右上角「导入」确认使用。"
                                },
                            )
                        }
                    }
                }
                items(result?.lessons.orEmpty()) { lesson ->
                    AppCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 8.dp), insideMargin = PaddingValues(0.dp)) {
                        SettingsRow(
                            lesson.name,
                            subtitle = "${lesson.date}  ${ruleDays[lesson.date.dayOfWeek.value - 1]} · 第${semester.weekOf(lesson.date)}周\n" +
                                "${lesson.start} – ${lesson.end} · ${lesson.place.ifBlank { "未填写地点" }}",
                        )
                    }
                }
            }
        }
    }
    if (confirming && ready) {
        val replace = sources.ics != null
        ActionDialog(
            if (replace) "替换并使用 ICS 课表？" else "导入并使用 ICS 课表？",
            "${sources.term.fullLabel}，从 ${semester.firstMonday} 起共 ${semester.teachingWeeks} 周，导入 ${result.lessons.size} 次课。\n" +
                (if (replace) "原 ICS 课表的 ${sources.icsCount} 次课和全部规则将被清除，无法撤销。" else "") +
                (if (sources.order.size > 1) "导入后将参与合并，原有来源顺序不变。" else "") +
                "手动课表和教务缓存不受影响。",
            if (replace) "替换" else "导入",
            onDismiss = { confirming = false },
        ) {
            confirming = false
            submit(result)
        }
    }
}
