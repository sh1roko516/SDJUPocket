package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.model.ElecReading
import com.sh1roko.sdjupocket.data.model.ElectricityHistory
import java.time.LocalDate

/**
 * 同一房间按抄表日升序的原始流水（含旧缓存、补录和备份）。余额属于抄表日，
 * yestdayusage 和相邻读数之间的消耗属于前一天。只在这里转换一次。
 */
internal fun dailyElectricityUsage(readings: List<ElecReading>): Map<String, Double> {
    val result = LinkedHashMap<String, Double>(readings.size)
    for ((index, reading) in readings.withIndex()) {
        val day = LocalDate.parse(reading.date).minusDays(1)
        if (day < ElectricityHistory.firstDate) continue
        val key = day.toString()
        val usage = reading.yesterdayUsage
        if (usage.isFinite() && usage >= 0.0) {
            result[key] = usage
            continue
        }

        // 余额未变也可能是尚未出账。只有明确上报的零用量才记为零。
        val previous = readings.getOrNull(index - 1) ?: continue
        if (previous.date != key || previous.roomId != reading.roomId) continue
        val delta = (previous.balance ?: continue) - (reading.balance ?: continue)
        if (delta.isFinite() && delta > 0.0) result[key] = delta
    }
    return result
}
