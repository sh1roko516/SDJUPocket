package com.sh1roko.sdjupocket.ui.component.charts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 柱状图（纯 Compose Canvas）：
 * - 柱数按宽度自适应，柱宽 = 槽位 * 0.55
 * - 底部画 x 轴标签（自动隔点显示，避免拥挤）
 * - 顶部左侧显示最大值
 * - 点击柱子：高亮并在其上方显示「日期 + 用电量」，再点一次取消
 */
@Composable
fun BarChart(
    points: List<ChartPoint>,
    modifier: Modifier = Modifier,
    barColor: Color = MiuixTheme.colorScheme.primary,
    highlightLast: Boolean = true,
    valueSuffix: String = "",
    tooltipSuffix: String = valueSuffix,
) {
    val labelColor = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val gridColor = MiuixTheme.colorScheme.outline.copy(alpha = 0.4f)
    val paint = remember { ChartPaints.paintOf(labelColor, 10f) }
    val onSurface = MiuixTheme.colorScheme.onSurface
    val onSurfaceArgb = onSurface.toArgb()
    val tooltipPaint = remember { ChartPaints.paintOf(onSurface, 10f) }
    val tooltipBg = MiuixTheme.colorScheme.surfaceContainerHigh

    val reveal = rememberChartProgress(points)
    val maximum = remember(points) { points.maxOfOrNull { it.value }?.coerceAtLeast(0.0001f) ?: 1f }
    val maxLabel = remember(maximum, valueSuffix) { ChartPaints.format(maximum) + valueSuffix }
    val normal = remember(barColor) {
        Brush.verticalGradient(listOf(barColor.copy(alpha = 0.5f), barColor.copy(alpha = 0.28f)))
    }
    val highlighted = remember(barColor) {
        Brush.verticalGradient(listOf(barColor, barColor.copy(alpha = 0.6f)))
    }
    var selectedIndex by remember(points) { mutableStateOf<Int?>(null) }

    Canvas(
        modifier = modifier.pointerInput(points) {
            detectTapGestures { position ->
                if (points.isEmpty()) return@detectTapGestures
                val slot = size.width.toFloat() / points.size
                val index = (position.x / slot).toInt().coerceIn(0, points.lastIndex)
                selectedIndex = if (selectedIndex == index) null else index
            }
        },
    ) {
        if (points.isEmpty()) return@Canvas
        paint.textSize = 9.sp.toPx()
        paint.color = labelColor.toArgb()
        tooltipPaint.textSize = 10.sp.toPx()
        tooltipPaint.color = onSurfaceArgb
        val labelH = 14.dp.toPx()
        val topH = 12.dp.toPx()
        val chartH = (size.height - labelH - topH).coerceAtLeast(1f)
        val chartW = size.width
        val progress = if (selectedIndex == null) reveal.value else 1f
        val slot = chartW / points.size
        val barW = slot * 0.55f
        val radius = CornerRadius(3.dp.toPx(), 3.dp.toPx())

        drawLine(
            color = gridColor,
            start = Offset(0f, topH + chartH),
            end = Offset(chartW, topH + chartH),
            strokeWidth = 1.dp.toPx(),
        )
        paint.textAlign = android.graphics.Paint.Align.LEFT
        drawIntoCanvas { canvas ->
            canvas.nativeCanvas.drawText(
                maxLabel,
                0f, topH - 2.dp.toPx(), paint,
            )
        }

        val labelStep = when {
            points.size <= 8 -> 1
            points.size <= 16 -> 2
            else -> 3
        }
        points.forEachIndexed { index, point ->
            val ratio = (point.value / maximum).coerceIn(0f, 1f)
            val h = (chartH * ratio).coerceAtLeast(if (point.value > 0f) 2.dp.toPx() else 0f) *
                chartFraction(progress, index, points.size)
            val left = slot * index + (slot - barW) / 2f
            val top = topH + chartH - h
            val isLast = highlightLast && index == points.lastIndex
            val isSelected = selectedIndex == index
            // 数据不全的柱子（时段里缺几天）整体调淡，和完整的柱子区分开
            val alphaScale = if (point.partial) 0.45f else 1f
            drawRoundRect(
                brush = if (isLast || isSelected) highlighted else normal,
                alpha = alphaScale,
                topLeft = Offset(left, top),
                size = Size(barW, h),
                cornerRadius = radius,
            )
            if (index % labelStep == 0 || isLast || isSelected) {
                paint.textAlign = android.graphics.Paint.Align.CENTER
                paint.color = if (isSelected) barColor.toArgb() else labelColor.toArgb()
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

        val sel = selectedIndex
        if (sel != null && sel in points.indices) {
            val point = points[sel]
            val text = (point.detail ?: point.label) + "  " + ChartPaints.format(point.value) + tooltipSuffix
            val textW = tooltipPaint.measureText(text)
            val padX = 7.dp.toPx()
            val boxW = textW + padX * 2
            val boxH = 18.dp.toPx()
            val cx = slot * sel + slot / 2f
            val boxX = (cx - boxW / 2f).coerceIn(0f, (chartW - boxW).coerceAtLeast(0f))
            val ratio = (point.value / maximum).coerceIn(0f, 1f)
            val barTop = topH + chartH - (chartH * ratio)
            val boxY = (barTop - boxH - 4.dp.toPx()).coerceAtLeast(0f)
            drawRoundRect(
                color = tooltipBg,
                topLeft = Offset(boxX, boxY),
                size = Size(boxW, boxH),
                cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
            )
            tooltipPaint.textAlign = android.graphics.Paint.Align.CENTER
            drawIntoCanvas { canvas ->
                canvas.nativeCanvas.drawText(
                    text,
                    boxX + boxW / 2f,
                    boxY + boxH / 2f + 3.5.dp.toPx(),
                    tooltipPaint,
                )
            }
        }
    }
}
