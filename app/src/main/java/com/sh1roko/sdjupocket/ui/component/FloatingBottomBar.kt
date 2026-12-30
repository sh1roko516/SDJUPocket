// Adapted from compose-miuix-ui example (IosLiquidGlassNavigationBar) — Apache 2.0.

package com.sh1roko.sdjupocket.ui.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastCoerceIn
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.launch
import com.sh1roko.sdjupocket.ui.component.liquid.InnerShadow
import com.sh1roko.sdjupocket.ui.component.liquid.innerShadow
import com.sh1roko.sdjupocket.ui.component.liquid.lens
import com.sh1roko.sdjupocket.ui.component.liquid.rememberCombinedBackdrop
import com.sh1roko.sdjupocket.ui.component.liquid.vibrancy
import com.sh1roko.sdjupocket.ui.component.miuix.animation.DampedDragAnimation
import com.sh1roko.sdjupocket.ui.component.miuix.animation.InteractiveHighlight
import com.sh1roko.sdjupocket.ui.theme.LocalIsDarkTheme
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.blur
import top.yukonga.miuix.kmp.blur.drawBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.theme.LocalContentColor
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

val LocalFloatingBottomBarTabScale = staticCompositionLocalOf { { 1f } }

@Composable
fun RowScope.FloatingBottomBarItem(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isPage: Boolean = true,
    content: @Composable ColumnScope.() -> Unit
) {
    val scale = LocalFloatingBottomBarTabScale.current
    Column(
        modifier
            .semantics(mergeDescendants = true) {
                if (isPage) this.selected = selected
                role = if (isPage) Role.Tab else Role.Button
                onClick {
                    onClick()
                    true
                }
            }
            .onKeyEvent { event ->
                val activationKey = event.key == Key.Enter ||
                        event.key == Key.NumPadEnter || event.key == Key.Spacebar
                if (activationKey) {
                    if (event.type == KeyEventType.KeyUp) onClick()
                    true
                } else false
            }
            .focusable()
            .fillMaxHeight()
            .weight(1f)
            .graphicsLayer {
                val scale = scale()
                scaleX = scale
                scaleY = scale
            },
        verticalArrangement = Arrangement.spacedBy(1.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content
    )
}

private class FloatingHighlight(val surface: Modifier, val reflection: Modifier)

@Composable
fun FloatingBottomBar(
    modifier: Modifier = Modifier,
    selectedIndex: Int,
    onSelected: (index: Int) -> Unit,
    backdrop: Backdrop?,
    tabsCount: Int,
    isPage: (Int) -> Boolean = { true },
    isBlurEnabled: Boolean = true,
    content: @Composable RowScope.((Int) -> Unit) -> Unit
) {
    val pillShape = FloatingBarShape
    val accentColor = MiuixTheme.colorScheme.primary
    val tabContentColor = MiuixTheme.colorScheme.onSurface
    val density = LocalDensity.current
    val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val animationScope = rememberCoroutineScope()

    var tabWidthPx by remember { mutableFloatStateOf(0f) }
    var totalWidthPx by remember { mutableFloatStateOf(0f) }

    // Replacing a gesture in mid-drag can skip its release callback.
    val offsetAnimation = remember(tabsCount, density, isLtr) { Animatable(0f) }
    val rubberBandPx = with(density) { 4.dp.toPx() }
    val panelOffset by remember(offsetAnimation, rubberBandPx) {
        derivedStateOf {
            if (totalWidthPx == 0f) {
                0f
            } else {
                val fraction = (offsetAnimation.value / totalWidthPx).fastCoerceIn(-1f, 1f)
                rubberBandPx * fraction.sign * EaseOut.transform(abs(fraction))
            }
        }
    }

    var currentIndex by remember { mutableIntStateOf(selectedIndex) }
    val onSelectedUpdated by rememberUpdatedState(onSelected)
    val pageAt by rememberUpdatedState(isPage)

    fun indexAt(positionX: Float): Int {
        if (tabWidthPx == 0f) return currentIndex
        val horizontalPaddingPx = with(density) { 4.dp.toPx() }
        val logicalX = if (isLtr) positionX else totalWidthPx - positionX
        return ((logicalX - horizontalPaddingPx) / tabWidthPx)
            .toInt()
            .coerceIn(0, tabsCount - 1)
    }

    val dampedDragAnimation = remember(animationScope, tabsCount, density, isLtr) {
        // A fast tap can end while Animatable is still cancelling the previous spring.
        // Decide the tab from the pointer immediately, independently of animation progress.
        var dragPosition = selectedIndex.toFloat()
        var pressedIndex = selectedIndex
        DampedDragAnimation(
            animationScope = animationScope,
            initialValue = selectedIndex.toFloat(),
            valueRange = 0f..(tabsCount - 1).toFloat(),
            visibilityThreshold = 0.001f,
            initialScale = 1f,
            pressedScale = 78f / 56f,
            canDrag = { offset ->
                offset.x in 0f..totalWidthPx
            },
            acceptRelease = { position, size ->
                // Page swipes remain fluid. Opening a shortcut requires an explicit tap
                // within the same slot, never a swipe past it or a release above the bar.
                val target = dragPosition.roundToInt()
                pageAt(target) || (pressedIndex == target && position.x >= 0 && position.x < size.width &&
                    position.y >= 0 && position.y < size.height && indexAt(position.x) == target)
            },
            onDragStarted = { position ->
                pressedIndex = indexAt(position.x)
                dragPosition = pressedIndex.toFloat()
                updateValue(dragPosition)
            },
            onDragStopped = {
                val targetIndex = dragPosition.roundToInt()
                if (currentIndex != targetIndex) {
                    if (pageAt(targetIndex)) currentIndex = targetIndex
                    onSelectedUpdated(targetIndex)
                }
                // A folder or shortcut never owns the active pill.
                if (dragPosition != currentIndex.toFloat()) updateValue(currentIndex.toFloat())
                animationScope.launch {
                    offsetAnimation.animateTo(0f, spring(1f, 300f, 0.5f))
                }
            },
            onDragCancelled = {
                updateValue(currentIndex.toFloat())
                animationScope.launch {
                    offsetAnimation.animateTo(0f, spring(1f, 300f, 0.5f))
                }
            },
            onDrag = { _, dragAmount ->
                if (tabWidthPx > 0f && dragAmount.x != 0f) {
                    val delta = dragAmount.x / tabWidthPx * if (isLtr) 1f else -1f
                    dragPosition = (dragPosition + delta).coerceIn(valueRange)
                    updateValue(dragPosition)
                    animationScope.launch {
                        offsetAnimation.snapTo(offsetAnimation.value + dragAmount.x)
                    }
                }
            }
        )
    }

    // A tap is optimistic. The parent can reject it after another window changes
    // the available modules, leaving selectedIndex unchanged. Reconcile either change
    // so the pill returns and a second tap on the same tab can request it again.
    LaunchedEffect(selectedIndex, currentIndex, dampedDragAnimation) {
        if (currentIndex != selectedIndex) {
            currentIndex = selectedIndex
            dampedDragAnimation.animateToValue(selectedIndex.toFloat())
        }
    }

    val activateTab: (Int) -> Unit = { index ->
        if (index in 0 until tabsCount) {
            if (currentIndex != index) {
                if (pageAt(index)) currentIndex = index
                onSelectedUpdated(index)
            }
            dampedDragAnimation.animateToValue(currentIndex.toFloat())
        }
    }

    // InteractiveHighlight 在构造时就编译 AGSL。实色栏不应加载着色器或创建采样层。
    val highlight = if (isBlurEnabled && backdrop != null && supportsCardBlur) {
        remember(animationScope, dampedDragAnimation) {
            try {
                val effect = InteractiveHighlight(
                    animationScope = animationScope,
                    position = { size, _ ->
                        Offset(
                            if (isLtr) (dampedDragAnimation.value + 0.5f) * tabWidthPx + panelOffset
                            else size.width - (dampedDragAnimation.value + 0.5f) * tabWidthPx + panelOffset,
                            size.height / 2f
                        )
                    }
                )
                FloatingHighlight(effect.modifier.then(effect.gestureModifier), effect.modifier)
            } catch (_: RuntimeException) {
                // 某些设备的着色器编译可能失败，仍保留实色选中态及拖动。
                null
            }
        }
    } else null
    val style = rememberFloatingBarStyle(highlight != null)
    val containerColor = style.containerColor

    Box(
        modifier = modifier,
        contentAlignment = Alignment.CenterStart
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .onGloballyPositioned { coords ->
                    totalWidthPx = coords.size.width.toFloat()
                    val contentWidthPx = totalWidthPx - with(density) { 8.dp.toPx() }
                    tabWidthPx = (contentWidthPx / tabsCount).coerceAtLeast(0f)
                }
                .selectableGroup()
                .graphicsLayer { translationX = panelOffset }
                .floatingBarSurface(
                    style = style,
                    backdrop = backdrop,
                    isBlurEnabled = highlight != null,
                    layerBlock = {
                        val width = size.width.coerceAtLeast(1f)
                        val s = lerp(1f, 1f + 16.dp.toPx() / width, dampedDragAnimation.pressProgress)
                        scaleX = s
                        scaleY = s
                    },
                )
                .then(highlight?.surface ?: Modifier)
                .then(dampedDragAnimation.modifier)
                .height(FloatingBarHeight)
                .padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CompositionLocalProvider(LocalContentColor provides tabContentColor) {
                content(activateTab)
            }
        }

        val combinedBackdrop = if (highlight != null && backdrop != null) {
            val tabsBackdrop = rememberLayerBackdrop()
            CompositionLocalProvider(
                LocalFloatingBottomBarTabScale provides {
                    lerp(1f, 1.2f, dampedDragAnimation.pressProgress)
                },
                LocalContentColor provides accentColor,
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clearAndSetSemantics {}
                        .alpha(0f)
                        .layerBackdrop(tabsBackdrop)
                        .graphicsLayer { translationX = panelOffset }
                        .drawBackdrop(
                            backdrop = backdrop,
                            shape = { pillShape },
                            effects = {
                                vibrancy()
                                blur(2.dp.toPx(), 2.dp.toPx())
                                lens(
                                    refractionHeight = 16.dp.toPx(),
                                    refractionAmount = 12.dp.toPx(),
                                )
                            },
                            onDrawSurface = { drawRect(containerColor) },
                        )
                        .then(highlight.reflection)
                        .height(56.dp)
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    content = { content(activateTab) }
                )
            }
            rememberCombinedBackdrop(backdrop, tabsBackdrop)
        } else null

        if (tabWidthPx > 0f) {
            val tabWidthDp = with(density) { tabWidthPx.toDp() }
            if (combinedBackdrop != null) {
                Box(
                    Modifier
                        .padding(horizontal = 4.dp)
                        .graphicsLayer {
                            val progressOffset = dampedDragAnimation.value * tabWidthPx
                            translationX = if (isLtr) progressOffset + panelOffset else -progressOffset + panelOffset
                        }
                        .liquidIndicator(combinedBackdrop, pillShape, dampedDragAnimation)
                        .height(56.dp)
                        .width(tabWidthDp)
                )
            } else {
                Box(
                    Modifier
                        .padding(horizontal = 4.dp)
                        .graphicsLayer {
                            val progressOffset = dampedDragAnimation.value * tabWidthPx
                            translationX = if (isLtr) progressOffset + panelOffset else -progressOffset + panelOffset
                        }
                        .clip(pillShape)
                        .background(accentColor.copy(alpha = 0.15f), pillShape)
                        .height(56.dp)
                        .width(tabWidthDp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    CompositionLocalProvider(LocalContentColor provides accentColor) {
                        Row(
                            Modifier
                                .clearAndSetSemantics {}
                                .wrapContentWidth(align = Alignment.Start, unbounded = true)
                                .requiredWidth(with(density) { (totalWidthPx - 8.dp.toPx()).toDp() })
                                .height(56.dp)
                                .graphicsLayer {
                                    val progressOffset = dampedDragAnimation.value * tabWidthPx
                                    translationX = if (isLtr) -progressOffset else progressOffset
                                },
                            verticalAlignment = Alignment.CenterVertically,
                            content = { content(activateTab) },
                        )
                    }
                }
            }
        }
    }
}

