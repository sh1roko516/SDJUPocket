package com.sh1roko.sdjupocket.data.model

import java.time.LocalDate

/** 教务登录态失效（idToken 过期且无法自动续期） */
class ScheduleAuthExpiredException(message: String) : Exception(message)

/**
 * 一次课表读取的结果。
 *
 * @param updatedAt 数据写入本地缓存的时间（毫秒）；[fromCache] 为 true 表示本次展示的是缓存
 * @param error 后台刷新失败时的原因（有缓存时只作为小字提示，不阻断展示）
 */
data class ScheduleLoadResult(
    val entries: List<ScheduleEntry>,
    val updatedAt: Long,
    val fromCache: Boolean,
    val error: String? = null,
)

/** 教务接口异常 */
class JwglException(message: String) : Exception(message)

/**
 * 一节课。字段来自 jwgl 的 getSchedules 接口（date -> List<item>），
 * 只保留 type=1 且有课程名的条目。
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
) {
    val dateValue: LocalDate get() = LocalDate.parse(date)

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

        /** 周一到周五的列数；这些列始终显示，周末列按有无课程决定 */
        const val WEEKDAY_COUNT = 5

        /**
         * 课表网格要显示的星期列（0 = 周一）。周一至周五即使没课也保留，周六、周日只在当天有课时才显示，
         * 避免整列空白占掉宽度。
         */
        fun visibleWeekDays(weekEntries: List<ScheduleEntry>, monday: LocalDate): List<Int> {
            val daysWithClass = weekEntries.mapTo(HashSet()) { it.dateValue }
            return (0 until 7).filter { index ->
                index < WEEKDAY_COUNT || monday.plusDays(index.toLong()) in daysWithClass
            }
        }
    }
}

/** 学期常量：第 1 教学周周一 = 2026-09-14，共 18 教学周 */
object Semester {
    val firstMonday: LocalDate = LocalDate.of(2026, 9, 14)
    const val TOTAL_WEEKS = 18

    /** 某日期属于第几教学周（可能 <1 或 >18） */
    fun weekOf(date: LocalDate): Int {
        val days = java.time.temporal.ChronoUnit.DAYS.between(firstMonday, date)
        return Math.floorDiv(days, 7L).toInt() + 1
    }

    /** 第 week 周的周一 */
    fun mondayOf(week: Int): LocalDate = firstMonday.plusWeeks((week - 1).toLong())
}
