package com.sh1roko.sdjupocket.ui.viewmodel

import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.RuleKind
import com.sh1roko.sdjupocket.data.model.ScheduleOrigin
import com.sh1roko.sdjupocket.data.model.Semester
import com.sh1roko.sdjupocket.data.repository.ScheduleInventory
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

internal data class ScheduleSources(
    val term: AcademicTerm,
    val revision: Long,
    val active: ScheduleOrigin,
    val manual: Semester?,
    val manualCount: Int,
    val ics: Semester?,
    val icsCount: Int,
    val suggested: Semester,
    val schoolCount: Int?,
)

internal fun ScheduleInventory.describe(term: AcademicTerm): ScheduleSources {
    val month = if (term.number == 1) LocalDate.of(term.startYear, 9, 1) else LocalDate.of(term.startYear + 1, 2, 15)
    val suggestion = when (data.active) {
        ScheduleOrigin.SCHOOL -> school?.semester
        ScheduleOrigin.MANUAL -> data.manual?.semester
        ScheduleOrigin.ICS -> data.ics?.semester
    } ?: school?.semester ?: data.manual?.semester ?: data.ics?.semester
    return ScheduleSources(
        term, revision, data.active, data.manual?.semester,
        data.manual?.rules.orEmpty().count { it.enabled && it.kind == RuleKind.Add },
        data.ics?.semester, data.ics?.lessons?.size ?: 0,
        suggestion?.takeIf { term.containsStart(it.firstMonday) && it.teachingWeeks <= 30 }
            ?: Semester(month.with(TemporalAdjusters.nextOrSame(DayOfWeek.MONDAY)), 18),
        school?.size,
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
