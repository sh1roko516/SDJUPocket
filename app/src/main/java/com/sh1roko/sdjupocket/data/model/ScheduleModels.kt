package com.sh1roko.sdjupocket.data.model

import java.time.LocalDate
import java.time.YearMonth

/** 教务登录态失效（idToken 过期且无法自动续期） */
class ScheduleAuthExpiredException(message: String) : Exception(message)

/**
 * 一次课表读取的结果。
 *
 * @param updatedAt 数据写入本地缓存的时间（毫秒）；[fromCache] 为 true 表示本次展示的是缓存
 * @param error 后台刷新失败时的原因（有缓存时只作为小字提示，不阻断展示）
 */
data class ScheduleLoadResult(
    val schedule: ScheduleIndex,
    val updatedAt: Long,
    val fromCache: Boolean,
    val error: String? = null,
)

/** 教务接口异常 */
class JwglException(message: String) : Exception(message)

/**
 * 一节课。字段来自 jwgl 的 getSchedules 接口（date -> List<item>），
 * 忽略日期占位，保留带有名称和时间的教学安排。
 */
data class ScheduleEntry(
    /** 上课日期，yyyy-MM-dd */
    val date: String,
    /** 课程名（context） */
    val name: String,
    /** 地点（place，可能为空） */
    val place: String,
    /** 开始时间 HH:mm */
    val startTime: String,
    /** 结束时间 HH:mm */
    val endTime: String,
    /** 教学周（接口 weekIndex） */
    val weekIndex: Int,
    /** 起始节次 1..5（由 startTime 匹配 [TIME_SLOTS] 得到） */
    val slot: Int,
    /** 连续节数（跨节次课程为 2+） */
    val span: Int = 1,
    val originalName: String = name,
    val teacher: String = "",
    val note: String = "",
    val customId: String? = null,
) {
    companion object {
        /** 每日 5 个时段（教务课表口径） */
        val TIME_SLOTS: List<Pair<String, String>> = listOf(
            "08:10" to "09:40",
            "10:00" to "11:30",
            "12:30" to "14:00",
            "14:20" to "15:50",
            "17:30" to "19:05",
        )

        /** 用开始时间匹配节次；匹配不到时退化为 1，保证不丢课 */
        fun slotOf(startTime: String): Int {
            val normalized = startTime.trim().take(5)
            TIME_SLOTS.forEachIndexed { index, (start, _) ->
                if (start == normalized) return index + 1
            }
            return 1
        }

        /** 覆盖 startTime 的节数（endTime 落在后面的时段时返回 >1） */
        fun spanOf(startTime: String, endTime: String): Int {
            val startSlot = slotOf(startTime)
            val normalizedEnd = endTime.trim().take(5)
            var lastSlot = startSlot
            TIME_SLOTS.forEachIndexed { index, (_, end) ->
                val slotNo = index + 1
                if (slotNo >= startSlot && normalizedEnd >= end) lastSlot = maxOf(lastSlot, slotNo)
            }
            return lastSlot - startSlot + 1
        }
    }
}

/** Matches the existing account + term keys in course_cache and backup files. */
data class AcademicTerm(val startYear: Int, val number: Int) {
    init { require(number in 1..2) }
    val key get() = "$startYear-${startYear + 1}-$number"
    val label get() = if (number == 1) "第一学期" else "第二学期"

    val fullLabel get() = "$startYear-${startYear + 1}学年第${number}学期"

    // getSchedules returns a seven-month window, not a single semester.
    val queryMonth: YearMonth get() = if (number == 1) YearMonth.of(startYear, 11)
        else YearMonth.of(startYear + 1, 5)

    companion object {
        private val termKey = Regex("""([0-9]{4})-([0-9]{4})-([12])""")

        private fun parseKey(key: String): AcademicTerm? {
            val (start, end, number) = termKey.matchEntire(key)?.destructured ?: return null
            if (end.toInt() != start.toInt() + 1) return null
            return AcademicTerm(start.toInt(), number.toInt())
        }

        fun choices(current: AcademicTerm, cachedKeys: List<String>): List<AcademicTerm> =
            (cachedKeys.mapNotNull(::parseKey).filter { it.startYear < current.startYear } +
                listOf(current.copy(number = 1), current.copy(number = 2)))
                .distinct().sortedByDescending { it.key }

        // Earlier previews stored only the semester number within the current school year.
        fun restore(current: AcademicTerm, selection: String): AcademicTerm = when (selection) {
            "1", "2" -> current.copy(number = selection.toInt())
            else -> parseKey(selection)?.takeIf { it.startYear <= current.startYear } ?: current
        }

        fun current(today: LocalDate = LocalDate.now()): AcademicTerm = when (today.monthValue) {
            in 9..12 -> AcademicTerm(today.year, 1)
            1 -> AcademicTerm(today.year - 1, 1)
            else -> AcademicTerm(today.year - 1, 2)
        }
    }

    fun containsStart(monday: LocalDate): Boolean = if (number == 1) {
        monday.year == startYear && monday.monthValue in 8..10
    } else {
        monday.year == startYear + 1 && monday.monthValue in 1..4
    }
}

/** The actual teaching calendar is derived from dated records, including empty weeks. */
data class Semester(val firstMonday: LocalDate, val teachingWeeks: Int) {
    init {
        require(firstMonday.dayOfWeek.value == 1 && teachingWeeks in 1..60)
    }

    companion object {
        // Existing offline rules and the original bundled calendar predate multi-term support.
        val Legacy = Semester(LocalDate.of(2026, 9, 14), 18)

        fun startOf(date: LocalDate, week: Int): LocalDate =
            date.minusDays(date.dayOfWeek.value - 1L).minusWeeks(week - 1L)
    }

    /** 某日期属于第几教学周，可超出本学期范围。 */
    fun weekOf(date: LocalDate): Int {
        val days = java.time.temporal.ChronoUnit.DAYS.between(firstMonday, date)
        return Math.floorDiv(days, 7L).toInt() + 1
    }

    /** 第 week 周的周一 */
    fun mondayOf(week: Int): LocalDate = firstMonday.plusWeeks((week - 1).toLong())

    /** 列顺序只由教学周决定，空课日也保留。 */
    fun datesOf(week: Int): List<LocalDate> {
        val monday = mondayOf(week)
        return List(7) { monday.plusDays(it.toLong()) }
    }
}
