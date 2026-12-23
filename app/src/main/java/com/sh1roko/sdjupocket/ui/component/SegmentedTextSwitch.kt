package com.sh1roko.sdjupocket.ui.component

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.data.local.CardEffect
import com.sh1roko.sdjupocket.ui.component.miuix.animation.DampedDragAnimation
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
private fun segmentTextColor(selected: Boolean): Color {
    val colors = MiuixTheme.colorScheme
    val base = if (selected) colors.primary else colors.onSurfaceVariantSummary
    val transparency = 1f - LocalCardStyle.current.opacity
    return lerp(base, colors.onSurface, (transparency * 0.85f).coerceAtMost(0.62f))
}

private val slide = tween<Float>(260, easing = CubicBezierEasing(0.22f, 0.72f, 0.2f, 1f))

@Composable
private fun rememberSegmentMotion(
    count: Int,
    selected: Int,
    direction: Float,
    onSelect: (Int) -> Unit,
): DampedDragAnimation {
    val scope = rememberCoroutineScope()
    val current by rememberUpdatedState(selected)
    val select by rememberUpdatedState(onSelect)
    val motion = remember(scope, count, direction) {
        var position = 0f
        var downX: Float? = null
        DampedDragAnimation(
            animationScope = scope,
            initialValue = selected.toFloat(),
            valueRange = 0f..(count - 1).toFloat(),
            visibilityThreshold = 0.001f,
            initialScale = 1f,
            pressedScale = 1.13f,
            onDragStarted = { downX = it.x },
            onDrag = { size, delta ->
                val width = size.width.coerceAtLeast(1) / count.toFloat()
                downX?.let { x ->
                    val logical = if (direction > 0) x else size.width - x
                    position = (logical / width).toInt().coerceIn(0, count - 1).toFloat()
                    downX = null
                }
                position = (position + direction * delta.x / width).coerceIn(valueRange)
                updateValue(position)
            },
            onDragStopped = {
                val index = position.roundToInt()
                updateValue(index.toFloat())
                if (index != current) select(index)
            },
            onDragCancelled = { updateValue(current.toFloat()) },
        )
    }
    LaunchedEffect(motion, selected) {
        if (motion.targetValue != selected.toFloat()) motion.animateToValue(selected.toFloat())
    }
    return motion
}

@Composable
fun SegmentedTextSwitch(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    equalWidth: Boolean = false,
    icons: List<ImageVector> = emptyList(),
    enabled: Boolean = true,
) {
    if (options.isEmpty()) return
    val count = options.size
    val liquid = LocalCardStyle.current.effect == CardEffect.Liquid && count > 1
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1f else -1f
    val motion = if (liquid) rememberSegmentMotion(count, selectedIndex, direction, onSelect) else null
    val position = if (!liquid) animateFloatAsState(selectedIndex.toFloat(), slide, label = "segment") else null
    val backdrop = if (liquid && supportsCardBlur) rememberLayerBackdrop() else null
    val shape = RoundedCornerShape(if (icons.isEmpty()) 9.dp else 12.dp)
    val primary = MiuixTheme.colorScheme.primary
    // Give every label a single line. On narrow screens scrolling takes priority over
    // thumb dragging, otherwise the glass selector would trap the off-screen tabs.
    val scroll = rememberScrollState()
    val overflow = scroll.maxValue > 0
    LaunchedEffect(selectedIndex, count, scroll.maxValue, scroll.viewportSize) {
        val extent = scroll.maxValue
        if (extent in 1 until Int.MAX_VALUE) {
            val center = (extent + scroll.viewportSize) * ((selectedIndex + 0.5f) / count)
            scroll.animateScrollTo((center - scroll.viewportSize / 2f).roundToInt().coerceIn(0, extent))
        }
    }
    BoxWithConstraints(modifier) {
        val minimum = if (equalWidth && constraints.hasBoundedWidth) maxWidth else 0.dp
        val frame = Modifier.horizontalScroll(scroll).widthIn(min = minimum).width(IntrinsicSize.Max)
        Box(frame) {
            val capture = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier
            Box(capture.cardControlSurface().padding(4.dp)) {
                if (backdrop == null) {
                    Box(Modifier.matchParentSize()) {
                        Box(
                            Modifier.fillMaxHeight().fillMaxWidth(1f / count)
                                .graphicsLayer {
                                    translationX = direction * size.width * (motion?.value ?: requireNotNull(position).value)
                                }
                                .background(primary.copy(alpha = 0.18f), shape),
                        )
                    }
                }
                Row(
                    Modifier.fillMaxWidth().height(IntrinsicSize.Min).selectableGroup()
                        .then(
                            if (motion != null && enabled && !overflow) Modifier.pointerInput(motion) {
                                motion.trackHorizontalDrag(this)
                            } else Modifier,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    options.forEachIndexed { index, label ->
                        val selected = index == selectedIndex
                        val tint = segmentTextColor(selected)
                        Row(
                            Modifier.weight(1f).fillMaxHeight()
                                .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                                .clip(shape)
                                .selectable(
                                    selected = selected,
                                    enabled = enabled,
                                    role = Role.Tab,
                                    interactionSource = null,
                                    indication = null,
                                    onClick = { onSelect(index) },
                                )
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            icons.getOrNull(index)?.let { Icon(it, null, Modifier.size(18.dp), tint = tint) }
                            Text(
                                label, maxLines = 1, softWrap = false,
                                style = if (equalWidth) MiuixTheme.textStyles.body1 else MiuixTheme.textStyles.footnote2,
                                color = tint,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                }
            }
            if (backdrop != null && motion != null) {
                Box(Modifier.matchParentSize().padding(4.dp)) {
                    Box(
                        Modifier.fillMaxHeight().fillMaxWidth(1f / count)
                            .graphicsLayer { translationX = direction * size.width * motion.value }
                            .liquidIndicator(backdrop, shape, motion),
                    )
                }
            }
        }
    }
}
