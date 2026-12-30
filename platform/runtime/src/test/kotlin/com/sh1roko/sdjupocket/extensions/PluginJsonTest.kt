package com.sh1roko.sdjupocket.extensions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PluginJsonTest {
    @Test fun largeNumbersRequireAnExplicitOptInAndNeverNarrow() {
        val json = """{"small":2147483647,"nested":{"time":9223372036854775807}}"""
        assertThrows(IllegalArgumentException::class.java) { PluginJson(json).parse() }
        val fields = PluginJson(json).parse(allowLong = true)
        assertEquals(Int.MAX_VALUE, fields.int("small"))
        assertEquals(Int.MAX_VALUE.toLong(), fields.long("small"))
        val nested = fields.obj("nested")
        assertEquals(Long.MAX_VALUE, nested.long("time"))
        assertThrows(IllegalArgumentException::class.java) { nested.int("time") }
    }

    @Test fun longModeOnlyAcceptsCanonicalUnsignedDecimalIntegers() {
        for (value in listOf("9223372036854775808", "-1", "+1", "01", "1.0", "1e6", "\"123\"")) {
            assertThrows(IllegalArgumentException::class.java) {
                PluginJson("""{"time":$value}""").parse(allowLong = true).long("time")
            }
        }
    }
}
