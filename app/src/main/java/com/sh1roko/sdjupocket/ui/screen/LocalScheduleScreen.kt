package com.sh1roko.sdjupocket.ui.screen

import android.app.DatePickerDialog
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.data.local.OverviewOption
import com.sh1roko.sdjupocket.data.local.OverviewOptions
import com.sh1roko.sdjupocket.data.model.*
import com.sh1roko.sdjupocket.features.schedule.IcsImport
import com.sh1roko.sdjupocket.features.schedule.IcsPreview
import com.sh1roko.sdjupocket.localmode.LocalSchedule
import com.sh1roko.sdjupocket.localmode.LocalScheduleStore
import com.sh1roko.sdjupocket.localmode.localCalendar
import com.sh1roko.sdjupocket.ui.component.*
import com.sh1roko.sdjupocket.ui.theme.TabScheduleIcon
import com.sh1roko.sdjupocket.ui.viewmodel.CourseDay
import com.sh1roko.sdjupocket.ui.viewmodel.ScheduleUiState
import com.sh1roko.sdjupocket.ui.viewmodel.readCalendarFile
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Text

@Composable
internal fun rememberLocalSchedule(): LocalSchedule? {
    val store = LocalScheduleStore.get(LocalContext.current)
    LaunchedEffect(store) { withContext(Dispatchers.IO) { store.load() } }
    return store.state.collectAsState().value
}

@Composable
internal fun LocalScheduleCard(onOpen: () -> Unit) {
    val data = rememberLocalSchedule()
    if (data?.semester == null) {
        OverviewCard("本地课表", TabScheduleIcon, onOpen) {
            if (data == null) LoadingHint("正在读取课表")
            else OverviewDetail(data.error ?: "设置开学日期，手动添加课程或导入 ICS 日历、CSV 表格")
        }
        return
    }
    val clock = rememberCampusClock(true)
    val zone = ZoneId.systemDefault()
    val today = clock.value.atZone(zone).toLocalDate()
    val day = remember(data, today) { CourseDay(entries = data.entries(today)) }
    // Large imported calendars keep the full count and next lesson, but not thousands of rows.
    val options = OverviewOptions().set(OverviewOption.Courses, day.entries.size <= 6)
    TodayScheduleCard(day, clock, options, onOpen, zone = zone)
}

// Keep large ICS previews in the window, never in Android's saved-state bundle.
// A change from a second window invalidates both editors.
internal class LocalScheduleDraft : ViewModel() {
    private var source: LocalSchedule? = null
    private var pending = Edits()

    class Edits {
        val editor = mutableStateOf<ScheduleRule?>(null)
        val preview = mutableStateOf<IcsPreview?>(null)
    }

    fun bind(schedule: LocalSchedule): Edits {
        if (source !== schedule) {
            source = schedule
            pending = Edits()
        }
        return pending
    }
}

