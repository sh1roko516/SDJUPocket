package com.sh1roko.sdjupocket.ui.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Transition only between actual readings. Never interpolate a fictitious balance or count. */
@Composable
internal fun MetricText(value: String, style: TextStyle = MiuixTheme.textStyles.title2) {
    AnimatedReading(value) { reading -> Text(reading, style = style) }
}

@Composable
internal fun AnimatedReading(value: String, content: @Composable (String) -> Unit) {
    AnimatedContent(
        targetState = value,
        modifier = Modifier.clearAndSetSemantics { text = AnnotatedString(value) },
        transitionSpec = {
            (slideInVertically(tween(225)) { it / 3 } + fadeIn(tween(165, delayMillis = 45))) togetherWith
                (slideOutVertically(tween(140)) { -it / 3 } + fadeOut(tween(100)))
        },
        label = "updated reading",
    ) { reading -> content(reading) }
}
