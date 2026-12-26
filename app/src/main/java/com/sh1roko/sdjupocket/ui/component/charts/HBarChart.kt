package com.sh1roko.sdjupocket.ui.component.charts

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 横向条形图（纯 Canvas）：左侧商户名、右侧金额，条形长度 = 金额/最大值。
 * [items] 已按金额降序，最多建议 5 条。
 */
@Composable
fun HBarChart(
    items: List<ChartPoint>,
    modifier: Modifier = Modifier,
    barColor: Color = MiuixTheme.colorScheme.primary,
    valueFormatter: (Float) -> String = { ChartPaints.format(it) },
) {
    val labelColor = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val labelPaint = remember { ChartPaints.paintOf(labelColor, 10f, android.graphics.Paint.Align.LEFT) }
    val valuePaint = remember { ChartPaints.paintOf(labelColor, 10f, android.graphics.Paint.Align.RIGHT) }

    val reveal = rememberChartProgress(items)
    val amounts = remember(items, valueFormatter) { items.map { "¥" + valueFormatter(it.value) } }
    val maximum = remember(items) { items.maxOfOrNull { it.value }?.coerceAtLeast(0.0001f) ?: 1f }
    Canvas(modifier = modifier) {
        if (items.isEmpty()) return@Canvas
        labelPaint.textSize = 10.sp.toPx()
        valuePaint.textSize = 10.sp.toPx()
        labelPaint.color = labelColor.toArgb()
        valuePaint.color = labelColor.toArgb()

        val rowH = size.height / items.size
        val barH = (rowH * 0.42f).coerceAtMost(14.dp.toPx())
        val labelW = size.width * 0.30f
        val valueW = size.width * 0.16f
        val barArea = size.width - labelW - valueW
        val progress = reveal.value

        items.forEachIndexed { index, item ->
            val centerY = rowH * index + rowH / 2f
            val textY = centerY + labelPaint.textSize / 3f
            drawIntoCanvas { canvas ->
                canvas.nativeCanvas.drawText(item.label, 0f, textY, labelPaint)
                canvas.nativeCanvas.drawText(
                    amounts[index],
                    size.width,
                    textY,
                    valuePaint,
                )
            }
            val ratio = (item.value / maximum).coerceIn(0f, 1f)
            val barW = (barArea * ratio).coerceAtLeast(if (ratio > 0f) 2.dp.toPx() else 0f) *
                chartFraction(progress, index, items.size)
            val barLeft = labelW
            val barTop = centerY - barH / 2f
            drawRoundRect(
                color = barColor.copy(alpha = 0.85f),
                topLeft = Offset(barLeft, barTop),
                size = Size(barW, barH),
                cornerRadius = CornerRadius(barH / 2f, barH / 2f),
            )
        }
    }
}
