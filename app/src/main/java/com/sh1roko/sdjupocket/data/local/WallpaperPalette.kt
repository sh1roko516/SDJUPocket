package com.sh1roko.sdjupocket.data.local

import android.graphics.Bitmap
import androidx.core.graphics.scale
import com.materialkolor.quantize.QuantizerCelebi
import com.materialkolor.score.Score
import kotlin.math.roundToInt

/** A transparent wallpaper has no seed. Zero cannot be an opaque ARGB seed. */
internal data class WallpaperPalette(val modified: Long, val size: Long, val seed: Int?) {
    fun encode(): String = "v1:$modified:$size:${seed ?: 0}"

    companion object {
        fun decode(value: String, modified: Long, size: Long): WallpaperPalette? {
            val prefix = "v1:$modified:$size:"
            if (!value.startsWith(prefix)) return null
            val seed = value.substring(prefix.length).toIntOrNull() ?: return null
            if (seed != 0 && seed ushr 24 != 0xff) return null
            return WallpaperPalette(modified, size, seed.takeUnless { it == 0 })
        }
    }
}

internal fun wallpaperSeedColor(bitmap: Bitmap): Int? {
    val scale = 112f / maxOf(bitmap.width, bitmap.height)
    val width = (bitmap.width * scale).roundToInt().coerceIn(1, bitmap.width)
    val height = (bitmap.height * scale).roundToInt().coerceIn(1, bitmap.height)
    val sample = bitmap.scale(width, height, filter = true)
    val pixels = IntArray(width * height)
    try {
        sample.getPixels(pixels, 0, width, 0, 0, width, height)
    } finally {
        if (sample !== bitmap) sample.recycle()
    }
    val opaque = pixels.filter { it ushr 24 >= 0x80 }.toIntArray()
    if (opaque.isEmpty()) return null
    val colors = QuantizerCelebi.quantize(opaque, 64)
    return Score.score(colors, 1, null, true).firstOrNull()
        ?: colors.maxByOrNull { it.value }?.key
}
