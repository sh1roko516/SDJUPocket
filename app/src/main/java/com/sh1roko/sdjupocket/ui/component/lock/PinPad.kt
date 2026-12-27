package com.sh1roko.sdjupocket.ui.component.lock

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.ui.component.busyShine
import com.sh1roko.sdjupocket.ui.component.resultEntrance
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Only the digit count is Compose state. Never save partial input in a Bundle. */
internal class PinInput(length: Int) {
    init { require(length > 0) }

    private val digits = CharArray(length)
    var filled by mutableIntStateOf(0)
        private set

    fun append(digit: Char, onFilled: (String) -> Unit) {
        if (digit !in '0'..'9') return
        digits[filled] = digit
        if (filled == digits.lastIndex) {
            val pin = digits.concatToString()
            clear()
            onFilled(pin)
        } else {
            filled++
        }
    }

    fun delete() {
        if (filled == 0) return
        filled--
        digits[filled] = '\u0000'
    }

    fun clear() {
        digits.fill('\u0000')
        filled = 0
    }
}

/** PIN 验证和存储由调用方负责，键盘只处理临时输入与反馈。 */
@Composable
internal fun PinPad(
    title: String,
    pinLength: Int,
    onPinEntered: (String) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    error: String? = null,
    busy: Boolean = false,
    onCancel: (() -> Unit)? = null,
    footer: @Composable (() -> Unit)? = null,
) {
    val input = remember(pinLength) { PinInput(pinLength) }
    DisposableEffect(input) { onDispose { input.clear() } }

    fun append(digit: Char) {
        if (!busy) input.append(digit, onPinEntered)
    }

    Box(modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth()
                .verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = title,
                style = MiuixTheme.textStyles.title2,
                color = MiuixTheme.colorScheme.onBackground,
            )
            if (subtitle != null) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = subtitle,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    textAlign = TextAlign.Center,
                )
            }
            Spacer(modifier = Modifier.height(28.dp))

            Row(
                modifier = Modifier.semantics { contentDescription = "已输入 ${input.filled} 位，共 $pinLength 位" },
                horizontalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                repeat(pinLength) { index ->
                    val fill = animateFloatAsState(
                        if (index < input.filled) 1f else 0f, tween(145), label = "PIN dot",
                    )
                    val palette = MiuixTheme.colorScheme
                    Box(
                        modifier = Modifier.size(14.dp)
                            .drawBehind {
                                val f = fill.value
                                drawCircle(
                                    lerp(palette.onSurfaceVariantSummary.copy(alpha = 0.25f), palette.primary, f),
                                    radius = size.minDimension * (0.4f + 0.1f * f),
                                )
                            },
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = error.orEmpty(),
                modifier = Modifier.resultEntrance(error).semantics { liveRegion = LiveRegionMode.Polite },
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(20.dp))

            // 数字键盘 3x4
            val keys = listOf(
                listOf("1", "2", "3"),
                listOf("4", "5", "6"),
                listOf("7", "8", "9"),
            )
            keys.forEach { row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    row.forEach { key ->
                        KeyButton(text = key, modifier = Modifier.weight(1f), enabled = !busy) { append(key[0]) }
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (onCancel == null) {
                    Spacer(Modifier.weight(1f))
                } else {
                    KeyButton(text = "取消", modifier = Modifier.weight(1f), isAction = true, enabled = !busy) {
                        input.clear()
                        onCancel()
                    }
                }
                KeyButton(text = "0", modifier = Modifier.weight(1f), enabled = !busy) { append('0') }
                KeyButton(text = "删除", modifier = Modifier.weight(1f), isAction = true, enabled = !busy) {
                    input.delete()
                }
            }
            if (footer != null) {
                Spacer(modifier = Modifier.height(20.dp))
                footer()
            }
            Spacer(modifier = Modifier.height(24.dp))
            Text(
                text = if (busy) "处理中…" else "PIN 仅保存在本机，不会上传",
                modifier = Modifier.busyShine(busy),
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}

@Composable
private fun KeyButton(
    text: String,
    modifier: Modifier = Modifier,
    isAction: Boolean = false,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (isAction) {
                    MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.10f)
                } else {
                    MiuixTheme.colorScheme.primary.copy(alpha = 0.10f)
                }
            )
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MiuixTheme.textStyles.title3,
            textAlign = TextAlign.Center,
            color = if (isAction) {
                MiuixTheme.colorScheme.onSurfaceVariantSummary
            } else {
                MiuixTheme.colorScheme.primary
            },
        )
    }
}
