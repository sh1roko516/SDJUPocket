package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.ui.component.*
import com.sh1roko.sdjupocket.workspace.CardWidth
import com.sh1roko.sdjupocket.workspace.Workspace
import com.sh1roko.sdjupocket.workspace.WorkspaceCard
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

// Like the navigation editor's add actions, this cannot collide with an instance UUID.
internal const val EDIT_GRID = "edit-grid"

internal val CardWidth.label: String
    get() = when (this) {
        CardWidth.Auto -> "自动"
        CardWidth.Full -> "整行"
        CardWidth.Half -> "半行"
        CardWidth.Left -> "左半"
        CardWidth.Right -> "右半"
    }

internal val CardWidth.suffix: String
    get() = if (this == CardWidth.Auto) "" else " · $label"

/** Leave each slot's width in place, otherwise two pinned halves never visibly swap. */
internal fun Workspace.swapCardSlots(first: WorkspaceCard, second: WorkspaceCard): Workspace {
    val a = cards.indexOf(first)
    val b = cards.indexOf(second)
    if (a < 0 || b < 0 || a == b) return this
    return copy(cards = cards.toMutableList().apply {
        this[a] = second.copy(width = first.width)
        this[b] = first.copy(width = second.width)
    })
}

@Composable
internal fun CardWidthDialog(
    title: String,
    width: CardWidth,
    supportsGrid: Boolean,
    dismiss: () -> Unit,
    swap: (() -> Unit)? = null,
    choose: (CardWidth) -> Unit,
) {
    WorkspaceDialog(title, dismiss) {
        if (!supportsGrid) WorkspaceHint("当前屏宽或字号仅适合单列。保存的分栏设置会在空间足够时生效。")
        for (choice in CardWidth.entries) {
            val detail = when (choice) {
                CardWidth.Auto -> "沿用默认布局，宽屏下相邻的宿舍电量和校园卡可并排。"
                CardWidth.Full -> "单独占一行"
                CardWidth.Half -> "与相邻的半行卡片自动配对"
                CardWidth.Left -> "固定在左侧，同侧已有卡片时换行"
                CardWidth.Right -> "固定在右侧，同侧已有卡片时换行"
            }
            SettingChoiceRow(choice.label, choice == width, { choose(choice) }, subtitle = detail)
        }
        if (swap != null) {
            SettingsRowDivider()
            SettingActionRow("交换位置", swap, trailingText = "选另一张")
        }
    }
}

@Composable
internal fun WorkspaceGridDialog(
    workspace: Workspace,
    rows: List<OverviewGridRow>,
    supportsGrid: Boolean,
    label: (WorkspaceCard) -> String,
    dismiss: () -> Unit,
    change: (Workspace) -> Unit,
) {
    val cards = rows.flatMap { it.cards }
    val ids = cards.map { it.instance }
    var editing by rememberSaveable(ids) { mutableStateOf<String?>(null) }
    var swapping by rememberSaveable(ids) { mutableStateOf<String?>(null) }
    val source = cards.find { it.instance == swapping }
    WorkspaceDialog(if (source == null) "网格布局" else "与“${label(source)}”交换", dismiss) {
        if (cards.isEmpty()) WorkspaceHint("当前没有可见卡片。打开卡片开关或启用相应组件后再试。")
        else {
            WorkspaceHint(when {
                source != null -> "点另一张交换位置，宽度保留在原位置。再点原卡片取消。"
                !supportsGrid -> "当前屏宽或字号仅适合单列。点卡片调整宽度，空间足够时会自动分栏。"
                else -> "点卡片调整宽度或交换位置。只显示可用且已打开的卡片，保存方案后生效。"
            })
        }
        Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (row in rows) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Absolute.spacedBy(8.dp)) {
                if (row.rightOnly) Spacer(Modifier.weight(1f))
                for (card in row.cards) {
                    val active = card == source
                    val colors = MiuixTheme.colorScheme
                    val onClick = when {
                        active -> "取消交换"
                        source != null -> "与${label(source)}交换位置"
                        else -> "调整宽度或交换位置"
                    }
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                            .background(if (active) colors.primary.copy(alpha = 0.18f) else colors.onSurface.copy(alpha = 0.06f))
                            .semantics { selected = active }
                            .clickable(role = Role.Button, onClickLabel = onClick) {
                                if (source == null) editing = card.instance
                                else {
                                    if (!active) change(workspace.swapCardSlots(source, card))
                                    swapping = null
                                }
                            }.heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 9.dp),
                    ) {
                        Text(label(card), style = MiuixTheme.textStyles.body2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(if (active) "已选中" else card.width.label, style = MiuixTheme.textStyles.footnote2,
                            color = if (active) colors.primary else colors.onSurfaceVariantSummary)
                    }
                }
                if (row.split && row.second == null && !row.rightOnly) Spacer(Modifier.weight(1f))
            }
        }
        if (source != null) SettingActionRow("取消交换", { swapping = null })
        else if (workspace.hasCardWidths) SettingActionRow(
            "恢复自动宽度",
            confirmAction("恢复自动宽度？", "本方案的所有卡片（含隐藏和暂不可用的卡片）将恢复自动宽度，保留排序和其他设置。", "恢复") {
                change(workspace.copy(cards = workspace.cards.map { it.copy(width = CardWidth.Auto) }))
            },
        )
        cards.find { it.instance == editing }?.let { current ->
            CardWidthDialog(
                label(current), current.width, supportsGrid, dismiss = { editing = null },
                swap = if (cards.size < 2) null else ({ editing = null; swapping = current.instance }),
            ) { choice ->
                change(workspace.copy(cards = workspace.cards.map { if (it == current) it.copy(width = choice) else it }))
                editing = null
            }
        }
    }
}
