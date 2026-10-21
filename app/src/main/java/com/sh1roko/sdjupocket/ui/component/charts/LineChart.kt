package com.sh1roko.sdjupocket.ui.component.charts

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 余额折线图（纯 Canvas）：折线 + 渐变填充 + 首尾/中位标注。
 */
@Composable
fun LineChart(
    values: List<Float>,
    labels: List<String> = emptyList(),
    modifier: Modifier = Modifier,
    lineColor: Color = MiuixTheme.colorScheme.primary,
) {
    val labelColor = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val paint = remember { ChartPaints.paintOf(labelColor, 9f) }

    Canvas(modifier = modifier) {
        if (values.size < 2) return@Canvas
        paint.textSize = 9.sp.toPx()
        paint.color = labelColor.toArgb()
        val labelH = 14.dp.toPx()
        val topH = 12.dp.toPx()
        val chartH = (size.height - labelH - topH).coerceAtLeast(1f)
        val chartW = size.width
        val minV = values.min()
        val maxV = values.max()
        val span = (maxV - minV).takeIf { it > 0.0001f } ?: 1f
        val stepX = chartW / (values.size - 1)

        fun xOf(index: Int) = stepX * index
        fun yOf(value: Float) = topH + chartH - ((value - minV) / span) * chartH

        val linePath = Path()
        val fillPath = Path()
        values.forEachIndexed { index, value ->
            val x = xOf(index)
            val y = yOf(value)
            if (index == 0) {
                linePath.moveTo(x, y)
                fillPath.moveTo(x, topH + chartH)
                fillPath.lineTo(x, y)
            } else {
                linePath.lineTo(x, y)
                fillPath.lineTo(x, y)
            }
        }
        fillPath.lineTo(xOf(values.lastIndex), topH + chartH)
        fillPath.close()

        drawPath(
            path = fillPath,
            brush = Brush.verticalGradient(
                colors = listOf(lineColor.copy(alpha = 0.22f), lineColor.copy(alpha = 0.02f)),
                startY = topH,
                endY = topH + chartH,
            ),
        )
        drawPath(path = linePath, color = lineColor, style = Stroke(width = 2.dp.toPx()))

        // 最大值 / 最小值
        paint.textAlign = android.graphics.Paint.Align.LEFT
        drawIntoCanvas { canvas ->
            canvas.nativeCanvas.drawText(ChartPaints.format(maxV), 0f, topH - 2.dp.toPx(), paint)
            canvas.nativeCanvas.drawText(ChartPaints.format(minV), 0f, topH + chartH - 2.dp.toPx(), paint)
        }

        // 首尾标签
        if (labels.size >= 2) {
            paint.textAlign = android.graphics.Paint.Align.LEFT
            drawIntoCanvas { canvas ->
                canvas.nativeCanvas.drawText(labels.first(), 0f, size.height - 2.dp.toPx(), paint)
            }
            paint.textAlign = android.graphics.Paint.Align.RIGHT
            drawIntoCanvas { canvas ->
                canvas.nativeCanvas.drawText(labels.last(), chartW, size.height - 2.dp.toPx(), paint)
            }
        }
    }
}
