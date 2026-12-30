package com.sh1roko.sdjupocket.platform.runtime

private val settingKey = Regex("[a-z][a-z0-9_-]{0,31}")

/** Shared by manifest checks and saved values. Limits are UTF-16 units, including surrogate pairs. */
internal fun validExtensionLabel(value: String, limit: Int = 48): Boolean {
    if (value.length !in 1..limit || value.trim() != value) return false
    var index = 0
    while (index < value.length) {
        val point = value.codePointAt(index)
        when (Character.getType(point)) {
            Character.LINE_SEPARATOR.toInt(), Character.PARAGRAPH_SEPARATOR.toInt(),
            Character.CONTROL.toInt(), Character.FORMAT.toInt(), Character.SURROGATE.toInt() -> return false
        }
        index += Character.charCount(point)
    }
    return true
}

/** Values have one wire representation, including canonical decimal strings for stepped ranges. */
data class ExtensionSetting(
    val key: String,
    val title: String,
    val type: String,
    val default: String,
    val options: List<String> = emptyList(),
    val min: Int = 0,
    val max: Int = 0,
    val step: Int = 1,
) {
    init {
        require(settingKey.matches(key) && validExtensionLabel(title)) { "设置标识或标题无效" }
        if (type == "choice") {
            require(options.size in 2..8 && options.distinct().size == options.size &&
                options.all { validExtensionLabel(it) }) { "设置选项无效或重复" }
        }
        if (type == "range") {
            require(min in 0..9999 && max in (min + 1)..10000 && step > 0 &&
                (max - min) % step == 0 && (max - min) / step <= 100) { "设置范围或步长无效" }
        }
        require(accepts(default)) { "设置类型或默认值无效" }
    }

    fun accepts(value: String): Boolean = when (type) {
        "toggle" -> value == "true" || value == "false"
        "choice" -> value in options
        "range" -> {
            val number = value.toIntOrNull()
            number != null && number.toString() == value && number in min..max && (number - min) % step == 0
        }
        "text" -> value.isEmpty() || validExtensionLabel(value, 80)
        else -> false
    }
}
