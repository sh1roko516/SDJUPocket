package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.ui.component.*
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal data class SourceOption(val title: String, val summary: String, val unavailable: String? = null)

/** A missing provider stays in the saved order until explicitly removed. Never offer an empty selection. */
@Composable
internal fun <K : Any> SourceOrderPicker(
    order: List<K>, options: Map<K, SourceOption>, id: (K) -> String,
    scroll: ScrollState, padding: PaddingValues, enabled: Boolean, update: (List<K>) -> Unit,
) {
    fun option(key: K) = options[key] ?: SourceOption(id(key), "", "来源未注册")
    Column(Modifier.pageInteraction(enabled)) {
        WorkspaceOrder(order, scroll, padding, id, { option(it).title }, update) { key ->
            val entry = option(key)
            Column(Modifier.weight(1f).padding(vertical = 12.dp)) {
                Text(
                    entry.title,
                    color = if (key == order.first()) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface,
                )
                Text(
                    entry.unavailable ?: entry.summary,
                    style = MiuixTheme.textStyles.footnote2,
                    color = if (entry.unavailable != null) MiuixTheme.colorScheme.error
                        else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            if (order.size > 1) TopBarAction("移除", enabled) { update(order - key) }
        }
    }
    val others = options.filterKeys { it !in order }
    if (others.isNotEmpty()) SettingsSection("添加来源") {
        others.entries.forEachIndexed { index, (key, entry) ->
            if (index > 0) SettingsRowDivider()
            if (entry.unavailable != null || !enabled) {
                SettingsRow(entry.title, Modifier.semantics { disabled() }, subtitle = entry.unavailable ?: entry.summary)
            } else {
                SettingsRow(entry.title, subtitle = entry.summary, onClick = { update(order + key) }) {
                    Text("添加", style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.primary)
                }
            }
        }
    }
}
