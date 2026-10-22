package com.sh1roko.sdjupocket.ui.component.charts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import java.time.DayOfWeek
import java.time.LocalDate
import java.util.Locale

/** 热力图格子里的用电量简写：12.8 -> "12.8°" */
private fun formatUsageShort(value: Double): String = String.format(Locale.ROOT, "%.1f°", value)

/**
 * 日历热力图（纯 Canvas）：当月每天一格，颜色深浅 = 用电量 / 当月最大值。
 * 第一行是周一~周日表头；空白天（上月/未来）不画。
 */
@Composable
fun CalendarHeatmap(
    year: Int,
    month: Int,
    values: Map<Int, Double>,
    modifier: Modifier = Modifier,
    baseColor: Color = MiuixTheme.colorScheme.primary,
) {
    val labelColor = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val emptyColor = MiuixTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.6f)
    val paint = remember { ChartPaints.paintOf(labelColor, 11f) }
    val valuePaint = remember { ChartPaints.paintOf(labelColor, 9f) }
    val weekLabels = listOf("一", "二", "三", "四", "五", "六", "日")

    // 高度按 7 列自适应：cell = (可用宽 - 6*gap)/7，再按当月行数算总高，避免内容溢出到卡片外
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val gap = 3.dp
        val cellSize = (maxWidth - gap * 6) / 7
        val firstDay = LocalDate.of(year, month, 1)
        val leading = firstDay.dayOfWeek.value - DayOfWeek.MONDAY.value
        val rows = ((leading + firstDay.lengthOfMonth() - 1) / 7) + 1
        val cellHeight = cellSize * 1.15f
        val canvasHeight = 16.dp + cellHeight * rows + gap * (rows - 1) + 2.dp
        Canvas(modifier = Modifier.fillMaxWidth().height(canvasHeight)) {
        paint.textSize = 11.sp.toPx()
        paint.color = labelColor.toArgb()
        paint.textAlign = android.graphics.Paint.Align.CENTER
        valuePaint.textSize = 9.sp.toPx()
        valuePaint.color = labelColor.toArgb()
        valuePaint.textAlign = android.graphics.Paint.Align.CENTER

        val cols = 7
        val cellGap = 3.dp.toPx()
        val cellSize = (size.width - cellGap * (cols - 1)) / cols
        val cellH = cellSize * 1.15f
        val headerH = 16.dp.toPx()
        val rowH = cellH + cellGap

        // 表头
        weekLabels.forEachIndexed { index, label ->
            drawIntoCanvas { canvas ->
                canvas.nativeCanvas.drawText(
                    label,
                    index * (cellSize + cellGap) + cellSize / 2f,
                    headerH - 4.dp.toPx(),
                    paint,
                )
            }
        }

        val maxValue = (values.values.maxOrNull() ?: 0.0).coerceAtLeast(0.0001)
        val firstDay = LocalDate.of(year, month, 1)
        val daysInMonth = firstDay.lengthOfMonth()
        val leading = firstDay.dayOfWeek.value - DayOfWeek.MONDAY.value
        var maxRow = 0
        for (day in 1..daysInMonth) {
            val cellIndex = leading + day - 1
            val col = cellIndex % cols
            val row = cellIndex / cols
            maxRow = maxOf(maxRow, row)
            val x = col * (cellSize + cellGap)
            val y = headerH + row * rowH
            val value = values[day] ?: 0.0
            val ratio = (value / maxValue).toFloat().coerceIn(0f, 1f)
            val color = if (value <= 0.0) emptyColor else baseColor.copy(alpha = 0.18f + ratio * 0.82f)
            drawRoundRect(
                color = color,
                topLeft = Offset(x, y),
                size = Size(cellSize, cellH),
                cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
            )
            val onFillColor = if (ratio > 0.6f) Color.White.toArgb() else labelColor.toArgb()
            paint.color = onFillColor
            // 日期（上半格）
            drawIntoCanvas { canvas ->
                canvas.nativeCanvas.drawText(
                    day.toString(),
                    x + cellSize / 2f,
                    y + cellH * 0.40f + 3.dp.toPx(),
                    paint,
                )
            }
            // 当天用电量（下半格，形如 12.8°）
            if (value > 0.0) {
                valuePaint.color = onFillColor
                valuePaint.alpha = if (ratio > 0.6f) 235 else 190
                drawIntoCanvas { canvas ->
                    canvas.nativeCanvas.drawText(
                        formatUsageShort(value),
                        x + cellSize / 2f,
                        y + cellH * 0.84f,
                        valuePaint,
                    )
                }
                valuePaint.alpha = 255
            }
            paint.color = labelColor.toArgb()
        }
        // 底部留白（避免最后一行被裁）
        if (maxRow < 0) drawRect(Color.Transparent, size = Size(0f, 0f))
        }
    }
}
