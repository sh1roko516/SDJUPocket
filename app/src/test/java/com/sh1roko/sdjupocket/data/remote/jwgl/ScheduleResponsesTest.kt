package com.sh1roko.sdjupocket.data.remote.jwgl

import com.sh1roko.sdjupocket.data.model.AcademicTerm
import com.sh1roko.sdjupocket.data.model.ScheduleIndex
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import com.sh1roko.sdjupocket.data.model.JwglException
import org.junit.Test

class ScheduleResponsesTest {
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
        assertThrows(JwglException::class.java) { ScheduleParser.parse(raw, autumn) }
        val calendar = """{"2026-09-07":[{"weekIndex":1,"type":0}]}"""
        assertEquals(0, ScheduleParser.parse(calendar, autumn).size)
    }

    @Test fun validatesTimesBeforeOverviewAndWidgetProjection() {
        val rows = ScheduleParser.parse(sample, autumn).entriesOn("2026-09-07")
        assertEquals(listOf("08:10", "11:15"), rows.map { it.startTime })
        assertEquals(listOf("09:40", "11:15"), rows.map { it.endTime })
        assertEquals(1, rows.first().slot)
    }

    @Test fun identicalLengthAndHashAreInsufficientAndClearingDropsBothTerms() {
        val cache = ScheduleResponses { raw, _ -> ScheduleParser.parse(raw, autumn) }
        val first = cache.read(7L, autumn, sample)
        cache.read(7L, spring, sample)
        assertSame(first, cache.read(7L, autumn, String(sample.toCharArray())))
        val changed = sample.replace("Aa", "BB")
        assertEquals(sample.hashCode(), changed.hashCode())
        val updated = cache.read(7L, autumn, changed)
        assertEquals("BB", updated.entriesOn("2026-09-07").first().name)
        assertNotSame(updated, cache.read(7L, spring, changed))
        val other = cache.read(8L, autumn, changed)
        assertNotSame(updated, other)
        cache.clear()
        assertNotSame(other, cache.read(8L, autumn, changed))
    }

    @Test fun concurrentReadersShareParsingAndCanRetireInFlightResults() {
        val calls = AtomicInteger()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(3)
        val cache = ScheduleResponses { raw, term ->
            calls.incrementAndGet()
            started.countDown()
            check(release.await(3, TimeUnit.SECONDS))
            ScheduleParser.parse(raw, term)
        }
        try {
            val first = pool.submit<ScheduleIndex> { cache.read(7L, autumn, sample) }
            assertTrue(started.await(3, TimeUnit.SECONDS))
            cache.clear()
            val pair = List(2) { pool.submit<ScheduleIndex> { cache.read(7L, autumn, sample) } }
            release.countDown()
            val current = pair.first().get(3, TimeUnit.SECONDS)
            assertSame(current, pair.last().get(3, TimeUnit.SECONDS))
            assertNotSame(current, first.get(3, TimeUnit.SECONDS))
            assertSame(current, cache.read(7L, autumn, sample))
            assertEquals(2, calls.get())
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }
}
