package com.sh1roko.sdjupocket.adapters.sdju.schedule

import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.SchoolScheduleError
import java.time.YearMonth
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SdjuScheduleSourceTest {
    private val autumn = AcademicTerm(2026, 1)
    private val spring = AcademicTerm(2026, 2)
    private val sample = """{"2026-09-07":[
        {"weekIndex":1,"context":"Aa","startTime":"8:10","endTime":"09:40:00"},
        {"weekIndex":1,"context":"坏数据","startTime":"24:00"},
        {"weekIndex":1,"context":"坏分钟","startTime":"08:76:00"},
        {"weekIndex":1,"context":"坏秒钟","startTime":"08:10:71"},
        {"weekIndex":1,"context":"空结束","startTime":"11:15:00.000","endTime":"-"}
    ]}"""

    @Test fun badTimesCannotEraseTheOfflineTermButCalendarOnlyIsValid() {
        val raw = """{"2026-09-07":[{"weekIndex":1,"type":0},
            {"weekIndex":1,"context":"课程","startTime":"25:20"}]}"""
        assertThrows(SchoolScheduleError::class.java) { SdjuScheduleFormat.decode(autumn, raw) }
        val calendar = """{"2026-09-07":[{"weekIndex":1,"type":0}]}"""
        assertEquals(0, SdjuScheduleFormat.decode(autumn, calendar).size)
    }

    @Test fun validatesTimesBeforeOverviewAndWidgetProjection() {
        val rows = SdjuScheduleFormat.decode(autumn, sample).entriesOn("2026-09-07")
        assertEquals(listOf("08:10", "11:15"), rows.map { it.startTime })
        assertEquals(listOf("09:40", "11:15"), rows.map { it.endTime })
        assertEquals(1, rows.first().slot)
    }

    @Test fun requestOnlyUsesTheRepresentativeMonthAndRetainsTheOriginalResponse() = runBlocking {
        val requests = mutableListOf<YearMonth>()
        val both = sample.trimEnd('}') + ""","2027-02-22":[{"weekIndex":1,"type":0}]}"""
        val source = SdjuScheduleSource { month -> requests.add(month); both }
        val first = source.fetch(autumn)
        val second = source.fetch(spring)
        assertEquals(listOf(YearMonth.of(2026, 11), YearMonth.of(2027, 5)), requests)
        assertEquals(autumn, first.term)
        assertEquals(spring, second.term)
        assertSame(both, first.payload)
        assertSame(both, second.payload)
        assertEquals(2, first.index.size)
        assertEquals(0, second.index.size)
        assertTrue(SdjuScheduleFormat.acceptsBackup(autumn, both))
        assertFalse(SdjuScheduleFormat.acceptsBackup(AcademicTerm(2027, 1), both))
    }
}
