package com.sh1roko.sdjupocket.platform.api

import org.junit.Assert.*
import org.junit.Test

class ReadAccessTest {
    @Test fun aRestoredSelectionCannotReviveItsPreviousSnapshot() {
        var generation = Any()
        val initial = generation
        val access = ReadAccess("library.due") { initial === generation }
        val display = access.capture("book")!!
        assertEquals("book", display.valueFor("library.due"))
        assertNull(display.valueFor("library.all"))
        generation = Any()
        assertNull(display.valueFor("library.due"))
        assertNull(access.capture("old result"))
        assertEquals("book", ReadAccess("library.due") { true }.capture("book")!!.valueFor("library.due"))
    }

    @Test fun narrowingCanOnlyRemoveAccess() {
        var signedIn = true
        var revision = 1L
        val access = ReadAccess(1) { signedIn }
        val subset = access.restrictedTo { revision == 1L }
        val result = subset.capture(0)!!
        assertEquals(0, result.valueFor(1))
        revision++
        assertNull(result.valueFor(1))
        assertTrue(access.current())
        signedIn = false
        assertFalse(access.restrictedTo { true }.current())
    }
}
