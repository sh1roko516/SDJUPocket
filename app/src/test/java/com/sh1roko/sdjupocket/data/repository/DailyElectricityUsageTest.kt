package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.adapters.sdju.electricity.SdjuMeter
import com.sh1roko.sdjupocket.data.model.BalanceSnapshot
import com.sh1roko.sdjupocket.data.model.ElecReading
import com.sh1roko.sdjupocket.data.remote.elec.ElecFlowPoint
import com.sh1roko.sdjupocket.data.remote.elec.ElecPayloadParser
import com.sh1roko.sdjupocket.data.remote.elec.buildElecReadings
import com.sh1roko.sdjupocket.ui.viewmodel.ElectricityUiState
import java.time.LocalDate
import java.time.YearMonth
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class DailyElectricityUsageTest {
    @Test fun pagedMeterHistorySelectsLatestReadingAndMovesUsageExactlyOnce() {
        val month = YearMonth.of(2027, 1)
        val stamps = listOf("02 08:00:00", "01 09:00:00", "01 08:00:00")
        val points = ElecPayloadParser.month(month, "11#101") { page, _ ->
            val usage = listOf(0, 4, 7)[page - 1]
            JSONObject(
                """{"data":{"pageNo":$page,"pageSize":1,"totalCount":3,"list":[
                   {"jlsj":"2027-01-${stamps[page - 1]}","ssdm":"11#101","yestdayusage":$usage}
                ]}}""",
            )
        }
        val rows = SdjuMeter("111101").history(month, points, trusted = false)
        assertEquals(listOf("2027-01-01", "2027-01-02"), rows.map { it.date })
        assertEquals(mapOf("2026-12-31" to 4.0, "2027-01-01" to 0.0), dailyElectricityUsage(rows))
    }

    @Test fun previousDayUsageAndMeterDayBalanceStayDistinctOnCharts() {
        val today = LocalDate.of(2026, 12, 20)
        val readings = buildElecReadings(
            "room", today, 70.0,
            listOf(
                ElecFlowPoint("2026-12-18", "09:25", 11.54, 100.0, 20.2),
                ElecFlowPoint("2026-12-19", "09:25", 9.8, 100.0, 30.0),
            ),
        )
        val usage = dailyElectricityUsage(readings)
        assertEquals(mapOf("2026-12-17" to 11.54, "2026-12-18" to 9.8), usage)
        val state = ElectricityUiState(
            data = ElectricityRepository.ElectricityData(
                usageByDate = usage,
                earliestDate = usage.keys.first(),
                balanceSeries = readings.map { BalanceSnapshot(it.date, it.balance!!) },
            ),
        ).withCharts(today)
        assertEquals(mapOf(17 to 11.54, 18 to 9.8), state.heatmap.values)
        assertEquals("12/18", state.trend.points.last().label)
        assertEquals(9.8f, state.trend.points.last().value, 0.001f)
        assertEquals(70.0, state.balance.single { it.date == "2026-12-19" }.balance, 0.0)
        assertEquals("2026-12-20", state.balance.last().date)
        assertEquals(19, state.copy(barRange = BarRange.Month).withCharts(today).trend.points.last().totalDays)
    }

    @Test fun monthAndYearBoundariesDoNotRequireAPriorReading() {
        val rows = listOf(
            ElecReading("A", "2026-09-01", 6.0, null),
            ElecReading("A", "2026-09-02", 0.0, null),
            ElecReading("A", "2026-12-01", 2.0, null),
            ElecReading("A", "2027-01-01", 3.0, null),
            ElecReading("A", "2028-03-01", 4.0, null),
        )
        assertEquals(
            mapOf("2026-09-01" to 0.0, "2026-11-30" to 2.0, "2026-12-31" to 3.0, "2028-02-29" to 4.0),
            dailyElectricityUsage(rows),
        )
    }

    @Test fun inferOnlyPositiveDropsOnAdjacentDaysInTheSameRoom() {
        val rows = listOf(
            ElecReading("A", "2026-10-01", -1.0, 50.0),
            ElecReading("A", "2026-10-02", -1.0, 48.0),
            ElecReading("A", "2026-10-03", 0.0, 47.0),
            ElecReading("A", "2026-10-04", -1.0, 100.0),
            ElecReading("A", "2026-10-06", -1.0, 98.0),
            ElecReading("B", "2026-10-07", -1.0, 90.0),
        )
        assertEquals(mapOf("2026-10-01" to 2.0, "2026-10-02" to 0.0), dailyElectricityUsage(rows))
    }
}
