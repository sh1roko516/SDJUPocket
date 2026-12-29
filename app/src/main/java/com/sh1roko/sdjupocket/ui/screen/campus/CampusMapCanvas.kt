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
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sh1roko.sdjupocket.data.map.CampusBounds
import com.sh1roko.sdjupocket.data.map.CampusMap
import com.sh1roko.sdjupocket.data.map.CampusPlace
import com.sh1roko.sdjupocket.data.map.CampusPlaceKind
import com.sh1roko.sdjupocket.data.map.MapLayer
import com.sh1roko.sdjupocket.data.map.MapPoint
import com.sh1roko.sdjupocket.ui.theme.LocalIsDarkTheme
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val MAX_ZOOM = 8f
private const val LOCATION_ZOOM = 2.65f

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

private fun CampusBounds.fit(size: Size) = (minOf(size.width / width, size.height / height) * 0.92f).coerceAtLeast(0.001f)

@Composable
internal fun CampusMapCanvas(
    campusTitle: String,
    map: CampusMap,
    places: List<CampusPlace>,
    locationEnabled: Boolean,
    position: MapPoint?,
    accuracy: Float,
    heading: State<Float?>,
    onSwitchToLocatedCampus: (() -> Unit)?,
) {
    val dark = LocalIsDarkTheme.current
    val colors = MiuixTheme.colorScheme
    val labelStyle = MiuixTheme.textStyles.footnote2.copy(fontSize = 11.sp)
    val placeStyle = labelStyle.copy(fontSize = 12.sp)
    val measure = rememberTextMeasurer(cacheSize = 160)
    val treeIndex = remember(map) { CampusTreeIndex(map.trees) }
    // Paths are in world coordinates, independent of the viewport, theme and location.
    val paths = remember(map) {
        val layers = MapLayer.entries.associateWith { ArrayList<Pair<Path, Rect>>() }
        for (shape in map.shapes) {
            val path = Path().apply {
                fillType = PathFillType.EvenOdd
                for (line in shape.lines) {
                    moveTo(line.first().x, line.first().y)
                    for (i in 1 until line.size) lineTo(line[i].x, line[i].y)
                    if (shape.layer.filled) close()
                }
            }
            layers.getValue(shape.layer).add(path to path.getBounds())
        }
        layers
    }
    var camera by remember(map) { mutableStateOf(Camera(map.bounds.center, 1f)) }
    val canZoomIn by remember(map) { derivedStateOf { camera.zoom < MAX_ZOOM } }
    val canZoomOut by remember(map) { derivedStateOf { camera.zoom > 1f } }
    var followedFirstFix by remember(map) { mutableStateOf(false) }
    val livePosition by rememberUpdatedState(position)
    val liveAccuracy by rememberUpdatedState(accuracy)
    LaunchedEffect(map, position != null) {
        val fix = livePosition
        if (fix != null && !followedFirstFix) {
            followedFirstFix = true
            camera = Camera(fix, maxOf(camera.zoom, LOCATION_ZOOM))
        }
    }

    val base = if (dark) Color(0xFF20292C) else Color(0xFFF5F4EE)
    val palette = remember(dark) { MapLayer.entries.associateWith { surfaceColor(it, dark) } }
    val text = if (dark) Color(0xFFF4F0ED) else Color(0xFF26332C)
    val labelBackground = if (dark) Color(0xE6252C2D) else Color(0xF5FFFFFF)
    val scaleLabels = listOf(20, 50, 100, 200, 500)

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
                    val visiblePaths = ArrayList<Path>()
                    val occupied = ArrayList<Rect>()
                    val labels = map.labels.map { label -> label to measure.measure(label.title, style = labelStyle) }
                    val placeLabels = places.asSequence()
                        .filter { map.bounds.distanceTo(it.position) <= 15f }
                        .sortedBy { it.kind.displayPriority() }
                        .map { it to measure.measure(it.title, style = placeStyle) }.toList()
                    val scaleText = scaleLabels.associateWith { measure.measure("$it 米", style = labelStyle) }
                    val fit = map.bounds.fit(size)
                    onDrawBehind {
                        val current = camera
                        val scale = fit * current.zoom
                        val origin = size.center - Offset(current.center.x, current.center.y) * scale
                        fun screen(point: MapPoint) = origin + Offset(point.x, point.y) * scale
                        val viewport = Rect(0f, 0f, size.width, size.height)
                        val worldView = Rect(-origin / scale, Size(size.width / scale, size.height / scale))
                        val groundView = worldView.inflate(maxOf(8f, 3.dp.toPx() / scale))

                        withTransform({
                            translate(origin.x, origin.y)
                            scale(scale, scale, Offset.Zero)
                        }) {
                            MapLayer.entries.forEach { layer ->
                                if (current.zoom < 1.65f && (layer == MapLayer.Steps || layer == MapLayer.ParkingStall)) return@forEach
                                visiblePaths.clear()
                                for ((path, bounds) in paths.getValue(layer)) {
                                    if (groundView.overlaps(bounds)) visiblePaths.add(path)
                                }
                                if (visiblePaths.isNotEmpty()) {
                                    drawGroundLayer(layer, visiblePaths, palette.getValue(layer), scale, dark)
                                }
                            }
                        }

                        if (current.zoom >= 1.30f) {
                            val radius = (current.zoom * 1.08f).coerceIn(2.4f, 4.5f).dp.toPx()
                            val treesInView = CampusBounds(worldView.left, worldView.top, worldView.right, worldView.bottom)
                            treeIndex.visibleTrees(treesInView, 20.dp.toPx() / scale)
                                .forEach { drawTree(screen(it), radius, dark) }
                        }

                        occupied.clear()
                        val fix = livePosition?.let(::screen)
                        if (fix != null && viewport.contains(fix)) {
                            occupied += Rect(fix, 19.dp.toPx())
                        }
                        val placeRadius = (if (current.zoom < 1.85f) 8.dp else 11.dp).toPx()
                        for ((place, layout) in placeLabels) {
                            if (current.zoom < 1.75f && place.kind.displayPriority() > 1) continue
                            val point = screen(place.position)
                            val iconArea = Rect(point, placeRadius).inflate(2.dp.toPx())
                            if (!viewport.overlaps(iconArea) || occupied.any { it.overlaps(iconArea) }) continue
                            drawPlaceIcon(place.kind, point, placeRadius)
                            occupied += iconArea

                            val box = labelBounds(layout, point.copy(y = point.y + placeRadius + 4.dp.toPx()), centerY = false)
                            if (viewport.overlaps(box) && occupied.none { it.overlaps(box) }) {
                                drawMapLabel(layout, box, labelBackground, text)
                                occupied += box
                            }
                        }
                        for ((label, layout) in labels) {
                            if (current.zoom < 1.6f && !label.important) continue
                            if (label.road && current.zoom < 1.8f) continue
                            val anchor = screen(label.position)
                            val box = labelBounds(layout, anchor)
                            if (!viewport.overlaps(box) || occupied.any { it.overlaps(box) }) continue
                            drawMapLabel(layout, box, labelBackground, text)
                            occupied += box
                        }

                        val scaleMeters = scaleLabels.lastOrNull { it * scale <= 74.dp.toPx() } ?: scaleLabels.first()
                        drawScale(scaleText.getValue(scaleMeters), scaleMeters * scale, labelBackground, text)
                    }
                },
        )
        // Compass updates invalidate the marker layer without redrawing the basemap.
        Box(
            Modifier.fillMaxSize().graphicsLayer().drawWithCache {
                val fit = map.bounds.fit(size)
                onDrawBehind {
                    val fix = livePosition ?: return@onDrawBehind
                    val current = camera
                    val scale = fit * current.zoom
                    val center = size.center + Offset(fix.x - current.center.x, fix.y - current.center.y) * scale
                    drawMyPosition(center, liveAccuracy * scale, heading.value)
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
                enabled = canZoomIn,
                onClick = { camera = camera.copy(zoom = (camera.zoom * 1.5f).coerceAtMost(MAX_ZOOM)) },
            ) { Text("+", color = colors.onSurface) }
            Button(
                modifier = Modifier.size(50.dp).semantics { contentDescription = "缩小地图" },
                insideMargin = PaddingValues(0.dp),
                enabled = canZoomOut,
                onClick = { camera = camera.copy(zoom = (camera.zoom / 1.5f).coerceAtLeast(1f)) },
            ) { Text("−", color = colors.onSurface) }
            if (locationEnabled) {
                val canRecenter = position != null || onSwitchToLocatedCampus != null
                Button(
                    modifier = Modifier.size(50.dp).semantics { contentDescription = "回到当前位置" },
                    insideMargin = PaddingValues(0.dp),
                    enabled = canRecenter,
                    onClick = {
                        val fix = livePosition
                        if (fix == null) onSwitchToLocatedCampus?.invoke()
                        else camera = Camera(fix, maxOf(camera.zoom, LOCATION_ZOOM))
                    },
                ) {
                    val tint = if (canRecenter) colors.primary else colors.onSurfaceVariantSummary
                    Box(Modifier.size(23.dp).drawWithCache {
                        val radius = size.minDimension * .31f
                        val stroke = 1.6.dp.toPx()
                        val arm = size.minDimension * .46f
                        onDrawBehind {
                            val midpoint = size.center
                            drawCircle(tint, radius, midpoint, style = Stroke(stroke))
                            drawCircle(tint, radius * .38f, midpoint)
                            for (axis in listOf(Offset(1f, 0f), Offset(-1f, 0f), Offset(0f, 1f), Offset(0f, -1f))) {
                                drawLine(tint, midpoint + axis * radius, midpoint + axis * arm, stroke, StrokeCap.Round)
                            }
                        }
                    })
                }
            }
        }
    }
}