/** The navigation pill and segmented switches use the same lens, velocity stretch and edge light. */
@Composable
internal fun Modifier.liquidIndicator(
    backdrop: Backdrop,
    shape: Shape,
    motion: DampedDragAnimation,
): Modifier {
    val isInDark = LocalIsDarkTheme.current
    val pillHighlight = rememberGravityRotatedHighlight(iosIndicatorSpecular, extraDegrees = 90f)
    return this
        .drawBackdrop(
            backdrop = backdrop,
            shape = { shape },
            effects = {
                val progress = motion.pressProgress
                lens(
                    refractionHeight = 10.dp.toPx() * progress,
                    refractionAmount = 14.dp.toPx() * progress,
                    depthEffect = true,
                    chromaticAberration = 0.5f,
                )
            },
            highlight = { pillHighlight.value.copy(alpha = motion.pressProgress) },
            layerBlock = {
                scaleX = motion.scaleX
                scaleY = motion.scaleY
                val velocity = motion.velocity / 10f
                scaleX /= 1f - (velocity * 0.75f).fastCoerceIn(-0.2f, 0.2f)
                scaleY *= 1f - (velocity * 0.25f).fastCoerceIn(-0.2f, 0.2f)
            },
            onDrawSurface = {
                val progress = motion.pressProgress
                drawRect(
                    color = if (!isInDark) Color.Black.copy(alpha = 0.1f) else Color.White.copy(alpha = 0.1f),
                    alpha = 1f - progress,
                )
                drawRect(Color.Black.copy(alpha = 0.03f * progress))
            },
        )
        .innerShadow(shape = shape) {
            InnerShadow(
                radius = 8.dp * motion.pressProgress,
                color = Color.Black.copy(alpha = 0.15f),
                alpha = motion.pressProgress,
            )
        }
}
