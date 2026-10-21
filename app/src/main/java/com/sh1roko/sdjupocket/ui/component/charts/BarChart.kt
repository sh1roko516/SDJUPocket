package com.sh1roko.sdjupocket.ui.component.charts

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 柱状图（纯 Compose Canvas）：
 * - 柱数按宽度自适应，柱宽 = 槽位 * 0.55
 * - 底部画 x 轴标签（自动隔点显示，避免拥挤）
 * - 顶部左侧显示最大值
 */
@Composable
fun BarChart(
    points: List<ChartPoint>,
    modifier: Modifier = Modifier,
    barColor: Color = MiuixTheme.colorScheme.primary,
    highlightLast: Boolean = true,
    valueSuffix: String = "",
) {
    val labelColor = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val gridColor = MiuixTheme.colorScheme.outline.copy(alpha = 0.4f)
    val paint = remember { ChartPaints.paintOf(labelColor, 10f) }

    Canvas(modifier = modifier) {
        if (points.isEmpty()) return@Canvas
        paint.textSize = 9.sp.toPx()
        paint.color = labelColor.toArgb()
        val labelH = 14.dp.toPx()
        val topH = 12.dp.toPx()
        val chartH = (size.height - labelH - topH).coerceAtLeast(1f)
        val chartW = size.width
        val maxValue = (points.maxOf { it.value }).coerceAtLeast(0.0001f)
        val slot = chartW / points.size
        val barW = slot * 0.55f
        val radius = CornerRadius(3.dp.toPx(), 3.dp.toPx())

        // 基线
        drawLine(
            color = gridColor,
            start = Offset(0f, topH + chartH),
            end = Offset(chartW, topH + chartH),
            strokeWidth = 1.dp.toPx(),
        )
        // 顶部最大值
        paint.textAlign = android.graphics.Paint.Align.LEFT
        drawIntoCanvas { canvas ->
            canvas.nativeCanvas.drawText(
                ChartPaints.format(maxValue) + valueSuffix,
                0f, topH - 2.dp.toPx(), paint,
            )
        }

        points.forEachIndexed { index, point ->
            val ratio = (point.value / maxValue).coerceIn(0f, 1f)
            val h = (chartH * ratio).coerceAtLeast(if (point.value > 0f) 2.dp.toPx() else 0f)
            val left = slot * index + (slot - barW) / 2f
            val top = topH + chartH - h
            val isLast = highlightLast && index == points.lastIndex
            val color = if (isLast) barColor else barColor.copy(alpha = 0.45f)
            drawRoundRect(
                brush = if (isLast) {
                    Brush.verticalGradient(listOf(barColor, barColor.copy(alpha = 0.6f)))
                } else {
                    Brush.verticalGradient(listOf(barColor.copy(alpha = 0.5f), barColor.copy(alpha = 0.28f)))
                },
                topLeft = Offset(left, top),
                size = Size(barW, h),
                cornerRadius = radius,
            )
            // x 轴标签（点数多时隔点显示）
            val labelStep = when {
                points.size <= 8 -> 1
                points.size <= 16 -> 2
                else -> 3
            }
            if (index % labelStep == 0 || isLast) {
                paint.textAlign = android.graphics.Paint.Align.CENTER
                paint.color = labelColor.toArgb()
                drawIntoCanvas { canvas ->
                    canvas.nativeCanvas.drawText(
                        point.label,
                        left + barW / 2f,
                        size.height - 2.dp.toPx(),
                        paint,
                    )
                }
            }
        }
    }
}
