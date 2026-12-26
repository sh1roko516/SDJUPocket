package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sh1roko.sdjupocket.ui.component.AnimatedReading
import java.time.LocalTime
import top.yukonga.miuix.kmp.theme.MiuixTheme

// Keep the hour, separator and minute slots stable even when the number of glyphs changes.
// Empty slots take no space. In particular, the 十 in 十九 → 二十 stays in the tens slot.
internal fun clockCells(label: String): List<String> = buildList {
    val start = label.indexOf(' ') + 1
    val split = label.indexOfAny(charArrayOf(':', '点'))
    val hour = label.substring(start, split)
    val rest = label.substring(split + 1)
    label.take(start).forEach { add(it.toString()) }
    add(hour.take(1))
    add(hour.drop(1))
    add(label[split].toString())
    if (label[split] == ':') {
        rest.forEach { add(it.toString()) }
    } else {
        val tens = rest.indexOf('十')
        add(if (tens < 0) rest.dropLast(1) else rest.take(tens))
        add(if (tens < 0) "" else "十")
        add(if (tens < 0) rest.takeLast(1) else rest.drop(tens + 1))
    }
}

@Composable
internal fun ClockReading(label: String, animate: Boolean) {
    val cells = remember(label) { clockCells(label) }
    val style = MiuixTheme.textStyles.title1.copy(
        fontWeight = FontWeight.Medium, color = MiuixTheme.colorScheme.primary,
        fontFeatureSettings = "tnum", textAlign = TextAlign.Center, fontSize = 40.sp,
    )
    // Fit the widest reading of the selected format once, so a change in seconds cannot resize the hour.
    val sample = when {
        '点' in label -> "下午 十一点五十九"
        ' ' in label -> "下午 88:88"
        else -> "88:88"
    } + if (label.count { it == ':' } == 2) ":88" else ""
    val measure = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxWidth().clearAndSetSemantics { text = AnnotatedString(label) }) {
        val width = constraints.maxWidth
        val (font, digitWidth) = remember(sample, width, measure, style, density) {
            with(density) {
                val natural = measure.measure(sample, style, softWrap = false).size.width.coerceAtLeast(1)
                // Separate glyphs round up to whole pixels.
                val scale = ((width - sample.length).toFloat() / natural).coerceIn(0.1f, 1f)
                val fitted = style.copy(fontSize = (style.fontSize.toPx() * scale).toSp())
                fitted to measure.measure("8", fitted).size.width.toDp()
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            cells.forEach { glyph ->
                val render: @Composable (String) -> Unit = { value ->
                    if (value.isNotEmpty()) {
                        BasicText(
                            value, style = font, softWrap = false, maxLines = 1,
                            modifier = if (value[0].isDigit()) Modifier.width(digitWidth) else Modifier,
                        )
                    }
                }
                if (animate && glyph != ":" && glyph != " " && glyph != "点") {
                    AnimatedReading(glyph, render)
                } else render(glyph)
            }
        }
    }
}

private const val DIAL_SECONDS = 12 * 60 * 60
private val handEasing = CubicBezierEasing(0.2f, 0.75f, 0.25f, 1f)

internal fun dialTime(time: LocalTime, seconds: Boolean): Int =
    (time.hour % 12) * 3600 + time.minute * 60 + if (seconds) time.second else 0

/** Only animate a normal tick. A resume or time correction should immediately show the new time. */
internal fun dialTickStart(previous: Int, target: Int, seconds: Boolean): Int {
    val step = if (seconds) 1 else 60
    return if ((previous + step) % DIAL_SECONDS == target) target - step else target
}

@Composable
internal fun ClockDial(time: LocalTime, seconds: Boolean, animate: Boolean, diameter: Dp) {
    val target = dialTime(time, seconds)
    val hands = remember(seconds, animate) { Animatable(target.toFloat()) }
    if (animate) LaunchedEffect(target) {
        val start = dialTickStart(hands.value.toInt(), target, seconds)
        hands.snapTo(start.toFloat())
        if (start != target) hands.animateTo(target.toFloat(), tween(if (seconds) 300 else 420, easing = handEasing))
    }
    val colors = MiuixTheme.colorScheme
    Canvas(Modifier.size(diameter)) {
        // Read one animation in the draw phase, keeping the hands synchronized without recomposing text.
        val position = if (animate) hands.value else target.toFloat()
        val radius = size.minDimension / 2
        drawCircle(colors.primary.copy(alpha = 0.09f))
        repeat(12) { index ->
            rotate(index * 30f) {
                drawCircle(colors.primary.copy(alpha = if (index % 3 == 0) 1f else 0.4f),
                    if (index % 3 == 0) 2.dp.toPx() else 1.dp.toPx(), Offset(center.x, radius * 0.17f))
            }
        }
        rotate(position / 120f) {
            drawLine(colors.onSurface, center, Offset(center.x, radius * 0.57f), 4.dp.toPx(), StrokeCap.Round)
        }
        rotate(position % 3600f / 10f) {
            drawLine(colors.primary, center, Offset(center.x, radius * 0.32f), 3.dp.toPx(), StrokeCap.Round)
        }
        if (seconds) rotate(position % 60f * 6f) {
            drawLine(colors.primary, Offset(center.x, radius * 1.16f), Offset(center.x, radius * 0.24f),
                1.dp.toPx(), StrokeCap.Round)
        }
        drawCircle(colors.primary, 3.dp.toPx())
    }
}
