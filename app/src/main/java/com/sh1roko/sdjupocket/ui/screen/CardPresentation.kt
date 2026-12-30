package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.extensions.PluginCapability
import com.sh1roko.sdjupocket.extensions.PluginNode
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.ui.component.SettingChoiceRow
import com.sh1roko.sdjupocket.ui.component.SettingNavRow
import com.sh1roko.sdjupocket.workspace.CardPresentation
import com.sh1roko.sdjupocket.workspace.WorkspaceCard
import java.util.UUID

/** Only complete host-defined roots can present a built-in slot. No package ID is privileged. */
internal val CardBinding.presentedItem: OverviewItem?
    get() = when (display.root) {
        is PluginNode.ExamSummary -> OverviewItem.Exams
        else -> null
    }

internal val CardBinding.presentation get() = CardPresentation(card.id, install.settingsOrigin)

internal fun CardBinding.matches(saved: CardPresentation?) =
    saved != null && saved.card == card.id && install.settingsOrigin.accepts(saved.origin)

internal fun CardBinding.newOverviewCard(): WorkspaceCard =
    presentedItem?.let { WorkspaceCard.create(it).copy(presentation = presentation) }
        ?: WorkspaceCard(UUID.randomUUID().toString(), card.id)

internal fun CardBinding.convertLegacy(slot: WorkspaceCard): WorkspaceCard {
    require(slot.supported && slot.type == card.id && slot.item == null && presentedItem != null)
    return newOverviewCard().copy(instance = slot.instance, width = slot.width, visible = slot.visible)
}

internal fun PluginSurface.canPresent(binding: CardBinding, item: OverviewItem, modules: ModuleSnapshot): Boolean =
    binding.presentedItem == item && modules.allows(item) && when (binding.display.root) {
        is PluginNode.ExamSummary -> reads(binding, modules, PluginCapability.ExamSummary)
        else -> false
    }

/** Never resolve a saved choice by ID alone. Returning null keeps the native summary in place. */
internal fun PluginSurface.selectedPresentation(card: WorkspaceCard, modules: ModuleSnapshot): CardBinding? {
    val saved = card.presentation ?: return null
    val item = card.item ?: return null
    return cards[saved.card]?.takeIf { card.supported && it.matches(saved) && canPresent(it, item, modules) }
}

@Composable
internal fun CardPresentationChoice(
    card: WorkspaceCard,
    modules: ModuleSnapshot,
    update: (WorkspaceCard) -> Unit,
) {
    val item = card.item ?: return
    val surface = LocalPlugins.current
    val candidates = surface.cards.values.filter { surface.canPresent(it, item, modules) }
    val saved = card.presentation
    if (saved == null && candidates.isEmpty()) return
    val selected = candidates.find { it.matches(saved) }
    var editing by rememberSaveable(card.instance) { mutableStateOf(false) }
    val name = when {
        selected != null -> "${selected.install.pkg.name} · ${selected.install.originLabel}"
        saved != null -> "原组件暂不可用，使用内置样式"
        else -> "内置样式"
    }
    SettingNavRow("展示组件", subtitle = name) { editing = true }
    if (editing) WorkspaceDialog("展示组件", { editing = false }) {
        WorkspaceHint("仅切换这张卡片的呈现方式。位置、宽度和显示设置保持不变，保存工作区后生效。")
        Column(Modifier.selectableGroup()) {
            SettingChoiceRow("内置样式", saved == null, {
                update(card.copy(presentation = null))
                editing = false
            }, subtitle = "使用应用自带的${item.title}卡片")
            for (candidate in candidates) {
                val plugin = candidate.install
                SettingChoiceRow(plugin.pkg.name, selected === candidate, {
                    if (surface.canPresent(candidate, item, modules)) {
                        update(card.copy(presentation = candidate.presentation))
                        editing = false
                    }
                }, subtitle = "${candidate.title} · ${plugin.originLabel} · ${plugin.pkg.version}\n${candidate.card.id}")
            }
        }
        if (saved != null && selected == null) {
            WorkspaceHint("已保留原选择。请在扩展管理检查来源、授权和启用状态，或选择内置样式清除绑定。")
        }
    }
}
