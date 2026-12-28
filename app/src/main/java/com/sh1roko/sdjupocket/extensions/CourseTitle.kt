package com.sh1roko.sdjupocket.extensions

private const val MAX_TITLE_UNITS = 80

internal fun String.limitedPluginTitle() = take(MAX_TITLE_UNITS).dropLastWhile { it.isHighSurrogate() }

/**
 * Bound work to the visible prefix even for long study titles. Match the SDK's
 * pinned format characters on Android versions with older Unicode tables.
 */
internal fun visibleCourseName(raw: String): String = buildString(minOf(raw.length, MAX_TITLE_UNITS)) {
    var separator = false
    var index = 0
    while (index < raw.length && length < MAX_TITLE_UNITS) {
        val code = raw.codePointAt(index)
        val width = Character.charCount(code)
        index += width
        if (Character.isISOControl(code) || Character.isSpaceChar(code) || code in 0xD800..0xDFFF ||
            PluginCodec.formatControl(code)
        ) {
            separator = isNotEmpty()
            continue
        }
        val units = if (separator) width + 1 else width
        if (length + units > MAX_TITLE_UNITS) break
        if (separator) append(' ')
        appendCodePoint(code)
        separator = false
    }
}
