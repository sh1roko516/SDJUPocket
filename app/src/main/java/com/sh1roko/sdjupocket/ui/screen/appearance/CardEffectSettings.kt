package com.sh1roko.sdjupocket.ui.screen.appearance

import com.sh1roko.sdjupocket.ui.component.SettingsReveal
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.data.local.CardEffect
import com.sh1roko.sdjupocket.data.local.CardEffects
import com.sh1roko.sdjupocket.data.local.CardTuning
import com.sh1roko.sdjupocket.ui.component.SettingsRowDivider
import com.sh1roko.sdjupocket.ui.component.SettingsSection
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.ui.component.supportsCardBlur
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.WindowDropdownPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.roundToInt

private val effectNames = CardEffect.entries.map {
    when (it) {
        CardEffect.None -> "无"
        CardEffect.Translucent -> "半透明"
        CardEffect.Gaussian -> "高斯模糊"
        CardEffect.Frosted -> "毛玻璃"
        CardEffect.Liquid -> "液态玻璃"
    }
}

@Composable
internal fun CardEffectSettings(
    cards: CardEffects,
    wallpaperOpacity: Int,
    hasWallpaper: Boolean,
    onSelect: (CardEffect) -> Unit,
    onTune: (CardTuning) -> Unit,
) {
    val effect = cards.selected
    val tuning = cards.current
    val opacity = tuning.resolvedOpacityPercent(
        wallpaperOpacity, effect, supportsCardBlur && hasWallpaper && wallpaperOpacity > 0,
    )
    SettingsSection("卡片效果") {
        WindowDropdownPreference(
            items = effectNames,
            selectedIndex = effect.ordinal,
            title = "背景效果",
            onSelectedIndexChange = { onSelect(CardEffect.entries[it]) },
        )
        SettingsReveal(effect != CardEffect.None) {
            SettingsRowDivider()
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                val note = when {
                    effect.usesBlur && !supportsCardBlur -> "此效果需要 Android 13 或更高版本，当前不启用模糊。"
                    effect.usesBlur && (!hasWallpaper || wallpaperOpacity == 0) ->
                        "设置可见的全局壁纸后可使用背景效果。"
                    effect.usesBlur && opacity == 100 -> "降低不透明度后可看到背景效果。"
                    else -> null
                }
                if (note != null) {
                    Text(
                        note,
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
                EffectSlider(
                    label = "不透明度",
                    value = opacity,
                    action = {
                        TopBarAction("恢复默认", enabled = tuning != effect.defaults) { onTune(effect.defaults) }
                    },
                ) { onTune(tuning.copy(opacity = it)) }
                SettingsReveal(effect.usesBlur && supportsCardBlur) {
                    EffectSlider("模糊半径", tuning.radiusDp, CardTuning.RADIUS_RANGE, " dp") {
                        onTune(tuning.copy(radiusDp = it))
                    }
                    SettingsReveal(effect.usesStrength) {
                        val label = if (effect == CardEffect.Frosted) "颗粒感" else "折射强度"
                        EffectSlider(label, tuning.strength) { onTune(tuning.copy(strength = it)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun EffectSlider(
    label: String,
    value: Int,
    range: IntRange = 0..100,
    unit: String = "%",
    action: (@Composable () -> Unit)? = null,
    onChange: (Int) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = if (action == null) 12.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, modifier = Modifier.weight(1f), style = MiuixTheme.textStyles.footnote1)
        Text("$value$unit", style = MiuixTheme.textStyles.footnote1)
        action?.invoke()
    }
    Slider(
        value = value.toFloat(),
        valueRange = range.first.toFloat()..range.last.toFloat(),
        onValueChange = { onChange(it.roundToInt()) },
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
            .semantics { contentDescription = "卡片$label" },
    )
}
