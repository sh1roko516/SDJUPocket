package com.sh1roko.sdjupocket.school

/** Stable host namespace. Never derive this from a display name, URL or campus account. */
@JvmInline
internal value class SchoolId(val value: String) {
    init {
        require(value.length in 1..64 && pattern.matches(value)) { "学校标识无效" }
    }

    companion object {
        private val pattern = Regex("[a-z][a-z0-9]*(?:[.-][a-z0-9]+)*")

        /** Only this school owns data written before schools had identifiers. */
        val Sdju = SchoolId("sdju")
    }
}
