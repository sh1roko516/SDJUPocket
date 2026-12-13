package com.sh1roko.sdjupocket.ui.screen.appearance

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.sh1roko.sdjupocket.data.local.WallpaperCropRect
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 每按一次缩放按钮变化的倍数 */
private const val ZOOM_STEP = 1.25f
private val TOP_BAR_HEIGHT = 56.dp
private val BOTTOM_PANEL_HEIGHT = 116.dp
private val FRAME_MARGIN = 12.dp
private val TransformOriginTopLeft = TransformOrigin(0f, 0f)

/**
 * 壁纸裁剪：像选头像那样双指缩放、拖动，把要用的部分框进与屏幕同比例的裁剪框。
 * 框外的图片压暗；「使用」时把框内区域交给 [onConfirm]，取消则丢弃刚选的图。
 */
@Composable
internal fun WallpaperCropDialog(
    preview: ImageBitmap,
    busy: Boolean,
    error: String?,
    onCancel: () -> Unit,
    onConfirm: (WallpaperCropRect) -> Unit,
) {
    Dialog(
        onDismissRequest = { if (!busy) onCancel() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        BackHandler(enabled = !busy) { onCancel() }
        val colors = MiuixTheme.colorScheme
        val density = LocalDensity.current
        BoxWithConstraints(Modifier.fillMaxSize().background(colors.background)) {
            // 裁剪框与窗口同比例：框里的内容就是壁纸铺满屏幕后看到的样子
            val windowAspect = constraints.maxWidth.toFloat() / constraints.maxHeight.coerceAtLeast(1)
            val topInsets = WindowInsets.statusBars.getTop(density)
            val bottomInsets = WindowInsets.navigationBars.getBottom(density)
            val margin = with(density) { FRAME_MARGIN.toPx() }
            val chrome = with(density) { TOP_BAR_HEIGHT.toPx() + BOTTOM_PANEL_HEIGHT.toPx() }
            val middleWidth = constraints.maxWidth.toFloat()
            val middleHeight = (constraints.maxHeight - topInsets - bottomInsets).toFloat() - chrome
            var frameWidth = middleWidth - margin * 2f
            var frameHeight = frameWidth / windowAspect
            val availableHeight = (middleHeight - margin * 2f).coerceAtLeast(1f)
            if (frameHeight > availableHeight) {
                frameHeight = availableHeight
                frameWidth = frameHeight * windowAspect
            }
            frameWidth = frameWidth.coerceAtLeast(1f)
            frameHeight = frameHeight.coerceAtLeast(1f)
            val frameLeft = (middleWidth - frameWidth) / 2f
            val frameTop = (middleHeight - frameHeight) / 2f

            val geometry = remember(preview, frameWidth, frameHeight) {
                WallpaperCropGeometry(preview.width.toFloat(), preview.height.toFloat(), frameWidth, frameHeight)
            }
            var state by remember(geometry) { mutableStateOf(geometry.initial) }
            val scope = rememberCoroutineScope()
            var animation by remember(geometry) { mutableStateOf<Job?>(null) }
            DisposableEffect(geometry) {
                onDispose { animation?.cancel() }
            }
            fun animateTo(target: WallpaperCropState) {
                animation?.cancel()
                val start = state
                animation = scope.launch {
                    animate(0f, 1f, animationSpec = tween(240, easing = FastOutSlowInEasing)) { fraction, _ ->
                        state = WallpaperCropState(
                            zoom = start.zoom + (target.zoom - start.zoom) * fraction,
                            offsetX = start.offsetX + (target.offsetX - start.offsetX) * fraction,
                            offsetY = start.offsetY + (target.offsetY - start.offsetY) * fraction,
                        )
                    }
                }
            }
            val scale = geometry.displayScale(state)

            Column(Modifier.fillMaxSize()) {
                Spacer(Modifier.height(with(density) { topInsets.toDp() }))
                Row(
                    modifier = Modifier.fillMaxWidth().height(TOP_BAR_HEIGHT).padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TopBarAction("取消", enabled = !busy, onClick = onCancel)
                    Text(
                        text = "选择壁纸区域",
                        style = MiuixTheme.textStyles.title4,
                        color = colors.onBackground,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f),
                    )
                    TopBarAction(if (busy) "处理中…" else "使用", enabled = !busy) {
                        animation?.cancel()
                        onConfirm(geometry.cropRect(state))
                    }
                }
                error?.let { message ->
                    Text(
                        text = message,
                        style = MiuixTheme.textStyles.footnote1,
                        color = colors.error,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp),
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(with(density) { middleHeight.toDp() })
                        .clipToBounds()
                        // 拖动和缩放在整块区域都生效，不必把手指按在框里
                        .pointerInput(geometry, frameLeft, frameTop, busy) {
                            detectTransformGestures { centroid, pan, zoom, _ ->
                                if (!busy) {
                                    animation?.cancel()
                                    state = geometry.transform(
                                        state, zoom, pan.x, pan.y, centroid.x - frameLeft, centroid.y - frameTop,
                                    )
                                }
                            }
                        }
                        .pointerInput(geometry, busy) {
                            detectTapGestures(onDoubleTap = { if (!busy) animateTo(geometry.initial) })
                        },
                ) {
                    Image(
                        bitmap = preview,
                        contentDescription = "壁纸预览",
                        modifier = Modifier
                            .graphicsLayer {
                                translationX = frameLeft + state.offsetX
                                translationY = frameTop + state.offsetY
                                scaleX = scale
                                scaleY = scale
                                transformOrigin = TransformOriginTopLeft
                            }
                            .size(with(density) { preview.width.toDp() }, with(density) { preview.height.toDp() }),
                    )
                    Canvas(Modifier.matchParentSize()) {
                        val scrim = Color.Black.copy(alpha = 0.62f)
                        val right = frameLeft + frameWidth
                        val bottom = frameTop + frameHeight
                        drawRect(scrim, Offset.Zero, Size(size.width, frameTop))
                        drawRect(scrim, Offset(0f, bottom), Size(size.width, size.height - bottom))
                        drawRect(scrim, Offset(0f, frameTop), Size(frameLeft, frameHeight))
                        drawRect(scrim, Offset(right, frameTop), Size(size.width - right, frameHeight))
                        drawRect(
                            color = Color.White.copy(alpha = 0.86f),
                            topLeft = Offset(frameLeft, frameTop),
                            size = Size(frameWidth, frameHeight),
                            style = Stroke(1.dp.toPx()),
                        )
                    }
                }

                Column(
                    modifier = Modifier.fillMaxWidth().height(BOTTOM_PANEL_HEIGHT),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TopBarAction(
                            label = "缩小",
                            enabled = !busy && state.zoom > 1f,
                        ) {
                            animateTo(geometry.transform(state, 1f / ZOOM_STEP, 0f, 0f, frameWidth / 2f, frameHeight / 2f))
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = "${(state.zoom * 100).toInt()}%",
                            style = MiuixTheme.textStyles.footnote1,
                            color = colors.onSurfaceVariantSummary,
                        )
                        Spacer(Modifier.width(12.dp))
                        TopBarAction(
                            label = "放大",
                            enabled = !busy && state.zoom < WallpaperCropGeometry.MAX_ZOOM,
                        ) {
                            animateTo(geometry.transform(state, ZOOM_STEP, 0f, 0f, frameWidth / 2f, frameHeight / 2f))
                        }
                    }
                    Text(
                        text = "双指缩放、拖动选择要用的区域，双击复位",
                        style = MiuixTheme.textStyles.footnote2,
                        color = colors.onSurfaceVariantSummary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 24.dp),
                    )
                }
                Spacer(Modifier.height(with(density) { bottomInsets.toDp() }))
            }
        }
    }
}
