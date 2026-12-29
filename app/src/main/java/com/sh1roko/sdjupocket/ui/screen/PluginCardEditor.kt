package com.sh1roko.sdjupocket.ui.screen

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.sh1roko.sdjupocket.extensions.SavedCardPreferences
import com.sh1roko.sdjupocket.extensions.SettingsOrigin
import com.sh1roko.sdjupocket.workspace.PageCardKey
import com.sh1roko.sdjupocket.workspace.Workspace
import com.sh1roko.sdjupocket.workspace.WorkspaceCard
import com.sh1roko.sdjupocket.workspace.WorkspaceState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Saved state may outlive its composition. Check the full address, even for identical archives. */
internal data class PluginEditorKey(
    val owner: String, val plan: String, val revision: Long, val page: String?, val row: String,
    val card: String, val origin: SettingsOrigin,
) {
    fun address() = arrayListOf(
        owner, plan, revision.toString(), page.orEmpty(), row, card, origin.source, origin.digest, origin.issuer,
    )

    companion object {
        fun restore(raw: List<String>): PluginEditorKey? {
            if (raw.size != 9) return null
            return PluginEditorKey(
                raw[0], raw[1], raw[2].toLongOrNull() ?: return null, raw[3].ifEmpty { null }, raw[4], raw[5],
                SettingsOrigin(raw[6], raw[7], raw[8]),
            )
        }

        val saver = Saver<PluginEditorKey?, ArrayList<String>>(save = { it?.address() }, restore = { restore(it) })
    }
}

internal fun CardBinding.editorKey(owner: String, plan: Workspace, row: String, page: String? = null) =
    PluginEditorKey(owner, plan.id, plan.revision, page, row, card.id, install.settingsOrigin)

/** A row key is either a workspace instance UUID, or the qualified card ID inside one page. */
internal class PluginEditTarget(
    val binding: CardBinding,
    val saved: SavedCardPreferences?,
    val rowKey: String,
    val page: PageCardKey?,
) {
    fun applyTo(state: WorkspaceState, value: SavedCardPreferences?): WorkspaceState {
        require(value == null || value.origin == binding.install.settingsOrigin)
        val workspace = state.active
        if (page != null) {
            require(workspace.pageSettings[page] == saved)
            return state.configurePage(page, value)
        }
        val card = workspace.cards.single { it.instance == rowKey }
        require(card.preferences == saved && card.type == binding.card.id && card.visible && card.supported)
        if (value == saved) return state
        return state.updateCurrent(workspace.copy(
            revision = workspace.revision + 1,
            cards = workspace.cards.map { if (it === card) it.copy(preferences = value) else it },
        ))
    }
}

internal fun PluginSurface.editorTarget(
    owner: String, workspace: Workspace, page: PluginPageBinding?, request: PluginEditorKey,
): PluginEditTarget? {
    if (!current()) return null
    val rowKey = request.row
    val target = if (page != null) {
        if (!canOpen(page)) return null
        val binding = page.cards.singleOrNull { it.card.id == rowKey } ?: return null
        val key = PageCardKey(page.spec.id, rowKey)
        PluginEditTarget(binding, workspace.pageSettings[key], rowKey, key)
    } else {
        val slot = workspace.cards.singleOrNull { it.instance == rowKey && it.visible && it.supported } ?: return null
        val binding = cards[slot.type] ?: return null
        PluginEditTarget(binding, slot.preferences, rowKey, null)
    }
    return target.takeIf {
        it.binding.editorKey(owner, workspace, rowKey, page?.spec?.id) == request &&
            (it.binding.card.settings != null || it.saved != null)
    }
}

internal fun PluginSurface.overviewRows(cards: List<WorkspaceCard>): Map<String, CardBinding> = buildMap {
    if (this@overviewRows.cards.isEmpty()) return@buildMap
    for (item in cards) if (item.visible && item.supported) {
        val binding = this@overviewRows.cards[item.type] ?: continue
        put(item.instance, binding.configured(item.preferences))
    }
}

internal fun PluginPageBinding.rows(workspace: Workspace): Map<String, CardBinding> =
    cards.associate { it.card.id to it.configured(workspace.pageSettings[PageCardKey(spec.id, it.card.id)]) }

internal class PluginCardControls(val editing: Boolean, val open: (CardBinding, String) -> Unit)
internal val LocalPluginControls = compositionLocalOf { PluginCardControls(false) { _, _ -> } }

/** Keep the editor above lazy lists. Changes to identity or revision cannot retarget an open draft. */
@Composable
internal fun rememberPluginCardControls(
    owner: String,
    state: WorkspaceState,
    surface: PluginSurface,
    loading: Boolean,
    overview: Boolean,
    page: PluginPageBinding?,
    save: suspend (WorkspaceState) -> Boolean,
): PluginCardControls {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    val plan = state.active
    return key(owner, plan.id, plan.revision) {
        var requested by rememberSaveable(stateSaver = PluginEditorKey.saver) { mutableStateOf<PluginEditorKey?>(null) }
        val request = requested
        val current = request?.let { surface.editorTarget(owner, plan, page, it) }
        val enabled = overview || page != null
        val editing = request != null && (loading || (current != null && enabled))
        LaunchedEffect(request, editing) {
            if (!editing && requested == request) requested = null
        }
        if (current != null && enabled) {
            PluginSettingsDialog(
                current.binding, current.saved, request,
                scopeLabel = if (overview) "仅修改当前概览卡片" else "仅修改此页面的这张卡片",
                saving = saving,
                onDismiss = { if (!saving) requested = null },
            ) { value ->
                if (!saving && surface.current()) {
                    saving = true
                    scope.launch {
                        fun error(message: String) = Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                        try {
                            val next = current.applyTo(state, value)
                            if (surface.current() && (next == state || save(next))) requested = null
                            else error("插件或方案已变化，请重新打开设置。")
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: IllegalArgumentException) {
                            error("工作区配置已达上限，请在工作区清理卡片或扩展页面设置。")
                        } catch (_: Exception) {
                            error("未能保存，请检查可用空间后重试。")
                        } finally {
                            saving = false
                        }
                    }
                }
            }
        }
        remember(surface, page, enabled, editing, saving, plan) {
            PluginCardControls(editing || saving) { binding, slot ->
                if (enabled && !saving && surface.current() && surface.cards[binding.card.id] === binding.origin) {
                    requested = binding.editorKey(owner, plan, slot, page?.spec?.id)
                }
            }
        }
    }
}
