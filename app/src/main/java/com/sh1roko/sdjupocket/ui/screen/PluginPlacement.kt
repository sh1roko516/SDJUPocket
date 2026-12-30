package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.runtime.Composable
import androidx.compose.ui.text.style.TextAlign
import com.sh1roko.sdjupocket.extensions.InstalledPlugin
import com.sh1roko.sdjupocket.ui.component.SettingsRow
import com.sh1roko.sdjupocket.ui.component.SettingsRowDivider
import com.sh1roko.sdjupocket.ui.component.SettingsSection
import com.sh1roko.sdjupocket.workspace.Workspace
import com.sh1roko.sdjupocket.workspace.WorkspaceCard
import com.sh1roko.sdjupocket.workspace.WorkspaceState
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** The shortcut reuses a slot. Creating multiple instances remains an explicit workspace edit. */
internal enum class Placement { Add, Present, Convert, Restore, Visible, MultipleHidden, Full, Unsupported, RevisionLimit }

internal class CardSlot(val action: Placement, val existing: WorkspaceCard? = null)

internal fun Workspace.pluginSlot(type: String, from: String? = null): CardSlot {
    return placement(cards.filter { it.type == type }, from)
}

internal fun Workspace.pluginSlot(binding: CardBinding, from: String? = null): CardSlot {
    val item = binding.presentedItem ?: return pluginSlot(binding.card.id, from)
    val native = cards.filter { it.item == item && it.supported }
    val matches = native.filter { binding.matches(it.presentation) }
    // Before API 7 an author could have used this ID for a regular extension card.
    // Never discard its private settings or create a duplicate without an explicit choice.
    if (matches.isEmpty()) {
        val legacy = cards.filter { it.type == binding.card.id }
        if (legacy.isNotEmpty()) {
            if (revision >= Long.MAX_VALUE - 1) return CardSlot(Placement.RevisionLimit)
            val original = legacy.singleOrNull() ?: return CardSlot(Placement.MultipleHidden)
            return if (original.supported) CardSlot(Placement.Convert, original) else CardSlot(Placement.Unsupported)
        }
    }
    // Only offer a replacement for an unambiguous native card. Never take over a
    // different publisher's slot, even if its ID matches or it is currently offline.
    val candidate = native.singleOrNull()
    if (matches.isEmpty() && candidate != null && candidate.presentation == null && revision < Long.MAX_VALUE - 1) {
        return CardSlot(Placement.Present, candidate)
    }
    return placement(matches, from)
}

private fun Workspace.placement(matching: List<WorkspaceCard>, from: String?): CardSlot {
    // A visible duplicate can have its own settings. Never use an old origin to unhide one.
    val visible = matching.filter { it.visible && it.supported }
    val target = visible.firstOrNull { it.instance == from } ?: visible.firstOrNull()
    if (target != null) return CardSlot(Placement.Visible, target)
    if (matching.isNotEmpty() && matching.none { it.supported }) return CardSlot(Placement.Unsupported)
    if (revision >= Long.MAX_VALUE - 1) return CardSlot(Placement.RevisionLimit)
    if (matching.size > 1) return CardSlot(Placement.MultipleHidden)
    matching.singleOrNull()?.let { return CardSlot(Placement.Restore, it) }
    if (cards.size >= Workspace.MAX_CARDS) return CardSlot(Placement.Full)
    return CardSlot(Placement.Add)
}

