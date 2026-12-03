package com.sh1roko.sdjupocket.ui.screen.about

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.sh1roko.sdjupocket.R
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text

private const val DURATION_MILLIS = 8_100
private const val STAGE_WIDTH = 840f
private const val STAGE_HEIGHT = 205f
private val Paper = Color(0xFFFEFEFE)
private val Graphite = Color(0xFF403A39)
private val EmblemRed = Color(0xFF922036)

@Composable
internal fun SchoolEmblemDialog(onDismiss: () -> Unit) {
    var replay by remember { mutableIntStateOf(0) }
    Dialog(onDismissRequest = onDismiss) {
        Card {
            SchoolEmblemAnimation(replay)
            Row(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Button(onClick = { replay++ }, modifier = Modifier.weight(1f)) { Text("重播") }
                Button(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("关闭") }
            }
        }
    }
}

@Composable
private fun SchoolEmblemAnimation(replay: Int) {
    val time = remember { Animatable(0f) }
    val emblem = painterResource(R.drawable.easter_emblem)
    val outline = painterResource(R.drawable.easter_emblem_outline)
    val mottoLeft = painterResource(R.drawable.easter_motto_left)
    val mottoRight = painterResource(R.drawable.easter_motto_right)
    LaunchedEffect(replay) {
        time.snapTo(0f)
        time.animateTo(DURATION_MILLIS / 1000f, tween(DURATION_MILLIS, easing = LinearEasing))
    }

    Canvas(
        modifier = Modifier.fillMaxWidth().aspectRatio(STAGE_WIDTH / STAGE_HEIGHT)
            .background(Paper)
            .semantics { contentDescription = "上海电机学院校徽，明德至善，博学笃行" },
    ) {
        val seconds = time.value
        scale(size.width / STAGE_WIDTH, size.height / STAGE_HEIGHT, pivot = Offset.Zero) {
            drawEmblem(outline, emblem, seconds)
            drawMotto(mottoLeft, Offset(57f, 56f), Size(265f, 86f), phase(seconds, 5.45f, 6.42f))
            drawMotto(mottoRight, Offset(510f, 52f), Size(278f, 91f), phase(seconds, 5.55f, 6.62f))
        }
    }
}

private fun DrawScope.drawEmblem(outline: Painter, emblem: Painter, seconds: Float) {
    val pose = phase(seconds, 0.85f, 2.95f)
    val diameter = 185f - 42f * pose
    val center = Offset(STAGE_WIDTH / 2f, STAGE_HEIGHT / 2f)
    val sketch = phase(seconds, 0f, 1.75f)
    val coloring = phase(seconds, 4.05f, 4.85f)
    val shading = phase(seconds, 2.10f, 3.18f) * (1f - 0.58f * phase(seconds, 3.48f, 4.15f))
    val outlineAlpha = 0.82f * phase(seconds, 0f, 0.68f) * (1f - coloring)

    rotate(-17f * (1f - pose), pivot = center) {
        translate(center.x - diameter / 2f, center.y - diameter / 2f) {
            val emblemSize = Size(diameter, diameter)
            if (outlineAlpha > 0f) {
                // Two offset passes give the pencil outline a faint leading edge.
                drawPencilPass(outline, emblemSize, (sketch + 0.16f).coerceAtMost(1f), outlineAlpha * 0.32f)
                drawPencilPass(outline, emblemSize, sketch, outlineAlpha)
            }
            val inkAlpha = shading + (1f - shading) * coloring
            if (inkAlpha > 0f) {
                with(emblem) {
                    draw(emblemSize, alpha = inkAlpha, colorFilter = ColorFilter.tint(lerp(Graphite, EmblemRed, coloring)))
                }
            }
        }
    }
}

private fun DrawScope.drawPencilPass(painter: Painter, size: Size, reveal: Float, alpha: Float) {
    val edge = (size.width + 48f) * reveal
    val mask = Path().apply {
        moveTo(0f, 0f)
        lineTo(edge, 0f)
        lineTo((edge - 48f).coerceAtLeast(0f), size.height)
        lineTo(0f, size.height)
        close()
    }
    clipPath(mask) {
        with(painter) { draw(size, alpha = alpha, colorFilter = ColorFilter.tint(Graphite)) }
    }
}

private fun DrawScope.drawMotto(painter: Painter, origin: Offset, size: Size, visibility: Float) {
    if (visibility <= 0f) return
    translate(origin.x, origin.y + 6f * (1f - visibility)) {
        with(painter) { draw(size, alpha = visibility) }
    }
}

private fun phase(seconds: Float, start: Float, end: Float): Float =
    FastOutSlowInEasing.transform(((seconds - start) / (end - start)).coerceIn(0f, 1f))
