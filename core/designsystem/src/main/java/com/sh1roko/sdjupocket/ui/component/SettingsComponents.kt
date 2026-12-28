package com.sh1roko.sdjupocket.ui.component

import androidx.compose.animation.EnterExitState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.basic.ArrowRight
import top.yukonga.miuix.kmp.icon.basic.Check
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 设置分组：小标题 + 一张圆角卡片。 */
@Composable
fun SettingsSection(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = title,
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onBackground,
            modifier = Modifier.semantics { heading() }.padding(horizontal = 28.dp, vertical = 12.dp),
        )
        AppCard(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            insideMargin = PaddingValues(vertical = 2.dp),
        ) {
            content()
        }
    }
}

/** Sub-options move with their parent setting. Retiring controls must not intercept taps. */
@Composable
fun SettingsReveal(visible: Boolean, content: @Composable ColumnScope.() -> Unit) =
    SettingsReveal(visible, null, content)

/** A scroll request needs the final child bounds, including when animations are disabled. */
@Composable
fun SettingsReveal(
    visible: Boolean,
    onRevealed: (suspend () -> Unit)?,
    content: @Composable ColumnScope.() -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
        enter = expandVertically(tween(235), expandFrom = Alignment.Top) + fadeIn(tween(155, 45)),
        exit = shrinkVertically(tween(185), shrinkTowards = Alignment.Top) + fadeOut(tween(110)),
    ) {
        Column(Modifier.fillMaxWidth().pageInteraction(visible), content = content)
        if (onRevealed != null && visible && transition.currentState == EnterExitState.Visible) {
            val reveal by rememberUpdatedState(onRevealed)
            LaunchedEffect(Unit) { reveal() }
        }
    }
}

/** 分组内分隔线。 */
@Composable
fun SettingsRowDivider(startInset: Dp = 16.dp) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = startInset, end = 16.dp)
            .height(0.5.dp)
            .background(MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.14f)),
    )
}

/** 横向设置行：左侧标题（可带副标题），右侧自定义尾部内容。 */
@Composable
fun SettingsRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onClick: (() -> Unit)? = null,
    leading: @Composable (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    val clickableModifier = if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(modifier)
            .then(clickableModifier)
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            leading()
            Spacer(modifier = Modifier.size(12.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MiuixTheme.textStyles.body1,
                color = MiuixTheme.colorScheme.onSurface,
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
        if (trailing != null) {
            Spacer(modifier = Modifier.size(12.dp))
            // Row measures non-weighted children first. Reserve room for the title even
            // when the value is a long account label or accessibility text is enlarged.
            Box(Modifier.layout { measurable, constraints ->
                val limit = if (constraints.hasBoundedWidth) constraints.maxWidth / 2 else constraints.maxWidth
                val child = measurable.measure(constraints.copy(maxWidth = limit))
                layout(child.width, child.height) { child.placeRelative(0, 0) }
            }) { trailing() }
        }
    }
}

/** 开关行。 */
@Composable
fun SettingSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    subtitle: String? = null,
    enabled: Boolean = true,
) {
    SettingsRow(
        title = title,
        subtitle = subtitle,
        modifier = Modifier.toggleable(
            value = checked,
            enabled = enabled,
            role = Role.Switch,
            onValueChange = onCheckedChange,
        ),
        trailing = {
            Switch(
                checked = checked,
                onCheckedChange = null,
                enabled = enabled,
            )
        },
    )
}

/** 跳转行：标题 + 当前值 + 箭头。 */
@Composable
fun SettingNavRow(
    title: String,
    subtitle: String? = null,
    value: String? = null,
    leading: @Composable (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val presses = remember { MutableInteractionSource() }
    SettingsRow(
        title = title,
        subtitle = subtitle,
        modifier = Modifier.clickable(
            interactionSource = presses, indication = LocalIndication.current,
            role = Role.Button, onClick = onClick,
        ),
        leading = leading,
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (value != null) {
                    Text(
                        text = value, modifier = Modifier.weight(1f, fill = false), textAlign = TextAlign.End,
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
                Spacer(modifier = Modifier.size(6.dp))
                val pressed by presses.collectIsPressedAsState()
                val push = animateFloatAsState(
                    if (pressed) 1f else 0f, tween(if (pressed) 90 else 175), label = "row arrow",
                )
                Icon(
                    imageVector = MiuixIcons.Basic.ArrowRight,
                    contentDescription = null,
                    tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.size(16.dp).graphicsLayer {
                        translationX = 3.dp.toPx() * push.value
                        alpha = 0.5f + 0.4f * push.value
                    },
                )
            }
        },
    )
}

/** 单选行（配色方案用）：选中显示对勾。 */
@Composable
fun SettingChoiceRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    subtitle: String? = null,
) {
    SettingsRow(
        title = title,
        subtitle = subtitle,
        modifier = Modifier.selectable(selected, role = Role.RadioButton, onClick = onClick),
        trailing = {
            Box(Modifier.size(18.dp)) {
                AnimatedVisibility(
                    visible = selected,
                    enter = fadeIn(tween(140)) + scaleIn(tween(190), initialScale = 0.6f),
                    exit = fadeOut(tween(100)) + scaleOut(tween(120), targetScale = 0.7f),
                ) {
                    Icon(
                        imageVector = MiuixIcons.Basic.Check,
                        contentDescription = null,
                        tint = MiuixTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        },
    )
}

/** 带右侧值的设置行。 */
@Composable
fun SettingValueRow(
    title: String,
    value: String,
    valueColor: Color? = null,
    onClick: (() -> Unit)? = null,
) {
    SettingsRow(
        title = title,
        onClick = onClick,
        trailing = {
            Text(
                text = value, textAlign = TextAlign.End,
                style = MiuixTheme.textStyles.footnote1,
                color = valueColor ?: MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        },
    )
}

/** 可点击动作行（危险操作用 error 色）。 */
@Composable
fun SettingActionRow(
    title: String,
    onClick: () -> Unit,
    danger: Boolean = false,
    trailingText: String? = null,
) {
    SettingsRow(
        title = title,
        onClick = onClick,
        trailing = {
            if (trailingText != null) {
                Text(
                    text = trailingText, textAlign = TextAlign.End,
                    style = MiuixTheme.textStyles.footnote1,
                    color = if (danger) {
                        MiuixTheme.colorScheme.error
                    } else {
                        MiuixTheme.colorScheme.primary
                    },
                )
            }
        },
    )
}

/** 子页面骨架：返回箭头 + 标题 + 可滚动内容。 */
@Composable
fun SubPageScaffold(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    InkScaffold(title = title, onBack = onBack, modifier = modifier) { insets ->
        PageContent(insets = insets, contentPadding = PaddingValues(bottom = 24.dp), content = content)
    }
}
