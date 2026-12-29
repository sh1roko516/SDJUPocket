package com.sh1roko.sdjupocket.modules

import com.sh1roko.sdjupocket.school.SchoolId
import com.sh1roko.sdjupocket.school.SchoolSource
import com.sh1roko.sdjupocket.school.SchoolSources
import org.junit.Assert.*
import org.junit.Test

class SchoolWindowKeyTest {
    @Test fun aDestroyedEditorCannotSkipAnEntireRoundTrip() {
        val a = SchoolSource(SchoolId.Sdju, "A")
        val b = SchoolSource(SchoolId("second"), "B")
        val schools = SchoolSources(a, b)
        fun keys(process: String = "original") = SchoolWindowKey(schools.state.value, process)
        val saved = keys().save("sample")
        assertEquals("sample", keys().restore(saved))
        assertTrue(schools.select(schools.state.value, b.id))
        assertNull(keys().restore(saved))
        assertNull(keys("another").restore(saved))
        assertTrue(schools.select(schools.state.value, a.id))
        assertNull(keys().restore(saved))
        assertEquals("sample", keys("another").restore(saved))
        assertEquals("fresh", keys().restore(keys().save("fresh")))
        for (invalid in listOf("", "sdju/original/2", "sdju/original/2/", "sdju//0/key", "sdju/original/x/key")) {
            assertNull(keys().restore(invalid))
        }
    }
}
