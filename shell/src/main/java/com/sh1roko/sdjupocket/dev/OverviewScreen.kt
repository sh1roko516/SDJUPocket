package com.sh1roko.sdjupocket.dev

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.sh1roko.sdjupocket.ui.component.*
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun OverviewPreference(entry: Entry, state: ShellState, model: ShellModel) {
    val inventory = requireNotNull(state.inventory)
    val subscribed = entry in inventory.overview
    val blocker = inventory.overviewBlocker(entry)
    val providers = inventory.serviceChain(entry).drop(1).joinToString("、") { it.spec.name }
    SettingsSection("概览卡片") {
        SettingsRow(
            entry.spec.samples.getValue(OVERVIEW_CAPABILITY),
            subtitle = blocker ?: buildString {
                if (providers.isNotEmpty()) append("使用已授权的$providers。")
                append("打开概览时只读本地数据，点刷新可请求已授权的来源。")
                if (subscribed) append("移除卡片会停止订阅，保留插件和数据。")
            },
        )
        if (blocker == null || subscribed) {
            SettingsRowDivider()
            SettingActionRow(if (subscribed) "从概览移除" else "添加到概览", {
                model.subscribe(entry, state, !subscribed)
            })
        }
    }
}

@Composable
internal fun OverviewScreen(state: ShellState, model: ShellModel, scroll: ScrollState) {
    val inventory = requireNotNull(state.inventory)
    val revision by ExtensionShelf.revisions.collectAsState()
    val colors = MiuixTheme.colorScheme
    PageContent(
        insets = WindowInsets.safeDrawing.asPaddingValues(), scrollState = scroll,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("概览", color = colors.onBackground, fontSize = 29.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f).padding(start = 6.dp))
            TopBarAction("插件管理", !state.busy, onClick = model::managePlugins)
        }
        state.error?.let { Hint(it) }
        // AnimatedContent may retain the outgoing screen, but never its revoked data.
        if (inventory.revision == revision) {
            for (entry in inventory.overview) key(entry.digest, inventory.revision) {
                SubscriptionTile(entry, state, model)
            }
        }
    }
}

@Composable
private fun SubscriptionTile(entry: Entry, state: ShellState, model: ShellModel) {
    val inventory = requireNotNull(state.inventory)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val feed = remember(model, entry, inventory) { model.overviewFeed(entry, inventory.revision) }
    val view by feed.state.collectAsState()
    val publication by servicePublications.collectAsState()
    val live by model.ui.collectAsState()
    val active = live === state && !state.busy
    LaunchedEffect(lifecycle, feed, active) {
        if (active) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { feed.observe() }
    }
    val colors = MiuixTheme.colorScheme
    val card = view.data.takeIf { publication == view.publication }
    val error = view.error.takeIf { publication == view.publication }
    AppCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(entry.spec.name, color = colors.onSurfaceVariantSummary, style = MiuixTheme.textStyles.footnote1,
                modifier = Modifier.weight(1f))
            TopBarAction("设置", active) { model.settings(SettingsPage.Plugin(entry.spec.id)) }
            TopBarAction(if (view.refreshing) "刷新中" else "刷新", enabled = active && (card != null || error != null),
                busy = view.refreshing, onClick = feed::refresh)
        }
        Column(Modifier.fillMaxWidth().animateContentSize()
            .clickable(enabled = active, onClickLabel = "打开${entry.spec.name}") {
                model.openFromOverview(entry, state)
            }.padding(start = 16.dp, end = 16.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (card != null) OverviewCardContent(card)
            if (error != null || card == null) Text(
                when {
                    error == null -> if (view.refreshing) "正在更新…" else "正在读取本地数据…"
                    error == ComputeResult.Failure.CONTRACT -> "卡片格式有误，请检查插件版本"
                    error == ComputeResult.Failure.SCHOOL_UNAVAILABLE && card == null ->
                        "暂无可用数据，请联网后点刷新"
                    card != null -> "仍显示上次结果。${error.hint}"
                    else -> error.hint
                },
                style = MiuixTheme.textStyles.body2, color = colors.onSurfaceVariantSummary,
            )
        }
    }
}
