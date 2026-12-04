package com.sh1roko.sdjupocket.ui.screen.campus

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sh1roko.sdjupocket.data.map.CampusBounds
import com.sh1roko.sdjupocket.data.map.CampusMap
import com.sh1roko.sdjupocket.data.map.MapLayer
import com.sh1roko.sdjupocket.data.map.MapPoint
import com.sh1roko.sdjupocket.ui.theme.LocalIsDarkTheme
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val MAX_ZOOM = 8f

private data class Camera(val center: MapPoint, val zoom: Float) {
    fun move(bounds: CampusBounds, viewport: Size, pivot: Offset, pan: Offset, factor: Float): Camera {
        val nextZoom = (zoom * factor).coerceIn(1f, MAX_ZOOM)
        val fit = bounds.fit(viewport)
        val anchor = pivot - viewport.center
        val shift = anchor / (fit * zoom) - (anchor + pan) / (fit * nextZoom)
        return Camera(
            MapPoint(
                (center.x + shift.x).coerceIn(bounds.left, bounds.right),
                (center.y + shift.y).coerceIn(bounds.top, bounds.bottom),
            ),
            nextZoom,
        )
    }
}

private fun CampusBounds.fit(size: Size) = (minOf(size.width / width, size.height / height) * 0.88f).coerceAtLeast(0.001f)

@Composable
internal fun CampusMapCanvas(
    campusTitle: String,
    map: CampusMap,
    position: MapPoint?,
    accuracy: Float,
    focusRequest: Int,
) {
    val dark = LocalIsDarkTheme.current
    val colors = MiuixTheme.colorScheme
    val labelStyle = MiuixTheme.textStyles.footnote2.copy(fontSize = 11.sp)
    val measure = rememberTextMeasurer(cacheSize = 96)
    var camera by remember(map) { mutableStateOf(Camera(map.bounds.center, 1f)) }
    LaunchedEffect(map, focusRequest) {
        if (position != null && focusRequest > 0) {
            camera = Camera(position, maxOf(camera.zoom, 2.4f))
        }
    }

    val base = if (dark) Color(0xFF222A30) else Color(0xFFF0F3ED)
    val layers = remember(dark) {
        if (dark) listOf(
            Color(0xFF283734), Color(0xFF304C42), Color(0xFF234F65),
            Color(0xFF534136), Color(0xFF526467), Color(0xFF708085), Color(0xFF655457),
        ) else listOf(
            Color(0xFFE5EFDE), Color(0xFFD1E5C8), Color(0xFFAED6EA),
            Color(0xFFEBC8AB), Color(0xFFD1D9CF), Color(0xFFA4ABA8), Color(0xFFD7BFC2),
        )
    }

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxSize().background(base)
                .semantics { contentDescription = "${campusTitle}室外地图" }
                .pointerInput(map) {
                    detectTransformGestures { centroid, pan, zoom, _ ->
                        camera = camera.move(map.bounds, Size(size.width.toFloat(), size.height.toFloat()), centroid, pan, zoom)
                    }
                }
                .drawWithCache {
                    val paths = MapLayer.entries.associateWith { layer ->
                        map.shapes.asSequence().filter { it.layer == layer }.map { shape ->
                            Path().apply {
                                fillType = PathFillType.EvenOdd
                                shape.lines.forEach { line ->
                                    moveTo(line.first().x, line.first().y)
                                    line.drop(1).forEach { lineTo(it.x, it.y) }
                                    if (layer.filled) close()
                                }
                            }
                        }.toList()
                    }
                    val labels = map.labels.map { label -> label to measure.measure(label.title, style = labelStyle) }
                    val fit = map.bounds.fit(size)
                    onDrawBehind {
                        val current = camera
                        val scale = fit * current.zoom
                        val origin = size.center - Offset(current.center.x, current.center.y) * scale
                        fun screen(point: MapPoint) = origin + Offset(point.x, point.y) * scale

                        withTransform({
                            translate(origin.x, origin.y)
                            scale(scale, scale, Offset.Zero)
                        }) {
                            MapLayer.entries.forEach { layer ->
                                val items = paths.getValue(layer)
                                val color = layers[layer.ordinal]
                                if (layer.filled) {
                                    items.forEach { drawPath(it, color) }
                                } else {
                                    val stroke = Stroke(
                                        width = (if (layer == MapLayer.Road) 1.65.dp else 0.65.dp).toPx() / scale,
                                        cap = StrokeCap.Round,
                                    )
                                    items.forEach { drawPath(it, color, style = stroke) }
                                }
                            }
                        }
                        val occupied = ArrayList<Rect>()
                        val viewport = Rect(0f, 0f, size.width, size.height)
                        val text = if (dark) Color(0xFFF1EAE5) else Color(0xFF313934)
                        for ((label, layout) in labels) {
                            if (current.zoom < 1.95f && !label.important) continue
                            val anchor = screen(label.position)
                            val left = anchor.x - layout.size.width / 2f
                            val top = anchor.y - layout.size.height / 2f
                            val bounds = Rect(left, top, left + layout.size.width, top + layout.size.height).inflate(3.dp.toPx())
                            if (!viewport.overlaps(bounds) || occupied.any { it.overlaps(bounds) }) continue
                            drawText(layout, color = text, topLeft = Offset(left, top))
                            occupied.add(bounds)
                        }
                        if (position != null) {
                            val point = screen(position)
                            val markerColor = Color(0xFF2878F0)
                            if (accuracy.isFinite() && accuracy > 0) {
                                drawCircle(markerColor.copy(alpha = 0.17f), radius = accuracy * scale, center = point)
                            }
                            drawCircle(Color.White, radius = 7.dp.toPx(), center = point)
                            drawCircle(markerColor, radius = 5.dp.toPx(), center = point)
                        }
                    }
                },
        )
        Column(
            Modifier.align(Alignment.BottomEnd).padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Button(
                modifier = Modifier.size(50.dp).semantics { contentDescription = "放大地图" },
                insideMargin = PaddingValues(0.dp),
                enabled = camera.zoom < MAX_ZOOM,
                onClick = { camera = camera.copy(zoom = (camera.zoom * 1.5f).coerceAtMost(MAX_ZOOM)) },
            ) { Text("+", color = colors.onSurface) }
            Button(
                modifier = Modifier.size(50.dp).semantics { contentDescription = "缩小地图" },
                insideMargin = PaddingValues(0.dp),
                enabled = camera.zoom > 1f,
                onClick = { camera = camera.copy(zoom = (camera.zoom / 1.5f).coerceAtLeast(1f)) },
            ) { Text("−", color = colors.onSurface) }
        }
    }
}
