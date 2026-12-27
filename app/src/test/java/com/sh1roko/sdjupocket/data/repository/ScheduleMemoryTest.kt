package com.sh1roko.sdjupocket.data.repository

import com.sh1roko.sdjupocket.data.model.ScheduleIndex
import com.sh1roko.sdjupocket.data.model.ScheduleLoadResult
import org.junit.Assert.*
import org.junit.Test

class ScheduleMemoryTest {
    private val fresh = ScheduleLoadResult(ScheduleIndex.Empty, 20, fromCache = false)
    private val cached = ScheduleLoadResult(ScheduleIndex.Empty, 10, fromCache = true)

    @Test fun restoreRejectsBothPendingRefreshAndDiskReadOnlyForChangedTerms() {
        val memory = ScheduleMemory()
        val pending = memory.entry("A", "first")
        val next = memory.entry("A", "second")
        val other = memory.entry("B", "first")
        memory.invalidate("A", setOf("first"))
        val restored = memory.entry("A", "first")
        restored.publish(cached) {}
        assertNull(pending.publish(fresh) { fail("stale network write") })
        assertNull(pending.publish(cached) { fail("stale migration") })
        assertEquals(cached, restored.cached())
        assertTrue(next.current && other.current)
        memory.clear()
        assertFalse(restored.current)
    }

    @Test fun diskReadCannotReplaceAnAlreadyPublishedNetworkRefresh() {
        val memory = ScheduleMemory()
        val entry = memory.entry("A", "first")
        entry.publish(fresh) {}
        assertEquals(fresh.copy(fromCache = true), entry.publish(cached) { fail("stale disk write") })
    }
}
