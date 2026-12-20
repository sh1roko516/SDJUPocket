package com.sh1roko.sdjupocket.data.remote.elec

import com.sh1roko.sdjupocket.data.model.ElecReading
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.max

/** 抄表读数与接口剩余电量之间允许的差值下限（度）；差值随最近一天的用量放宽 */
private const val BALANCE_TOLERANCE_KWH = 10.0

/**
 * 抄表记录当时的剩余电量。接口返回的 restElecDegree 等于「总电量 zdl − 已用电量 yydl」
 * （见 docs/API-NOTES-elec.md 的样例），所以每条记录都能直接给出当天的剩余电量，中间充过值的日子也对得上。
 * 读数缺失或不合理时返回 null。
 */
internal fun meterBalance(point: ElecFlowPoint): Double? {
    val total = point.totalReading
    val used = point.usedReading
    return if (total.isFinite() && used.isFinite() && total > 0.0 && used >= 0.0 && total >= used) total - used else null
}

/**
 * 最近一条记录算出的剩余电量要和接口此刻返回的对得上（差值不超过几天的用量），才信任抄表读数；
 * 对不上时按「读数含义不同」处理，不把它当余额用。
 */
internal fun meterBalancesTrusted(points: Collection<ElecFlowPoint>, remaining: Double): Boolean {
    val latest = points.maxByOrNull { it.date } ?: return false
    val balance = meterBalance(latest) ?: return false
    return abs(balance - remaining) <= max(BALANCE_TOLERANCE_KWH, latest.yesterdayUsage * 3.0)
}

/**
 * 把最近几个月的抄表记录变成每日读数（按日期升序，最后一条是今天）。
 *
 * 信任抄表读数时每天带自己的剩余电量；否则只把接口此刻的剩余电量写到今天，
 * 再沿着连续有记录的日子往前累加推算，断一天就推不出来。
 */
internal fun buildElecReadings(
    roomNo: String,
    today: LocalDate,
    remaining: Double,
    points: Collection<ElecFlowPoint>,
    trustMeter: Boolean = meterBalancesTrusted(points, remaining),
): List<ElecReading> {
    val todayKey = today.toString()
    val all = points.sortedBy { it.date }
    val usageByMeterDate = all.filter { it.yesterdayUsage.isFinite() && it.yesterdayUsage >= 0 }.associate { it.date to it.yesterdayUsage }
    val readings = ArrayList<ElecReading>(all.size + 1)
    for (point in all) {
        if (point.date >= todayKey) continue
        readings += ElecReading(
            roomId = roomNo,
            date = point.date,
            yesterdayUsage = point.yesterdayUsage,
            balance = if (trustMeter) {
                meterBalance(point)
            } else {
                chainedBalance(point.date, today, remaining, usageByMeterDate)
            },
        )
    }
    readings += ElecReading(roomId = roomNo, date = todayKey, yesterdayUsage = usageByMeterDate[todayKey] ?: -1.0, balance = remaining)
    return readings
}

/** 从今天往前逐日累加，算出 [date] 那天的剩余电量 */
private fun chainedBalance(date: String, today: LocalDate, remaining: Double, usageByMeterDate: Map<String, Double>): Double? {
    var balance = remaining
    var day = today
    while (true) {
        balance += usageByMeterDate[day.toString()] ?: return null
        day = day.minusDays(1)
        val previous = day.toString()
        if (!usageByMeterDate.containsKey(previous)) return null
        if (previous == date) return balance
    }
}
