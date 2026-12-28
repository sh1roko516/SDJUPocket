package com.sh1roko.sdjupocket.data.model

import java.nio.charset.CharacterCodingException

/** Each new course_cache row must also fit the existing encrypted backup field. */
object SchedulePayload {
    const val MAX_BYTES = 1024 * 1024

    fun fits(value: String): Boolean = try {
        value.length <= MAX_BYTES && value.isNotBlank() &&
            value.encodeToByteArray(throwOnInvalidSequence = true).size <= MAX_BYTES
    } catch (_: CharacterCodingException) {
        false
    }

    fun checkSize(value: String) = require(fits(value))

    // Bound recursion before Android's JSONTokener builds arbitrary nested objects.
    // Other school formats need only the byte limit above.
    // Count before decoding: Android silently keeps only the final value of repeated keys.
    fun countJsonFields(raw: String, maxDepth: Int, includeNested: Boolean): Int {
        var fields = 0
        var depth = 0
        var quoted = false
        var escaped = false
        for (c in raw) when {
            escaped -> escaped = false
            quoted && c == '\\' -> escaped = true
            c == '"' -> quoted = !quoted
            quoted -> continue
            c == ':' && (depth == 1 || includeNested) -> fields++
            c == '{' || c == '[' -> require(++depth <= maxDepth)
            c == '}' || c == ']' -> require(--depth >= 0)
            else -> require(c != '\'' && c != '/' && c != '#' && c != '=' && c != ';' && c != '\u0000')
        }
        require(depth == 0 && !quoted)
        return fields
    }
}
