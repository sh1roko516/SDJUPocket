package com.sh1roko.sdjupocket.data.model

/** Each new course_cache row must also fit the existing encrypted backup field. */
object SchedulePayload {
    const val MAX_BYTES = 1024 * 1024

    fun checkSize(value: String) {
        require(value.isNotBlank() && value.length <= MAX_BYTES &&
            value.encodeToByteArray(throwOnInvalidSequence = true).size <= MAX_BYTES)
    }

    // Bound recursion before Android's JSONTokener builds arbitrary nested objects.
    // Other school formats need only the byte limit above.
    fun checkJsonNesting(raw: String, maxDepth: Int) {
        var depth = 0
        var quoted = false
        var escaped = false
        for (c in raw) when {
            escaped -> escaped = false
            quoted && c == '\\' -> escaped = true
            c == '"' -> quoted = !quoted
            quoted -> continue
            c == '{' || c == '[' -> require(++depth <= maxDepth)
            c == '}' || c == ']' -> require(--depth >= 0)
            else -> require(c != '\'' && c != '/' && c != '#' && c != '\u0000')
        }
        require(depth == 0 && !quoted)
    }
}
