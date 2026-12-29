package com.sh1roko.sdjupocket.data.remote.jwgl

import com.sh1roko.sdjupocket.adapters.sdju.academic.SdjuAcademicSession
import com.sh1roko.sdjupocket.contracts.academic.AcademicError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class JwglWebTest {
    @Test fun routeAndRefererAreBothConfinedToStudentPages() {
        val path = "/for-std/grade/sheet/info/42?semester=1"
        assertEquals("https://jwgl.sdju.edu.cn$path", JwglWeb.schoolUrl(path).toString())
        assertEquals(SdjuAcademicSession.ORIGIN + path, JwglWeb.schoolUrl(path).toString())
        for (invalid in listOf(
            "", "https://example.invalid/for-std/", "//example.invalid/for-std/", "/login",
            "/for-std/../login", "/for-std/index#details", "/home/menu",
            "/for-std/..%2Flogin", "/for-std/..%5clogin", "/for-std/grade%00", "/for-std/\tgrade",
            "/for-std/grade\\sheet", "/for-std/%2e%2e/login",
        )) {
            assertThrows(AcademicError::class.java) { JwglWeb.schoolUrl(invalid) }
        }
    }
}
