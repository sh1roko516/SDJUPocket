package com.sh1roko.sdjupocket.data.local

import java.util.Base64

enum class DadaShape { Square, Dots, Horizontal, Vertical }
enum class DadaLogo { None, Campus, Image }

data class DadaStyle(
    val shape: DadaShape = DadaShape.Square,
    val ink: Int = 0xff101214.toInt(),
    val gradient: Boolean = false,
    val end: Int = 0xff2546aa.toInt(),
    val transparent: Boolean = false,
    val logo: DadaLogo = DadaLogo.None,
    val image: String = "",
    val receipts: Boolean = true,
) {
    // A fixed-size ARGB tile. No filenames, URI permissions, EXIF or original photo in the archive.
    internal fun encode(): String = listOf(shape.name, ink, gradient, end, transparent, logo.name, receipts, image)
        .joinToString("|")

    internal companion object {
        const val EDGE = 96
        fun decode(value: String): DadaStyle {
            val fields = value.split('|', limit = 8)
            require(fields.size == 8)
            val logo = DadaLogo.valueOf(fields[5])
            val image = fields[7]
            require(image.isNotEmpty() || logo != DadaLogo.Image)
            if (image.isNotEmpty()) {
                require(image.length == EDGE * EDGE * 4 / 3 * 4)
                require(Base64.getDecoder().decode(image).size == EDGE * EDGE * 4)
            }
            fun color(index: Int) = fields[index].toInt().also { require(it ushr 24 == 255) }
            return DadaStyle(DadaShape.valueOf(fields[0]), color(1), fields[2].toBooleanStrict(),
                color(3), fields[4].toBooleanStrict(), logo, image, fields[6].toBooleanStrict())
        }
    }
}
