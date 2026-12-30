package com.sh1roko.sdjupocket.data.mapping

import com.sh1roko.sdjupocket.contracts.academic.Exam
import com.sh1roko.sdjupocket.contracts.academic.ExamGroup
import com.sh1roko.sdjupocket.contracts.academic.byExamStatus
import com.sh1roko.sdjupocket.data.local.db.ExamKey
import com.sh1roko.sdjupocket.data.local.db.ExamTables
import com.sh1roko.sdjupocket.data.local.db.FileExam
import com.sh1roko.sdjupocket.platform.api.ProviderPlan
import com.sh1roko.sdjupocket.platform.runtime.TableField
import com.sh1roko.sdjupocket.platform.runtime.TableRow
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

internal val examTableFields = listOf(
    TableField("name", "考试名称", aliases = listOf("考试", "考试名", "名称", "课程名称")),
    TableField("date", "日期", aliases = listOf("考试日期")),
    TableField("start", "开始时间", aliases = listOf("开始", "开考时间")),
    TableField("end", "结束时间", aliases = listOf("结束", "交卷时间")),
    TableField("place", "地点", false, listOf("教室", "考试地点", "考场")),
    TableField("type", "类型", false, listOf("考试类型")),
    TableField("seat", "座位号", false, listOf("座号", "座位", "座位号码", "座次")),
)

internal fun fileExam(row: TableRow) = FileExam(
    row["name"], row.date(), row.time("start"), row.time("end"), row["place"], row["type"], row["seat"],
)

private val datePattern = Regex("""(\d{4})[-/.年](\d{1,2})[-/.月](\d{1,2})""")
private val timePattern = Regex("""(\d{1,2})[:：](\d{2})""")

internal class ExamTime(val start: LocalDateTime, val end: LocalDateTime)

/** Keep the legacy card's undated and time-pending ordering, but never match those by title alone. */
internal fun Exam.timing(): ExamTime {
    val date = datePattern.find(time)?.groupValues?.let {
        runCatching { LocalDate.of(it[1].toInt(), it[2].toInt(), it[3].toInt()) }.getOrNull()
    } ?: return ExamTime(LocalDateTime.MAX, LocalDateTime.MAX)
    val times = timePattern.findAll(time).mapNotNull {
        runCatching { LocalTime.of(it.groupValues[1].toInt(), it.groupValues[2].toInt()) }.getOrNull()
    }.take(2).toList()
    return ExamTime(date.atTime(times.firstOrNull() ?: LocalTime.MAX), date.atTime(times.getOrNull(1) ?: LocalTime.MAX))
}

private enum class Origin { School, File }
private val orderedSources = ProviderPlan(listOf(Origin.School, Origin.File))
private class Slot(val exam: Exam, val key: ExamKey, val start: LocalDateTime, val finished: Boolean)

private fun FileExam.slot(now: LocalDateTime): Slot {
    val fields = buildMap {
        if (seat.isNotBlank()) put("座位号", seat)
        put("来源", "本地表格")
    }
    return Slot(Exam(name, type, time, place, fields), key, date.atTime(start), !date.atTime(end).isAfter(now))
}

internal class ExamProjection(val groups: List<ExamGroup>?, val files: Int, val hidden: Int)

/** Cross-source matches are resolved at display time only. A later refresh can uncover a local row. */
internal fun projectExams(
    school: List<ExamGroup>?,
    files: ExamTables,
    now: LocalDateTime,
): ExamProjection {
    val local = files.batches.filter { it.enabled }.flatMap { it.entries }.map { it.slot(now) }
    if (local.isEmpty()) return ExamProjection(school, 0, 0)
    val official = school.orEmpty().flatMap { group ->
        group.entries.map { exam ->
            val start = exam.timing().start
            Slot(exam, ExamKey(exam.title, start.toLocalDate(), start.toLocalTime()), start, group.finished)
        }
    }
    val visible = orderedSources.merge({ if (it == Origin.School) official else local }, Slot::key)
    val count = visible.size - official.size
    if (count == 0) return ExamProjection(school, 0, local.size)
    val byStatus = visible.map { it.preferred.value }.groupBy { it.finished }
    val original = school.orEmpty().byExamStatus().associateBy { it.finished }
    val groups = listOf(false, true).mapNotNull { finished ->
        val group = original[finished]
        val entries = byStatus[finished] ?: return@mapNotNull group
        if (entries.size == group?.entries?.size) return@mapNotNull group
        val sorted = if (finished) entries.sortedByDescending { it.start } else entries.sortedBy { it.start }
        ExamGroup(finished, sorted.map { it.exam }, group?.notes.orEmpty())
    }
    return ExamProjection(groups, count, local.size - count)
}
