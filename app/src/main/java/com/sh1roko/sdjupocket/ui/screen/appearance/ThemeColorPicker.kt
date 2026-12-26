package com.sh1roko.sdjupocket.ui.screen.appearance

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import com.sh1roko.sdjupocket.ui.component.SettingsReveal
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.sh1roko.sdjupocket.data.local.ThemeColorMode
import com.sh1roko.sdjupocket.ui.component.SettingChoiceRow
import com.sh1roko.sdjupocket.ui.component.SettingsRow
import com.sh1roko.sdjupocket.ui.component.SettingsRowDivider
import com.sh1roko.sdjupocket.ui.component.SettingsSection
import com.sh1roko.sdjupocket.ui.component.resultEntrance
import java.util.Locale
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun ThemeColorSettings(
    mode: ThemeColorMode,
    manualColor: Int,
    hasWallpaper: Boolean,
    onModeChange: (ThemeColorMode) -> Unit,
    onOpenPalette: () -> Unit,
) {
    SettingsSection("主题色") {
        SettingChoiceRow(
            title = "默认主题色",
            selected = mode == ThemeColorMode.Default,
            onClick = { onModeChange(ThemeColorMode.Default) },
        )
        SettingsRowDivider()
        val isManual = mode == ThemeColorMode.Manual
        SettingsRow(
            title = "调色板",
            subtitle = if (isManual) "使用中 · ${formatHex(manualColor)}" else formatHex(manualColor),
            modifier = Modifier.semantics { selected = isManual },
            onClick = onOpenPalette,
            trailing = { ColorSwatch(Color(manualColor), Modifier.size(24.dp)) },
        )
        SettingsRowDivider()
        Crossfade(hasWallpaper, animationSpec = tween(175), label = "wallpaper color source") { available ->
            if (available) {
                SettingChoiceRow(
                    title = "壁纸莫奈取色",
                    subtitle = "随应用壁纸变化",
                    selected = mode == ThemeColorMode.Wallpaper,
                    onClick = { onModeChange(ThemeColorMode.Wallpaper) },
                )
            } else {
                SettingsRow(
                    title = "壁纸莫奈取色",
                    subtitle = "添加壁纸后可用",
                )
            }
        }
    }
}

@Composable
internal fun ThemeColorPicker(
    initialColor: Int,
    onDismiss: () -> Unit,
    onApply: (Int) -> Unit,
    title: String = "主题色调色板",
) {
    val initialHsv = remember(initialColor) { FloatArray(3).also { AndroidColor.colorToHSV(initialColor, it) } }
    var hue by rememberSaveable { mutableFloatStateOf(initialHsv[0]) }
    var saturation by rememberSaveable { mutableFloatStateOf(initialHsv[1]) }
    var brightness by rememberSaveable { mutableFloatStateOf(initialHsv[2]) }
    var hex by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(hexField(initialColor))
    }
    val parsedColor = parseHex(hex.text)

    Dialog(onDismissRequest = onDismiss) {
        Card(modifier = Modifier.resultEntrance()) {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(title, style = MiuixTheme.textStyles.title3)
                ColorPlane(hue, saturation, brightness) { newSaturation, newBrightness ->
                    saturation = newSaturation
                    brightness = newBrightness
                    hex = hexField(AndroidColor.HSVToColor(floatArrayOf(hue, saturation, brightness)))
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("色相", style = MiuixTheme.textStyles.footnote1)
                    Slider(
                        value = hue,
                        onValueChange = {
                            hue = it
                            hex = hexField(AndroidColor.HSVToColor(floatArrayOf(hue, saturation, brightness)))
                        },
                        valueRange = 0f..360f,
                        modifier = Modifier.weight(1f).semantics { contentDescription = "色相" },
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val preview = parsedColor ?: AndroidColor.HSVToColor(floatArrayOf(hue, saturation, brightness))
                    ColorSwatch(Color(preview), Modifier.size(40.dp))
                    TextField(
                        value = hex,
                        onValueChange = { input ->
                            hex = input
                            parseHex(input.text)?.let { argb ->
                                val hsv = FloatArray(3)
                                AndroidColor.colorToHSV(argb, hsv)
                                if (hsv[1] > 0f) hue = hsv[0]
                                saturation = hsv[1]
                                brightness = hsv[2]
                            }
                        },
                        label = "十六进制颜色",
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Ascii,
                            capitalization = KeyboardCapitalization.Characters,
                            autoCorrectEnabled = false,
                            imeAction = ImeAction.Done,
                        ),
                        modifier = Modifier.weight(1f),
                    )
                }
                SettingsReveal(parsedColor == null) {
                    Text(
                        "请输入 6 位十六进制颜色，如 #3482FF。",
                        color = MiuixTheme.colorScheme.error,
                        style = MiuixTheme.textStyles.footnote1,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("取消") }
                    Button(
                        onClick = { parsedColor?.let(onApply) },
                        enabled = parsedColor != null,
                        colors = ButtonDefaults.buttonColorsPrimary(),
                        modifier = Modifier.weight(1f),
                    ) { Text("应用", color = if (parsedColor != null) MiuixTheme.colorScheme.onPrimary
                        else MiuixTheme.colorScheme.disabledOnPrimaryButton) }
                }
            }
        }
    }
}

@Composable
private fun ColorPlane(
    hue: Float,
    saturation: Float,
    brightness: Float,
    onSelect: (Float, Float) -> Unit,
) {
    val updateSelection by rememberUpdatedState(onSelect)
    Canvas(
        modifier = Modifier.fillMaxWidth().height(140.dp).clip(RoundedCornerShape(12.dp))
            .semantics { contentDescription = "饱和度和明度，可在下方输入颜色值" }
            .pointerInput(Unit) {
                fun select(position: Offset) {
                    val x = (position.x / size.width).coerceIn(0f, 1f)
                    val y = (position.y / size.height).coerceIn(0f, 1f)
                    updateSelection(x, 1f - y)
                }
                awaitEachGesture {
                    val down = awaitFirstDown()
                    select(down.position)
                    down.consume()
                    do {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (change.pressed) {
                            select(change.position)
                            change.consume()
                        }
                    } while (change.pressed)
                }
            },
    ) {
        drawRect(Brush.horizontalGradient(listOf(Color.White, Color.hsv(hue, 1f, 1f))))
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
        val radius = 7.dp.toPx()
        val marker = Offset(
            radius + (size.width - 2f * radius).coerceAtLeast(0f) * saturation,
            radius + (size.height - 2f * radius).coerceAtLeast(0f) * (1f - brightness),
        )
        drawCircle(Color.Black, radius, marker, style = Stroke(2.5.dp.toPx()))
        drawCircle(Color.White, radius, marker, style = Stroke(1.25.dp.toPx()))
    }
}

@Composable
private fun ColorSwatch(color: Color, modifier: Modifier) {
    Box(
        modifier.background(color, CircleShape)
            .border(1.dp, MiuixTheme.colorScheme.onSurface.copy(alpha = 0.20f), CircleShape),
    )
}

private fun hexField(argb: Int): TextFieldValue {
    val text = formatHex(argb)
    return TextFieldValue(text, selection = TextRange(text.length))
}

private fun formatHex(argb: Int): String = String.format(Locale.ROOT, "#%06X", argb and 0xFFFFFF)

private fun parseHex(input: String): Int? {
    val digits = input.trim().removePrefix("#")
    return digits.takeIf { it.length == 6 && it.all { digit -> digit in '0'..'9' || digit.lowercaseChar() in 'a'..'f' } }
        ?.toIntOrNull(16)?.or(0xFF000000.toInt())
}