@Composable
internal fun LocalScheduleScreen(back: () -> Unit) {
    val context = LocalContext.current
    val store = LocalScheduleStore.get(context)
    val scope = rememberCoroutineScope()
    val schedule = rememberLocalSchedule()
    var busy by remember(schedule) { mutableStateOf(false) }
    val exit = { if (!busy) back() }
    BackHandler(onBack = exit)
    if (schedule == null || schedule.error != null) {
        SubPageScaffold("本地课表", exit) {
            if (schedule == null) LoadingHint("正在读取课表", Modifier.padding(16.dp))
            else SettingsSection("课表文件") {
                SettingNavRow("重新读取", schedule.error) { scope.launch(Dispatchers.IO) { store.load() } }
            }
        }
        return
    }
    val now by rememberCampusClock(true)
    val today = now.atZone(ZoneId.systemDefault()).toLocalDate()
    val term = schedule.semester
    var week by rememberSaveable(term?.firstMonday?.toString(), term?.teachingWeeks) {
        mutableIntStateOf(if (term == null) 1 else term.weekOf(today).takeIf { it in 1..term.teachingWeeks } ?: 1)
    }
    fun message(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    // Discard editors tied to an older snapshot if a second window saves.
    key(schedule) {
        fun save(create: () -> LocalSchedule) {
            if (busy) return
            busy = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { store.save(schedule, create()) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    message("课表已变化或无法写入，请检查存储空间和课程数量后重试")
                } finally {
                    busy = false
                }
            }
        }

        var settings by rememberSaveable { mutableStateOf(term == null) }
        var all by rememberSaveable { mutableStateOf(false) }
        var importingTable by remember { mutableStateOf(false) }
        val drafts = viewModel<LocalScheduleDraft>()
        val draft = remember(schedule, drafts) { drafts.bind(schedule) }
        var editor by draft.editor
        var preview by draft.preview
        val importScope = rememberCoroutineScope()
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null || term == null || busy) return@rememberLauncherForActivityResult
            busy = true
            importScope.launch {
                try {
                    preview = withContext(Dispatchers.IO) {
                        val text = readCalendarFile {
                            require(uri.scheme == "content")
                            checkNotNull(context.contentResolver.openInputStream(uri))
                        }
                        IcsImport.parse(text, term, localCalendar())
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IllegalArgumentException) {
                    message(e.message ?: "日历文件无效")
                } catch (_: Exception) {
                    message("无法读取日历文件")
                } finally {
                    busy = false
                }
            }
        }
        val pending = preview
        val edit = editor
        when {
            term == null || settings -> {
                val close = { if (term == null) exit() else if (!busy) settings = false }
                BackHandler(onBack = close)
                TermSettings(schedule, today, busy, close) { next -> save { schedule.moveTo(next) } }
            }
            importingTable -> {
                val close = { if (!busy) importingTable = false }
                BackHandler(onBack = close)
                SubPageScaffold("导入表格课表", close) {
                    RuleHint("${term.firstMonday} 起 · 共 ${term.teachingWeeks} 周。表格与现有课程一起显示，和 ICS 完全相同的课次只显示一次。")
                    ScheduleTableImport(term, !busy, "导入并显示", localMode = true) { rows ->
                        save { schedule.importTable(rows) }
                    }
                }
            }
            pending != null -> {
                val close = { if (!busy) preview = null }
                BackHandler(onBack = close)
                LocalCalendarPreview(pending, schedule.imported.size, busy, close) {
                    save { schedule.withCalendar(pending.lessons) }
                }
            }
            edit != null -> {
                var deleting by remember { mutableStateOf(false) }
                val close = { if (!busy) editor = null }
                BackHandler(onBack = close)
                val state = remember(schedule) {
                    ScheduleUiState(
                        loaded = true, rulesReady = true, schedule = schedule.index, rules = schedule.rules,
                        origin = ScheduleOrigin.MANUAL, term = schedule.index.calendar.current(term.firstMonday),
                    )
                }
                ScheduleRuleEditor(
                    edit, state, week, busy, schedule.courses.find { it.customId == edit.customId },
                    onBack = close, onSave = { save { schedule.replace(it) } }, onRemove = { deleting = true },
                )
                if (deleting) ActionDialog(
                    "删除这门课程？", "将删除「${edit.name}」在所选全部教学周的安排。", "删除",
                    onDismiss = { deleting = false }, enabled = !busy,
                ) { save { schedule.remove(edit.customId) } }
            }
            all -> {
                val close = { all = false }
                BackHandler(onBack = close)
                InkScaffold("全部手动课程", close) { insets ->
                    LazyColumn(contentPadding = insets) {
                        items(schedule.courses, key = { it.customId }) { course ->
                            LocalLessonRow(course.name, course.rangeText() + if (course.enabled) "" else " · 已停用") {
                                editor = course
                            }
                        }
                    }
                }
            }
            else -> LocalScheduleAgenda(
                schedule, term, week.coerceIn(1, term.teachingWeeks), today, busy, exit,
                select = { week = it }, settings = { settings = true }, showAll = { all = true },
                importCalendar = {
                    try {
                        picker.launch(arrayOf("text/calendar", "application/ics", "text/plain", "application/octet-stream"))
                    } catch (_: Exception) {
                        message("无法打开文件选择器")
                    }
                },
                clear = { save { schedule.withCalendar(emptyList()) } },
                importTable = { importingTable = true },
                showTable = { enabled -> save { schedule.showTable(enabled) } },
                removeTable = { save { schedule.removeTable() } },
                edit = { editor = it },
            )
        }
    }
}

@Composable
private fun TermSettings(
    data: LocalSchedule, today: LocalDate, busy: Boolean, back: () -> Unit, apply: (Semester) -> Unit,
) {
    val current = data.semester
    var monday by rememberSaveable { mutableStateOf((current?.firstMonday ?: Semester.startOf(today, 1)).toString()) }
    var weeks by rememberSaveable { mutableIntStateOf(current?.teachingWeeks ?: 18) }
    val term = Semester(LocalDate.parse(monday), weeks)
    val fits = remember(data, term) { data.canUse(term) }
    val context = LocalContext.current
    var picking by remember { mutableStateOf(false) }
    if (picking) DisposableEffect(context) {
        val date = term.firstMonday
        val picker = DatePickerDialog(context, { _, year, month, day ->
            monday = Semester.startOf(LocalDate.of(year, month + 1, day), 1).toString()
        }, date.year, date.monthValue - 1, date.dayOfMonth)
        picker.setOnDismissListener { picking = false }
        picker.show()
        onDispose { picker.dismiss() }
    }
    InkScaffold(if (current == null) "创建本地课表" else "调整学期", back, actions = {
        TopBarAction("保存", enabled = fits && term != current, busy = busy) { apply(term) }
    }) { insets ->
        PageContent(insets = insets, contentPadding = PaddingValues(bottom = 24.dp)) {
            SettingsSection("教学日历") {
                SettingNavRow("第一周的周一", "选择开学日期后自动对齐到当周周一", monday) { picking = true }
                SettingsRowDivider()
                SettingsRow("教学周数", trailing = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TopBarAction("−", enabled = weeks > 1) { weeks-- }
                        Text("$weeks 周")
                        TopBarAction("+", enabled = weeks < 30) { weeks++ }
                    }
                })
                SettingsRowDivider()
                SettingValueRow("最后一天", term.mondayOf(weeks).plusDays(6).toString())
            }
            if (!fits) RuleHint("请保留全部课程所在的教学周和日历日期，或先移除超出范围的课程。")
            RuleHint(if (current == null) "本地课表仅保存在本设备，使用设备时区。登录后不会同步到校园账号。"
                else "手动课程随教学周移动，导入的日历和表格课程保留原日期。")
        }
    }
}