private fun CampusPlaceKind.displayPriority(): Int = when (this) {
    CampusPlaceKind.Sport, CampusPlaceKind.Parcel, CampusPlaceKind.Books -> 0
    CampusPlaceKind.Landmark, CampusPlaceKind.Service -> 1
    CampusPlaceKind.Food, CampusPlaceKind.Market -> 2
    CampusPlaceKind.Parking -> 3
}

private fun surfaceColor(layer: MapLayer, dark: Boolean): Color = when (layer) {
    MapLayer.Grounds -> if (dark) Color(0xFF2C4037) else Color(0xFFE1EDD9)
    MapLayer.Green -> if (dark) Color(0xFF3A5544) else Color(0xFFC9E2B9)
    MapLayer.Water -> if (dark) Color(0xFF2C5267) else Color(0xFFACD9E8)
    MapLayer.Plaza -> if (dark) Color(0xFF585045) else Color(0xFFEDE1D1)
    MapLayer.Parking -> if (dark) Color(0xFF3B515A) else Color(0xFFD4E6EB)
    MapLayer.Track -> if (dark) Color(0xFF70484A) else Color(0xFFEAB8B3)
    MapLayer.Field -> if (dark) Color(0xFF457567) else Color(0xFFA4D5B7)
    MapLayer.Steps -> if (dark) Color(0xFF4B5055) else Color(0xFFDCDCDC)
    MapLayer.ParkingStall -> if (dark) Color(0xFF506771) else Color(0xFFBFD8E1)
    MapLayer.Road -> if (dark) Color(0xFF647175) else Color(0xFFB7BEB7)
    MapLayer.Path -> if (dark) Color(0xFF758078) else Color(0xFFB2C1AE)
    MapLayer.Crossing -> if (dark) Color(0xFFB5C3B8) else Color.White
    MapLayer.Building -> if (dark) Color(0xFF6B5961) else Color(0xFFE4CBD2)
}

