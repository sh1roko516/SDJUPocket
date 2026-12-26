package com.sh1roko.sdjupocket.ui.component.charts

import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.round
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 余额折线图（纯 Canvas）：折线 + 渐变填充 + 首尾标注。
 * 点击 / 拖动曲线选择某一天：显示竖直参考线、数据点和「日期 + 余额」浮层。
 */
@Composable
fun LineChart(
    values: List<Float>,
    labels: List<String> = emptyList(),
    modifier: Modifier = Modifier,
    lineColor: Color = MiuixTheme.colorScheme.primary,
    valueSuffix: String = " 度",
) {
    val labelColor = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val paint = remember { ChartPaints.paintOf(labelColor, 9f) }
    val onSurface = MiuixTheme.colorScheme.onSurface
    val onSurfaceArgb = onSurface.toArgb()
    val tooltipPaint = remember { ChartPaints.paintOf(onSurface, 10f) }
    val tooltipBg = MiuixTheme.colorScheme.surfaceContainerHigh

    val reveal = rememberChartProgress(values)
    var selectedIndex by remember(values, labels) { mutableStateOf<Int?>(null) }

    fun indexAt(x: Float, width: Float): Int? {
        if (values.size < 2 || width <= 0f) return null
        val step = width / (values.size - 1)
        if (step <= 0f) return null
        return round(x / step).toInt().coerceIn(0, values.lastIndex)
    }

    if (values.size < 2) return
    Box(
        modifier = modifier
            .pointerInput(values, labels) {
                detectTapGestures { position ->
                    val idx = indexAt(position.x, size.width.toFloat())
                    selectedIndex = if (idx != null && selectedIndex == idx) null else idx
                }
            }
            .pointerInput(values, labels) {
                detectDragGestures(
                    onDragStart = { position ->
                        selectedIndex = indexAt(position.x, size.width.toFloat())
                    },
                    onDrag = { change, _ ->
                        selectedIndex = indexAt(change.position.x, size.width.toFloat())
                    },
                )
            }
            .drawWithCache {
                paint.textSize = 9.sp.toPx()
                paint.color = labelColor.toArgb()
                tooltipPaint.textSize = 10.sp.toPx()
                tooltipPaint.color = onSurfaceArgb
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
                val fill = Brush.verticalGradient(
                    colors = listOf(lineColor.copy(alpha = 0.22f), lineColor.copy(alpha = 0.02f)),
                    startY = topH,
                    endY = topH + chartH,
                )
                val stroke = Stroke(width = 2.dp.toPx())
                val high = ChartPaints.format(maxV)
                val low = ChartPaints.format(minV)
                onDrawBehind {
                    val progress = if (selectedIndex == null) chartFraction(reveal.value) else 1f
                    clipRect(right = chartW * progress) {
                        drawPath(fillPath, fill)
                        drawPath(linePath, lineColor, style = stroke)
                    }
                    paint.textAlign = android.graphics.Paint.Align.LEFT
                    drawIntoCanvas { canvas ->
                        canvas.nativeCanvas.drawText(high, 0f, topH - 2.dp.toPx(), paint)
                        canvas.nativeCanvas.drawText(low, 0f, topH + chartH - 2.dp.toPx(), paint)
                    }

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

                    val sel = selectedIndex
                    if (sel != null && sel in values.indices) {
                        val x = xOf(sel)
                        val y = yOf(values[sel])
                        drawLine(
                            color = lineColor.copy(alpha = 0.45f),
                            start = Offset(x, topH),
                            end = Offset(x, topH + chartH),
                            strokeWidth = 1.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)),
                        )
                        drawCircle(color = Color.White, radius = 5.dp.toPx(), center = Offset(x, y))
                        drawCircle(color = lineColor, radius = 3.2.dp.toPx(), center = Offset(x, y))

                        val dateText = labels.getOrNull(sel).orEmpty()
                        val text = (if (dateText.isEmpty()) "" else dateText + "  ") +
                            ChartPaints.format(values[sel]) + valueSuffix
                        val textW = tooltipPaint.measureText(text)
                        val padX = 7.dp.toPx()
                        val boxW = textW + padX * 2
                        val boxH = 18.dp.toPx()
                        val boxX = (x - boxW / 2f).coerceIn(0f, (chartW - boxW).coerceAtLeast(0f))
                        val boxY = (y - boxH - 8.dp.toPx()).coerceAtLeast(0f)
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
            },
    )
}
