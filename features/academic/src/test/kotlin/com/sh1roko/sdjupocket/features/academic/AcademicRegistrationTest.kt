package com.sh1roko.sdjupocket.features.academic

import com.sh1roko.sdjupocket.features.academic.AcademicRegistration.Page
import com.sh1roko.sdjupocket.features.academic.AcademicRegistration.Summary
import com.sh1roko.sdjupocket.platform.api.Scope
import org.junit.Assert.*
import org.junit.Test

class AcademicRegistrationTest {
    @Test fun oneAccountReaderServesBothPagesAndTheirSummaries() {
        val reader = AcademicRegistration.reader
        assertEquals(AcademicRegistration.id, reader.module.descriptor.id)
        assertEquals(Scope.ACCOUNT, reader.module.descriptor.scope)
        assertSame(AcademicCapabilities.reader, reader.offer)
        assertEquals(listOf(reader.offer), reader.module.descriptor.provides)
        assertEquals(listOf(10, 20), Page.entries.map { it.position })
        assertEquals(listOf("open-results", "open-plan"), Page.entries.map { it.action })
        assertEquals(mapOf("exams" to "results", "progress" to "plan"), Summary.entries.associate { it.key to it.page.key })
        val keys = Page.entries.flatMap { listOf(it.key, it.action) } + Summary.entries.map { it.key }
        assertEquals(keys.size, keys.distinct().size)
    }
}
