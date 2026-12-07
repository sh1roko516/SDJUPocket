package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.model.ElectricityHistory
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit

private const val RECENCY_WINDOW_DAYS = 30.0
private const val MAX_RECENCY_BONUS = 0.30

/** Give every recorded day a vote, with a small linear boost for the latest 30 calendar days. */
internal fun estimateElectricityDays(
    remainingKwh: Double,
    usageByDate: Map<String, Double>,
    today: LocalDate,
): Double? {
    if (!remainingKwh.isFinite() || remainingKwh < 0) return null

    var weightedUsage = 0.0
    var totalWeight = 0.0
    for ((dateKey, usage) in usageByDate) {
        if (!usage.isFinite() || usage < 0) continue
        val date = try {
            LocalDate.parse(dateKey)
        } catch (_: DateTimeParseException) {
            continue
        }
        if (date < ElectricityHistory.firstDate || date > today) continue

        val daysAgo = ChronoUnit.DAYS.between(date, today)
        val recency = (1.0 - daysAgo / RECENCY_WINDOW_DAYS).coerceAtLeast(0.0)
        val weight = 1.0 + MAX_RECENCY_BONUS * recency
        weightedUsage += usage * weight
        totalWeight += weight
    }
    if (totalWeight == 0.0 || weightedUsage <= 0.0 || !weightedUsage.isFinite()) return null

    return (remainingKwh / (weightedUsage / totalWeight)).takeIf { it.isFinite() }
}
