package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.runtime.Composable
import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.features.schedule.ImportedLesson
import com.sh1roko.sdjupocket.platform.runtime.TableField
import com.sh1roko.sdjupocket.platform.runtime.TableRow

internal val scheduleTableFields = listOf(
    TableField("name", "课程名称", aliases = listOf("课程", "课程名", "名称")),
    TableField("date", "日期", aliases = listOf("上课日期")),
    TableField("start", "开始时间", aliases = listOf("上课时间", "开始")),
    TableField("end", "结束时间", aliases = listOf("下课时间", "结束")),
    TableField("place", "地点", required = false, aliases = listOf("教室", "上课地点")),
)

internal fun Semester.tableLesson(row: TableRow): ImportedLesson {
    val date = row.date()
    val start = row.time("start")
    val end = row.time("end")
    require(date >= firstMonday && date < mondayOf(teachingWeeks + 1)) { "上课日期超出教学周，请检查开学日期和周数" }
    require(start < end) { "结束时间应晚于开始时间，且在同一天" }
    return ImportedLesson(date, row["name"], row["place"], start, end)
}

@Composable
internal fun ScheduleTableImport(
    semester: Semester, enabled: Boolean, submitLabel: String, localMode: Boolean = false,
    submit: (List<ImportedLesson>) -> Unit,
) {
    RuleHint("每行一次课，需含课程名称、日期、开始时间、结束时间，地点选填。日期须在本学期内。")
    TableImport(
        target = "schedule", revision = Unit, previewRevision = semester, enabled = enabled, fields = scheduleTableFields,
        decode = semester::tableLesson,
        describe = { "${it.name} · ${it.date} · ${it.start}–${it.end}" + if (it.place.isBlank()) "" else " · ${it.place}" },
        submitLabel = submitLabel, localMode = localMode, submit = submit,
    )
}