private fun DrawScope.drawGroundLayer(layer: MapLayer, paths: List<Path>, color: Color, scale: Float, dark: Boolean) {
    val edging = if (dark) Color(0xFF8C9A8E) else Color(0xFFF9FCF5)
    when (layer) {
        MapLayer.Road, MapLayer.Path -> {
            val width = if (layer == MapLayer.Road) 8.8f else 3.6f
            val outline = Stroke(width = maxOf(width, 2.dp.toPx() / scale), cap = StrokeCap.Round, join = StrokeJoin.Round)
            val inner = Stroke(
                width = outline.width * 0.68f,
                cap = StrokeCap.Round,
                pathEffect = if (layer == MapLayer.Path) PathEffect.dashPathEffect(floatArrayOf(3f, 2.0f)) else null,
            )
            val fill = if (dark) Color(0xFF3D484B) else Color(0xFFFEFDF9)
            paths.forEach { drawPath(it, color, style = outline) }
            paths.forEach { drawPath(it, if (layer == MapLayer.Path) edging else fill, style = inner) }
        }
        MapLayer.Crossing -> {
            val stroke = Stroke(width = 4f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(1.5f, 1.4f)))
            paths.forEach { drawPath(it, color, style = stroke) }
        }
        MapLayer.Building -> {
            val shadow = if (dark) Color(0xFF27232A) else Color(0xFFC4B6B8)
            val border = Stroke(0.7.dp.toPx() / scale)
            translate(2.4f, 3.6f) { paths.forEach { drawPath(it, shadow) } }
            paths.forEach { drawPath(it, color) }
            paths.forEach { drawPath(it, edging.copy(alpha = .75f), style = border) }
        }
        MapLayer.Field, MapLayer.Track, MapLayer.ParkingStall, MapLayer.Water -> {
            val border = Stroke(0.65.dp.toPx() / scale)
            paths.forEach {
                drawPath(it, color)
                drawPath(it, edging.copy(alpha = .82f), style = border)
            }
        }
        else -> paths.forEach { drawPath(it, color) }
    }
}

