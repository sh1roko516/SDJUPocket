package com.sh1roko.sdjupocket.data.remote.jwgl

import com.sh1roko.sdjupocket.contracts.academic.AcademicError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class JwglWebTest {
    @Test fun routeAndRefererAreBothConfinedToStudentPages() {
        val path = "/for-std/grade/sheet/info/42?semester=1"
        assertEquals("https://jwgl.sdju.edu.cn$path", JwglWeb.schoolUrl(path).toString())
        for (invalid in listOf(
            "", "https://example.invalid/for-std/", "//example.invalid/for-std/", "/login",
            "/for-std/../login", "/for-std/index#details", "/home/menu",
        )) {
            assertThrows(AcademicError::class.java) { JwglWeb.schoolUrl(invalid) }
        }
    }
}
