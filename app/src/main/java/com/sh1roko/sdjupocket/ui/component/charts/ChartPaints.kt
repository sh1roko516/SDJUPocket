package com.sh1roko.sdjupocket.ui.component.charts

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit

/** 图表内部的文字绘制工具（Canvas 上用原生 Paint 画文字，避免额外依赖） */
internal object ChartPaints {

    fun paintOf(color: Color, textSizePx: Float, align: android.graphics.Paint.Align = android.graphics.Paint.Align.CENTER) =
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color.toArgb()
            this.textSize = textSizePx
            this.textAlign = align
        }

    /** 数值格式化：整数不带小数，其余保留 1 位 */
    fun format(value: Float): String {
        if (value.isNaN() || value.isInfinite()) return "-"
        val rounded = Math.round(value * 10f) / 10f
        return if (rounded == Math.round(rounded).toFloat()) {
            Math.round(rounded).toString()
        } else {
            String.format(java.util.Locale.ROOT, "%.1f", rounded)
        }
    }
}

/** 图表尺寸常量 */
internal object ChartDims {
    val LabelHeight: Dp = androidx.compose.ui.unit.Dp(18f)
    val LabelTextSize: TextUnit = androidx.compose.ui.unit.TextUnit(9f, androidx.compose.ui.unit.TextUnitType.Sp)
}