internal class PlacementPrompt(
    val state: WorkspaceState,
    val binding: CardBinding,
    slot: CardSlot,
) : PluginConfirmation(
    when (slot.action) {
        Placement.Convert -> "转换旧卡片并显示？"
        Placement.Present -> if (slot.existing?.visible == false) "显示卡片并使用展示组件？" else "使用展示组件？"
        Placement.Restore -> "显示已有卡片？"
        else -> "添加到概览？"
    },
    when (slot.action) {
        Placement.Convert -> "原位改为「${binding.title}」展示组件，保留卡片宽度。旧版插件设置和备注不兼容，转换后将清除。"
        Placement.Present -> "在「${state.active.name}」原位显示「${binding.title}」，保留宽度和显示设置。停用后恢复内置样式。"
        Placement.Restore -> "在「${state.active.name}」原来的位置显示「${binding.title}」，保留这张卡片的设置。"
        else -> "将「${binding.title}」放在「${state.active.name}」的卡片列表首位。之后可在工作区调整顺序。"
    },
    when (slot.action) {
        Placement.Convert -> "转换并显示"
        Placement.Present -> "使用"
        Placement.Restore -> "显示"
        else -> "添加"
    },
) {
    private val original = slot.existing

    fun applyTo(current: WorkspaceState, surface: PluginSurface): WorkspaceState {
        require(current === state && surface.canPlace(binding)) {
            "插件或方案已变化，请重新确认。"
        }
        val plan = current.active
        val slot = plan.pluginSlot(binding)
        require(slot.existing === original)
        val cards = when (slot.action) {
            Placement.Add -> listOf(binding.newOverviewCard()) + plan.cards
            Placement.Convert -> plan.cards.map {
                if (it === original) binding.convertLegacy(it).copy(visible = true) else it
            }
            Placement.Present -> plan.cards.map {
                if (it === original) it.copy(visible = true, presentation = binding.presentation) else it
            }
            Placement.Restore -> plan.cards.map { if (it === original) it.copy(visible = true) else it }
            else -> throw IllegalArgumentException("卡片状态已变化，请重新确认。")
        }
        return current.updateCurrent(plan.copy(cards = cards, revision = plan.revision + 1))
    }
}

/** Host-only actions, never exposed to a plugin view or manifest. */
internal class PluginOverview(
    val state: WorkspaceState,
    val surface: PluginSurface,
    val from: String?,
    val save: suspend (WorkspaceState) -> Boolean,
    val show: (String) -> Unit,
)

@Composable
internal fun PluginPlacements(
    overview: PluginOverview,
    plugin: InstalledPlugin,
    interactive: Boolean,
    request: (PlacementPrompt) -> Unit,
) {
    val plan = overview.state.active
    SettingsSection("概览 · ${plan.name}") {
        plugin.pkg.cards.forEachIndexed { index, card ->
            val binding = overview.surface.cards[card.id]?.takeIf { it.install === plugin } ?: return@forEachIndexed
            val slot = plan.pluginSlot(binding, overview.from)
            if (index > 0) SettingsRowDivider()
            if (!overview.surface.canPlace(binding)) {
                SettingsRow(binding.title, subtitle = "展示组件暂不可用，请检查对应内置模块和读取授权。")
                return@forEachIndexed
            }
            val detail = when (slot.action) {
                Placement.Visible -> when {
                    binding.configured(slot.existing?.preferences).display.review -> "设置需要核对，点「查看」后打开卡片右上角的「设置」。"
                    card.settings != null -> "已在概览，点卡片右上角的「设置」可修改内容。"
                    else -> "已在当前概览中。"
                }
                Placement.Restore -> "已有隐藏的卡片，将保留原来的位置和设置。"
                Placement.MultipleHidden -> "有多份同类卡片。请在「更多 → 工作区 → 卡片」按位置管理。"
                Placement.Full -> "已达 ${Workspace.MAX_CARDS} 张上限，请先在工作区移除一张卡片。"
                Placement.Unsupported -> "已有新版卡片配置，请先升级口袋电机。"
                Placement.RevisionLimit -> "此方案已无法修改，请在工作区复制为新方案。"
                Placement.Convert -> "旧版卡片可原位转换。转换后可在工作区调整显示设置。"
                Placement.Present -> if (slot.existing?.visible == false) "将显示隐藏的卡片，保留原位置和设置。"
                    else "在现有卡片上使用，保留原位置和显示设置。"
                Placement.Add -> "添加后可以在工作区调整位置。"
            }
            val action = when (slot.action) {
                Placement.Visible -> "查看"
                Placement.Restore -> "重新显示"
                Placement.Convert -> "转换卡片"
                Placement.Present -> if (slot.existing?.visible == false) "显示并使用" else "原位使用"
                Placement.Add -> "添加到概览"
                else -> null
            }
            SettingsRow(
                title = binding.title,
                subtitle = detail,
                onClick = if (action == null || !interactive) null else {
                    {
                        if (overview.surface.canPlace(binding)) {
                            if (slot.action == Placement.Visible) overview.show(checkNotNull(slot.existing).instance)
                            else request(PlacementPrompt(overview.state, binding, slot))
                        }
                    }
                },
                trailing = if (action == null) null else {
                    { Text(action, textAlign = TextAlign.End, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.primary) }
                },
            )
        }
    }
}