private fun DrawScope.drawTree(point: Offset, radius: Float, dark: Boolean) {
    drawLine(Color(0xFF776348), point, point + Offset(0f, radius * .9f), radius * .26f, StrokeCap.Round)
    drawCircle(if (dark) Color(0xFF37704C) else Color(0xFF7EB174), radius, point - Offset(0f, radius * .2f))
    drawCircle(if (dark) Color(0xFF50885A) else Color(0xFFA3C972), radius * .62f, point - Offset(radius * .22f, radius * .5f))
}

private fun DrawScope.labelBounds(layout: TextLayoutResult, anchor: Offset, centerY: Boolean = true): Rect {
    val left = anchor.x - layout.size.width / 2f
    val top = if (centerY) anchor.y - layout.size.height / 2f else anchor.y
    return Rect(left, top, left + layout.size.width, top + layout.size.height)
        .inflate(2.dp.toPx())
}

private fun DrawScope.drawMapLabel(layout: TextLayoutResult, bounds: Rect, background: Color, text: Color) {
    drawRoundRect(background, bounds.topLeft, bounds.size, CornerRadius(3.dp.toPx()))
    drawText(layout, color = text, topLeft = bounds.topLeft + Offset(2.dp.toPx(), 2.dp.toPx()))
}

private fun DrawScope.drawScale(layout: TextLayoutResult, length: Float, background: Color, text: Color) {
    val left = 9.dp.toPx()
    val y = size.height - 12.dp.toPx()
    val padding = 5.dp.toPx()
    val top = y - layout.size.height - padding * 2
    drawRoundRect(background, Offset(left - padding, top), Size(maxOf(length, layout.size.width.toFloat()) + padding * 2, y - top + padding), CornerRadius(5.dp.toPx()))
    drawText(layout, color = text, topLeft = Offset(left, top + padding))
    drawLine(text, Offset(left, y), Offset(left + length, y), 1.3.dp.toPx())
    drawLine(text, Offset(left, y - padding / 1.5f), Offset(left, y), 1.3.dp.toPx())
    drawLine(text, Offset(left + length, y - padding / 1.5f), Offset(left + length, y), 1.3.dp.toPx())
}

private fun DrawScope.drawMyPosition(point: Offset, accuracyRadius: Float, heading: Float?) {
    val blue = Color(0xFF2D76F0)
    if (accuracyRadius.isFinite() && accuracyRadius > 0f) {
        drawCircle(blue.copy(alpha = 0.15f), radius = accuracyRadius, center = point)
    }
    if (heading != null) {
        val length = 19.dp.toPx()
        val width = 7.5.dp.toPx()
        rotate(heading, pivot = point) {
            drawPath(Path().apply {
                moveTo(point.x, point.y - length)
                lineTo(point.x - width, point.y - 3.dp.toPx())
                lineTo(point.x + width, point.y - 3.dp.toPx())
                close()
            }, blue)
        }
    }
    drawCircle(Color.White, radius = 7.dp.toPx(), center = point)
    drawCircle(blue, radius = 5.dp.toPx(), center = point)
}

