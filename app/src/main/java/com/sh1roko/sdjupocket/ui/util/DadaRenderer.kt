package com.sh1roko.sdjupocket.ui.util

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.graphics.createBitmap
import com.google.zxing.BinaryBitmap
import com.google.zxing.EncodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder
import com.sh1roko.sdjupocket.data.local.DadaLogo
import com.sh1roko.sdjupocket.data.local.DadaShape
import com.sh1roko.sdjupocket.data.local.DadaStyle
import java.nio.ByteBuffer
import java.util.Base64
import kotlin.math.roundToInt

internal data class DadaBitmap(val bitmap: Bitmap, val fallback: Boolean = false)

internal object DadaRenderer {
    const val DEMO = "SDJU Pocket / STYLE PREVIEW ONLY / NOT FOR PAYMENT / 0123456789"
    private const val BORDER = 4

    // Keep the selected hue but limit luminance on a light scanner background.
    fun ink(color: Int): Int {
        var result = color
        while (Color.luminance(result) > 0.26f) {
            result = Color.rgb(Color.red(result) * 95 / 100, Color.green(result) * 95 / 100, Color.blue(result) * 95 / 100)
        }
        return result
    }

    fun render(payload: String, style: DadaStyle): DadaBitmap? {
        for (mask in listOf(null, 2, 5)) {
            val bitmap = runCatching { draw(payload, style, mask) }.getOrNull() ?: break
            if (verified(payload, bitmap)) return DadaBitmap(bitmap)
            bitmap.recycle()
        }
        val plain = QrCodeEncoder.encode(payload) ?: return null
        if (verified(payload, plain)) return DadaBitmap(plain, fallback = true)
        plain.recycle()
        return null
    }

    private fun verified(payload: String, bitmap: Bitmap): Boolean = runCatching {
        val scaled = createBitmap(560, 560)
        try {
            val canvas = Canvas(scaled)
            canvas.drawColor(Color.WHITE)
            canvas.drawBitmap(bitmap, null, RectF(0f, 0f, 560f, 560f), Paint(Paint.FILTER_BITMAP_FLAG))
            readable(payload, scaled) && readable(payload, bitmap)
        } finally {
            scaled.recycle()
        }
    }.getOrDefault(false)

    private fun hints(mask: Int?) = buildMap<EncodeHintType, Any> {
        put(EncodeHintType.CHARACTER_SET, "UTF-8")
        if (mask != null) put(EncodeHintType.QR_MASK_PATTERN, mask)
    }

