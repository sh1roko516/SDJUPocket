package com.sh1roko.sdjupocket.ui.viewmodel

import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.ScheduleLoadResult
import com.sh1roko.sdjupocket.data.model.ScheduleProjection
import com.sh1roko.sdjupocket.data.model.ScheduleRule
import com.sh1roko.sdjupocket.data.repository.LocalSnapshot
import com.sh1roko.sdjupocket.data.repository.SourceEdit
import com.sh1roko.sdjupocket.platform.api.overlapFlags
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import com.sh1roko.sdjupocket.data.model.RuleKind
import com.sh1roko.sdjupocket.data.model.ScheduleOrigin
import com.sh1roko.sdjupocket.data.model.SchoolCalendar
import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.data.repository.ScheduleInventory
import com.sh1roko.sdjupocket.data.repository.ScheduleProvider
import com.sh1roko.sdjupocket.data.repository.ScheduleRevisions
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

internal data class ScheduleMergePreview(
    val total: Int,
    val duplicates: Int,
    val conflicts: Int,
    val missing: List<ScheduleOrigin>,
    val publication: ScheduleRevisions.Change?,
    val rulesVersion: Long?,
)

/** Read exactly one inventory and one rule snapshot. Never query an online provider during preview. */
internal suspend fun ScheduleInventory.preview(
    selection: List<ScheduleOrigin>,
    calendar: SchoolCalendar,
    rows: List<ScheduleRule>,
    publication: ScheduleRevisions.Change?,
    rulesVersion: Long?,
): ScheduleMergePreview {
    val data = providers.apply(this.data, SourceEdit.Arrange(selection))
    val snapshot = LocalSnapshot(revision, data, calendar, providers)
    val missing = if (snapshot.includesSchool && school == null) listOf(ScheduleOrigin.SCHOOL)
        else emptyList()
    val loaded = snapshot.compose(school?.let { ScheduleLoadResult(it, 0L, true) })
        ?: return ScheduleMergePreview(0, 0, 0, missing, publication, rulesVersion)
    val view = ScheduleProjection(loaded, rows)
    var total = 0
    var duplicates = 0
    var conflicts = 0
    for (week in 1..view.calendar.teachingWeeks) {
        currentCoroutineContext().ensureActive()
        for (date in view.calendar.datesOf(week)) {
            val lessons = view.rules.merged?.mergedOn(date)
            if (lessons == null) {
                val entries = view.entriesOn(date)
                total += entries.size
                conflicts += entries.overlapFlags({ it.startTime }, { it.endTime }).count { it }
            } else for (lesson in lessons) {
                total++
                duplicates += lesson.originals.size - 1
                if (lesson.conflict) conflicts++
            }
        }
    }
    return ScheduleMergePreview(total, duplicates, conflicts, missing, publication, rulesVersion)
}

internal data class ScheduleChoice(
    val origin: ScheduleOrigin,
    val summary: String,
    val semester: Semester? = null,
    val count: Int? = null,
    val setup: String? = null,
    val unavailable: String? = null,
    val canRemove: Boolean = false,
    val canReplace: Boolean = false,
) {
    val title get() = origin.title
}

internal data class ScheduleSources(
    val term: AcademicTerm,
    val revision: Long,
    val active: ScheduleOrigin,
    val suggested: Semester,
    val schoolName: String,
    val choices: List<ScheduleChoice>,
    val change: ScheduleRevisions.Change?,
    val order: List<ScheduleOrigin> = listOf(active),
) {
    private fun choice(origin: ScheduleOrigin) = choices.firstOrNull { it.origin == origin }
    val ics get() = choice(ScheduleOrigin.ICS)?.semester
    val icsCount get() = choice(ScheduleOrigin.ICS)?.count ?: 0
    val manualCount get() = choice(ScheduleOrigin.MANUAL)?.count ?: 0
    val schoolCount get() = choice(ScheduleOrigin.SCHOOL)?.count
}

internal fun ScheduleInventory.describe(
    term: AcademicTerm,
    calendar: SchoolCalendar = SchoolCalendar.Legacy,
): ScheduleSources {
    val choices = providers.entries.map { entry ->
        val origin = entry.id
        val local = (entry.provider as? ScheduleProvider.Local)?.read(data)
        val prepared = when (entry.provider) {
            ScheduleProvider.School -> ScheduleChoice(
                origin, school?.let { "已缓存 ${it.size} 次课" } ?: "暂无缓存，选用后可联网刷新",
                school?.let { it.semester.copy(teachingWeeks = it.totalWeeks) }, school?.size,
            )
            ScheduleProvider.Manual -> if (local == null) {
                ScheduleChoice(origin, "创建空课表，按周手动加课", setup = "新建")
            } else {
                val count = local.rules.count { it.enabled && it.kind == RuleKind.Add }
                ScheduleChoice(origin, "已启用 $count 条加课规则", local.semester, count)
            }
            ScheduleProvider.Table -> if (local == null) {
                ScheduleChoice(origin, "从 CSV 表格导入课程，按列匹配内容", setup = "导入")
            } else {
                ScheduleChoice(origin, "已导入 ${local.lessons.size} 次课，换表前请先移除此来源", local.semester, local.lessons.size)
            }
            ScheduleProvider.Ics -> if (local == null) {
                ScheduleChoice(origin, "从 .ics 日历文件导入课程", setup = "导入")
            } else {
                ScheduleChoice(origin, "已导入 ${local.lessons.size} 次课", local.semester, local.lessons.size)
            }
        }
        prepared.copy(
            unavailable = entry.unavailable,
            canRemove = local != null && origin !in data.order,
            canReplace = entry.unavailable == null && local != null && origin == ScheduleOrigin.ICS,
        )
    }.toMutableList()
    // A restored choice can outlive its registration. Keep it visible until explicitly replaced.
    for (selected in data.order) if (choices.none { it.origin == selected }) {
        choices += ScheduleChoice(selected, "", unavailable = "当前学校未提供此来源")
    }
    val available = choices.filter { it.unavailable == null }
    val suggestion = available.firstOrNull { it.origin == data.active }?.semester
        ?: available.firstNotNullOfOrNull { it.semester }
    return ScheduleSources(
        term, revision, data.active,
        suggestion?.takeIf { calendar.containsStart(term, it.firstMonday) && it.teachingWeeks <= 30 }
            ?: calendar.suggested(term).let { it.copy(teachingWeeks = minOf(it.teachingWeeks, 30)) },
        calendar.schoolName, choices, change, data.order,
    )
}

private class CalendarInputError(message: String) : IllegalArgumentException(message)

internal fun readCalendarFile(open: () -> InputStream): String = try {
    open().use { it.readCalendarText() }
} catch (cancelled: java.util.concurrent.CancellationException) {
    throw cancelled
} catch (error: CalendarInputError) {
    throw error
} catch (_: Exception) {
    throw CalendarInputError("无法读取日历文件，请检查文件和访问权限")
}

/** File providers may not report a size. Never read more than the cap plus one byte. */
private fun InputStream.readCalendarText(): String {
    val buffer = ByteArray(1024 * 1024 + 1)
    var size = 0
    while (size < buffer.size) {
        val n = read(buffer, size, buffer.size - size)
        if (n == -1) break
        require(n > 0) { "读取文件失败，请重新选择" }
        size += n
    }
    if (size == buffer.size) throw CalendarInputError("请选择不超过 1 MiB 的 ICS 文件")
    return try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(buffer, 0, size)).toString().removePrefix("\uFEFF")
    } catch (_: CharacterCodingException) {
        throw CalendarInputError("请使用 UTF-8 编码的 ICS 文件")
    }
}