private fun DrawScope.drawPlaceIcon(kind: CampusPlaceKind, center: Offset, radius: Float) {
    val color = when (kind) {
        CampusPlaceKind.Food -> Color(0xFFB65E37)
        CampusPlaceKind.Parking -> Color(0xFF3E76A1)
        CampusPlaceKind.Sport -> Color(0xFFAD4F63)
        CampusPlaceKind.Parcel -> Color(0xFFDB7938)
        CampusPlaceKind.Market -> Color(0xFF35795E)
        CampusPlaceKind.Landmark -> Color(0xFF80618F)
        CampusPlaceKind.Service -> Color(0xFF4F7773)
        CampusPlaceKind.Books -> Color(0xFF6771AC)
    }
    drawCircle(Color.White, radius = radius + 1.4.dp.toPx(), center = center)
    drawCircle(color, radius = radius, center = center)
    val factor = radius / 10f
    withTransform({
        translate(center.x, center.y)
        scale(factor, factor, Offset.Zero)
    }) {
        val stroke = Stroke(1.45f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) {
            drawLine(Color.White, Offset(x1, y1), Offset(x2, y2), 1.45f, StrokeCap.Round)
        }
        fun box() = drawRoundRect(Color.White, Offset(-4.5f, -4f), Size(9f, 8f), CornerRadius(0.8f), style = stroke)

        when (kind) {
            CampusPlaceKind.Food -> {
                line(-4.6f, -0.5f, 4.6f, -0.5f)
                drawArc(Color.White, 0f, 180f, false, Offset(-4.6f, -4f), Size(9.2f, 8.2f), style = stroke)
                line(-1.5f, -2.8f, -0.5f, -5f)
                line(1.5f, -2.8f, 2.5f, -5f)
            }
            CampusPlaceKind.Parking -> {
                drawPath(Path().apply {
                    moveTo(-2.6f, 5f); lineTo(-2.6f, -5f); lineTo(0.6f, -5f)
                    quadraticTo(5f, -5f, 3.6f, -1.5f)
                    quadraticTo(3.2f, 0f, 0.2f, 0f); lineTo(-2.6f, 0f)
                }, Color.White, style = stroke)
            }
            CampusPlaceKind.Sport -> {
                drawCircle(Color.White, 4.7f, Offset.Zero, style = stroke)
                line(-4.4f, -1.4f, 4.4f, 1.4f)
                drawArc(Color.White, -90f, 180f, false, Offset(-4f, -4.6f), Size(5f, 9.2f), style = stroke)
            }
            CampusPlaceKind.Parcel -> { box(); line(0f, -4f, 0f, 0f); line(-4f, 1.8f, 4f, 1.8f) }
            CampusPlaceKind.Market -> {
                drawRoundRect(Color.White, Offset(-4.5f, -2.6f), Size(9f, 7.2f), CornerRadius(0.8f), style = stroke)
                drawArc(Color.White, 180f, 180f, false, Offset(-2f, -5f), Size(4f, 5f), style = stroke)
            }
            CampusPlaceKind.Landmark -> {
                line(-5f, -1.5f, 0f, -5.5f); line(0f, -5.5f, 5f, -1.5f); line(-5f, -1.5f, 5f, -1.5f)
                line(-2.7f, -1.1f, -2.7f, 4f); line(2.7f, -1.1f, 2.7f, 4f); line(-5f, 4f, 5f, 4f)
            }
            CampusPlaceKind.Service -> {
                drawCircle(Color.White, 0.95f, Offset(0f, -3.4f))
                line(0f, -0.8f, 0f, 4.4f)
            }
            CampusPlaceKind.Books -> { box(); line(0f, -4f, 0f, 4f); line(-3f, -1.1f, -1.6f, -1.1f); line(1.5f, -1.1f, 3f, -1.1f) }
        }
    }
}