    // Decode in memory on white. No real code is written to disk or sent to a decoder service.
    private fun readable(payload: String, bitmap: Bitmap): Boolean {
        val n = bitmap.width
        val pixels = IntArray(n * n)
        bitmap.getPixels(pixels, 0, n, 0, 0, n, n)
        for (i in pixels.indices) if (Color.alpha(pixels[i]) < 128) pixels[i] = Color.WHITE
        val input = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(n, n, pixels)))
        return QRCodeReader().decode(input).text == payload
    }

    private fun draw(payload: String, style: DadaStyle, mask: Int?): Bitmap {
        val correction = when {
            style.logo != DadaLogo.None -> ErrorCorrectionLevel.H
            style.shape != DadaShape.Square -> ErrorCorrectionLevel.Q
            else -> ErrorCorrectionLevel.M
        }
        val matrix = Encoder.encode(payload, correction, hints(mask)).matrix
        val n = matrix.width
        val scale = (900 / (n + BORDER * 2)).coerceAtLeast(4)
        val edge = scale * (n + BORDER * 2)
        val bitmap = createBitmap(edge, edge)
        val canvas = Canvas(bitmap)
        if (!style.transparent) canvas.drawColor(Color.WHITE)
        canvas.scale(scale.toFloat(), scale.toFloat())
        canvas.translate(BORDER.toFloat(), BORDER.toFloat())
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink(style.ink)
            if (style.gradient) shader = LinearGradient(0f, 0f, n.toFloat(), n.toFloat(),
                ink(style.ink), ink(style.end), Shader.TileMode.CLAMP)
        }
        val round = style.shape != DadaShape.Square
        fun finder(x: Int, y: Int) = round && ((x < 7 && y < 7) || (x >= n - 7 && y < 7) || (y >= n - 7 && x < 7))
        fun dark(x: Int, y: Int) = x in 0 until n && y in 0 until n && !finder(x, y) && matrix.get(x, y).toInt() == 1
        val dx = if (style.shape == DadaShape.Horizontal) 1 else 0
        val dy = if (style.shape == DadaShape.Vertical) 1 else 0
        for (y in 0 until n) for (x in 0 until n) {
            if (!dark(x, y)) continue
            val left = x.toFloat()
            val top = y.toFloat()
            if (!round) {
                canvas.drawRect(left, top, left + 1, top + 1, paint)
                continue
            }
            var count = 1
            if (dx + dy > 0) {
                if (dark(x - dx, y - dy)) continue
                while (dark(x + dx * count, y + dy * count)) count++
            }
            val inset = 0.045f
            canvas.drawRoundRect(left + inset, top + inset, left + 1 + dx * (count - 1) - inset,
                top + 1 + dy * (count - 1) - inset, 0.46f, 0.46f, paint)
        }
        if (round) {
            val frame = Path().apply {
                fillType = Path.FillType.EVEN_ODD
                addRoundRect(0f, 0f, 7f, 7f, 1.65f, 1.65f, Path.Direction.CW)
                addRoundRect(1f, 1f, 6f, 6f, 1f, 1f, Path.Direction.CW)
                addRoundRect(2f, 2f, 5f, 5f, 0.7f, 0.7f, Path.Direction.CW)
            }
            for ((x, y) in listOf(0 to 0, n - 7 to 0, 0 to n - 7)) {
                val path = Path(frame)
                path.offset(x.toFloat(), y.toFloat())
                canvas.drawPath(path, paint)
            }
        }
        if (style.logo != DadaLogo.None) {
            val width = (n * 0.17f).roundToInt().coerceAtLeast(3) or 1
            val start = (n - width) / 2f
            canvas.translate(start, start)
            canvas.scale(width / 100f, width / 100f)
            canvas.drawRoundRect(0f, 0f, 100f, 100f, 23f, 23f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
            if (style.logo == DadaLogo.Campus) campusMark(canvas)
            else {
                val icon = decodeLogo(style.image)
                val box = RectF(6f, 6f, 94f, 94f)
                canvas.clipPath(Path().apply { addRoundRect(box, 18f, 18f, Path.Direction.CW) })
                canvas.drawBitmap(icon, null, box, Paint(Paint.FILTER_BITMAP_FLAG))
                icon.recycle()
            }
        }
        return bitmap
    }

    // Open book with a lightning bolt along the spine.
    private fun campusMark(canvas: Canvas) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(10f, 10f, 90f, 90f, 0xff13abc0.toInt(), 0xff2449bb.toInt(), Shader.TileMode.CLAMP)
        }
        canvas.drawRoundRect(6f, 6f, 94f, 94f, 19f, 19f, paint)
        paint.shader = null
        paint.color = Color.WHITE
        canvas.drawPath(Path().apply {
            moveTo(19f, 28f); lineTo(46f, 36f); lineTo(35f, 55f); lineTo(45f, 55f)
            lineTo(41f, 75f); lineTo(19f, 68f); close()
            moveTo(81f, 28f); lineTo(81f, 68f); lineTo(54f, 76f); lineTo(68f, 47f)
            lineTo(57f, 47f); lineTo(64f, 33f); close()
        }, paint)
        paint.color = 0xffffd45f.toInt()
        canvas.drawPath(Path().apply {
            moveTo(62f, 17f); lineTo(40f, 54f); lineTo(50f, 54f)
            lineTo(44f, 82f); lineTo(63f, 46f); lineTo(53f, 46f); close()
        }, paint)
    }

    private fun decodeLogo(encoded: String): Bitmap {
        val size = DadaStyle.EDGE
        val pixels = IntArray(size * size)
        ByteBuffer.wrap(Base64.getDecoder().decode(encoded)).asIntBuffer().get(pixels)
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
    }
}
