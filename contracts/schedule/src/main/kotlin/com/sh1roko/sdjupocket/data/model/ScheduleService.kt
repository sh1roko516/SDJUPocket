package com.sh1roko.sdjupocket.data.model

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeParseException

enum class ScheduleOrigin(val title: String) { SCHOOL("教务系统"), MANUAL("手动课表"), ICS("ICS 课表") }

/**
 * 一次课表读取的结果。
 *
 * @param updatedAt 数据写入本地缓存的时间（毫秒）；[fromCache] 为 true 表示本次展示的是缓存
 * @param error 后台刷新失败时的原因（有缓存时只作为小字提示，不阻断展示）
 * @param localRules 手动或 ICS 课表的规则快照。修改规则时创建新的读取结果，不能原地修改列表或周次集合。
 */
data class ScheduleLoadResult(
    val schedule: ScheduleIndex,
    val updatedAt: Long,
    val fromCache: Boolean,
    val error: String? = null,
    val origin: ScheduleOrigin = ScheduleOrigin.SCHOOL,
    val localRules: List<ScheduleRule> = emptyList(),
    val sourceRevision: Long = 0L,
) {
    // Local edits live in this calendar document. Copies get their own index, even at the same revision.
    // School rules can change independently of the document, so always apply the supplied rows there.
    private val localIndex = if (origin == ScheduleOrigin.SCHOOL) null else lazy {
        ScheduleRules(localRules, schedule.semester, schedule.calendar)
    }

    internal fun rulesFor(schoolRules: List<ScheduleRule>) =
        localIndex?.value ?: ScheduleRules(schoolRules, schedule.semester, schedule.calendar)
}

/** A single account's cache. readOnly consumers must not migrate, create accounts or sign in. */
interface ScheduleSource {
    val schoolCalendar: SchoolCalendar get() = SchoolCalendar.Legacy
    suspend fun cached(term: AcademicTerm, readOnly: Boolean): ScheduleLoadResult?
    suspend fun cachedTermKeys(): List<String>
    suspend fun rules(): List<ScheduleRule>
}

fun interface ScheduleRefresh {
    suspend fun refresh(term: AcademicTerm): ScheduleLoadResult
}

interface ScheduleService {
    suspend fun loadCached(term: AcademicTerm): ScheduleLoadResult?
    suspend fun refresh(term: AcademicTerm): ScheduleLoadResult
    suspend fun cachedTermKeys(): List<String>
    suspend fun rules(): List<ScheduleRule>
    suspend fun localWindow(date: LocalDate, includeTomorrow: Boolean = true): ScheduleWindow
    /** A Monday–Sunday grid. A Sunday next-lesson widget may also need the following Monday. */
    suspend fun localWeek(date: LocalDate, includeTomorrow: Boolean = false): ScheduleWindow
}

class ScheduleProjection(result: ScheduleLoadResult, rows: List<ScheduleRule>) {
    val schedule = result.schedule
    val updatedAt = result.updatedAt
    val origin = result.origin
    val rules = result.rulesFor(rows)

    val calendar = schedule.semester.let { semester ->
        val weeks = maxOf(schedule.totalWeeks, rules.lastWeek).coerceAtMost(60)
        if (weeks == semester.teachingWeeks) semester else semester.copy(teachingWeeks = weeks)
    }

    fun covers(date: LocalDate) = calendar.weekOf(date) in 1..calendar.teachingWeeks

    fun entriesOn(date: LocalDate) = rules.entriesOn(schedule, date).sortedBy { it.startTime }
}

/** Keep an unavailable semester distinct from a cached day without classes. */
class ScheduleWindow(
    terms: Map<AcademicTerm, ScheduleProjection>,
    private val unavailable: Set<AcademicTerm> = emptySet(),
    val schoolCalendar: SchoolCalendar = terms.values.firstOrNull()?.schedule?.calendar ?: SchoolCalendar.Legacy,
) {
    private val terms = terms.toMap()

    fun termFor(date: LocalDate): AcademicTerm {
        val nominal = schoolCalendar.current(date)
        if (terms[nominal]?.covers(date) == true) return nominal
        // A weekly query may have loaded several candidates in another day's priority order.
        if (terms.size > 1) {
            schoolCalendar.adjacent(date).firstOrNull { terms[it]?.covers(date) == true }?.let { return it }
        }
        return terms.entries.firstOrNull { it.value.covers(date) }?.key ?: nominal
    }

    fun rulesUnavailable(date: LocalDate) = termFor(date) in unavailable
    operator fun get(date: LocalDate): ScheduleProjection? = terms[termFor(date).takeUnless { it in unavailable }]
    fun entriesOn(date: LocalDate) = get(date)?.entriesOn(date)

    /** Only future starts, in campus time. A class already in progress belongs to the widget's own view. */
    fun nextCourse(now: LocalDateTime, displayable: (String) -> Boolean = String::isNotBlank): ScheduleEntry? {
        val today = now.toLocalDate()
        for (date in listOf(today, today.plusDays(1))) {
            val next = entriesOn(date)?.firstOrNull { entry ->
                if (entry.date != date.toString() || !displayable(entry.name)) return@firstOrNull false
                try {
                    date.atTime(LocalTime.parse(entry.startTime)) > now
                } catch (_: DateTimeParseException) {
                    false
                }
            }
            if (next != null) return next
        }
        return null
    }
}
