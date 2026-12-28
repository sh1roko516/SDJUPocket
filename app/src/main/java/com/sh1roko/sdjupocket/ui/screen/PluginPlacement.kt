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
import java.util.UUID
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** The shortcut reuses a slot. Creating multiple instances remains an explicit workspace edit. */
internal enum class Placement { Add, Restore, Visible, MultipleHidden, Full, Unsupported, RevisionLimit }

internal class CardSlot(val action: Placement, val existing: WorkspaceCard? = null)

internal fun Workspace.pluginSlot(type: String): CardSlot {
    val matching = cards.filter { it.type == type }
    matching.firstOrNull { it.visible && it.supported }?.let { return CardSlot(Placement.Visible, it) }
    if (revision >= Long.MAX_VALUE - 1) return CardSlot(Placement.RevisionLimit)
    if (matching.size > 1) return CardSlot(Placement.MultipleHidden)
    matching.singleOrNull { it.supported }?.let { return CardSlot(Placement.Restore, it) }
    if (matching.isNotEmpty()) return CardSlot(Placement.Unsupported)
    if (cards.size >= Workspace.MAX_CARDS) return CardSlot(Placement.Full)
    return CardSlot(Placement.Add)
}

// Qualify all titles if any collide, including titles that already look like a qualified label.
internal fun CardBinding.placementLabel(): String {
    val cards = install.pkg.cards
    return if (cards.distinctBy { it.title }.size == cards.size) card.title
        else "${card.title} · ${card.id.substringAfter('/')}"
}

internal class PlacementPrompt(
    val state: WorkspaceState,
    val binding: CardBinding,
    slot: CardSlot,
) : PluginConfirmation(
    if (slot.action == Placement.Restore) "显示已有卡片？" else "添加到概览？",
    if (slot.action == Placement.Restore)
        "在「${state.active.name}」原来的位置显示「${binding.placementLabel()}」，保留这张卡片的设置。"
    else "将「${binding.placementLabel()}」放在「${state.active.name}」的卡片列表首位。之后可在工作区调整顺序。",
    if (slot.action == Placement.Restore) "显示" else "添加",
) {
    private val original = slot.existing

    fun applyTo(current: WorkspaceState, surface: PluginSurface): WorkspaceState {
        val type = binding.card.id
        require(current === state && surface.current() && surface.cards[type] === binding) {
            "插件或方案已变化，请重新确认。"
        }
        val plan = current.active
        val slot = plan.pluginSlot(type)
        require(slot.existing === original)
        val cards = when (slot.action) {
            Placement.Add -> listOf(WorkspaceCard(UUID.randomUUID().toString(), type)) + plan.cards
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
            val slot = plan.pluginSlot(card.id)
            if (index > 0) SettingsRowDivider()
            val detail = when (slot.action) {
                Placement.Visible -> when {
                    binding.configured(slot.existing?.preferences).display.review -> "设置需要核对，点「查看」后打开卡片右上角的「设置」。"
                    card.settings != null -> "已在概览，点卡片右上角的「设置」可修改内容。"
                    else -> "已在当前概览中。"
                }
                Placement.Restore -> "已有隐藏的卡片，将保留原来的位置和设置。"
                Placement.MultipleHidden -> "有多份同类卡片。请在「更多 → 工作区 → 卡片」按位置选择要显示的一张。"
                Placement.Full -> "已达 ${Workspace.MAX_CARDS} 张上限，请先在工作区移除一张卡片。"
                Placement.Unsupported -> "已有新版卡片配置，请先升级口袋电机。"
                Placement.RevisionLimit -> "此方案已无法修改，请在工作区复制为新方案。"
                Placement.Add -> "添加后可以在工作区调整位置。"
            }
            val action = when (slot.action) {
                Placement.Visible -> "查看"
                Placement.Restore -> "重新显示"
                Placement.Add -> "添加到概览"
                else -> null
            }
            SettingsRow(
                title = binding.placementLabel(),
                subtitle = detail,
                onClick = if (action == null || !interactive) null else {
                    {
                        if (overview.surface.current()) {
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
