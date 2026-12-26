package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.data.local.OverviewOption
import com.sh1roko.sdjupocket.data.local.OverviewOptions
import com.sh1roko.sdjupocket.ui.component.SettingSwitchRow
import com.sh1roko.sdjupocket.ui.component.SettingsReveal
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import com.sh1roko.sdjupocket.ui.component.resultEntrance
import com.sh1roko.sdjupocket.ui.viewmodel.OverviewViewModel
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun OverviewOptionsDialog(
    card: OverviewItem,
    options: OverviewOptions,
    dismiss: () -> Unit,
    save: (OverviewOptions) -> Unit,
) {
    var encoded by rememberSaveable(card) { mutableStateOf(options.encode()) }
    val draft = remember(encoded) { OverviewOptions.decode(encoded) }
    val defaults = draft.reset(card)
    val colors = MiuixTheme.colorScheme
    Dialog(onDismissRequest = dismiss) {
        Card(Modifier.fillMaxWidth().resultEntrance(), insideMargin = PaddingValues(vertical = 8.dp, horizontal = 4.dp)) {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(card.title + "设置", Modifier.weight(1f), style = MiuixTheme.textStyles.title3)
                TopBarAction("恢复默认", enabled = defaults != draft) { encoded = defaults.encode() }
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                if (card == OverviewItem.Clock) {
                    val state by viewModel<OverviewViewModel>().uiState.collectAsState()
                    AnimatedContent(
                        targetState = draft,
                        transitionSpec = { fadeIn(tween(160, 65)) togetherWith fadeOut(tween(95)) },
                        label = "clock preview",
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)
                            .background(colors.primary.copy(alpha = 0.07f), RoundedCornerShape(16.dp))
                            .padding(14.dp),
                    ) { preview ->
                        ClockFace(true, preview, state.semester)
                    }
                }
                OverviewOption.entries.filter { it.card == card }.forEach { option ->
                    val visible = when (option) {
                        OverviewOption.EndTime, OverviewOption.Teacher -> draft[OverviewOption.Courses]
                        OverviewOption.HandMotion -> draft[OverviewOption.Dial]
                        else -> true
                    }
                    SettingsReveal(visible) {
                        val available = draft.isAvailable(option)
                        val alpha by animateFloatAsState(if (available) 1f else 0.48f, tween(165), label = "option availability")
                        Box(Modifier.alpha(alpha)) {
                            SettingSwitchRow(
                                title = option.title,
                                checked = draft[option],
                                enabled = available,
                                onCheckedChange = { encoded = draft.set(option, it).encode() },
                                subtitle = when (option) {
                                    OverviewOption.ChineseClock -> "用汉字显示时段和时分，自动停用秒钟和 24 小时制"
                                    OverviewOption.Week -> "仅在教学周内显示"
                                    OverviewOption.Courses -> "关闭后只显示今日课程摘要"
                                    OverviewOption.Deadline -> "关闭后仍显示剩余时间"
                                    else -> null
                                },
                            )
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(end = 4.dp), horizontalArrangement = Arrangement.End) {
                TopBarAction("取消", onClick = dismiss)
                TopBarAction("保存", enabled = draft != options) { save(draft) }
            }
        }
    }
}
