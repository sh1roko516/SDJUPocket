package com.sh1roko.sdjupocket.extensions

// Both APIs cap the title in UTF-16 units. Do not expose half a surrogate pair.
internal fun String.limitedPluginTitle() = take(80).dropLastWhile { it.isHighSurrogate() }

private val courseWhitespace = Regex("""[\s\p{Cc}\p{Cf}\p{Z}]+""")

/** Apply the same visibility rules when selecting and displaying the next class. */
internal fun visibleCourseName(raw: String): String =
    raw.replace(courseWhitespace, " ").trim().limitedPluginTitle().trimEnd()
