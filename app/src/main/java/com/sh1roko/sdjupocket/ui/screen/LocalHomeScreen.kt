package com.sh1roko.sdjupocket.ui.screen

import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.data.local.OverviewOptions
import com.sh1roko.sdjupocket.ui.component.*
import com.sh1roko.sdjupocket.ui.screen.about.AboutScreen
import com.sh1roko.sdjupocket.ui.screen.appearance.AppearanceScreen
import com.sh1roko.sdjupocket.ui.screen.security.SecurityScreen
import com.sh1roko.sdjupocket.ui.theme.TabScheduleIcon
import java.time.ZoneId
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.GridView

private enum class LocalPage { Schedule, Layout, Plugins, Appearance, Security, About }

internal enum class LocalBlock(val label: String) { Clock("时钟"), Schedule("今日课表"), Extensions("扩展卡片") }

internal data class LocalLayout(
    val order: List<LocalBlock> = LocalBlock.entries,
    val hidden: Set<LocalBlock> = emptySet(),
    val clock: OverviewOptions = OverviewOptions(),
) {
    fun encode() = order.joinToString(",") { (if (it in hidden) "-" else "") + it.name } + "|" + clock.encode()

    companion object {
        fun decode(text: String): LocalLayout {
            val blocks = text.substringBefore('|').split(',')
            val order = blocks.mapNotNull { token -> LocalBlock.entries.find { it.name == token.removePrefix("-") } }.distinct()
            val hidden = order.filterTo(mutableSetOf()) { "-${it.name}" in blocks }
            val clock = try {
                OverviewOptions.decode(text.substringAfter('|', ""))
            } catch (_: IllegalArgumentException) {
                OverviewOptions()
            } catch (_: NoSuchElementException) {
                OverviewOptions()
            }
            return LocalLayout(order + (LocalBlock.entries - order.toSet()), hidden, clock)
        }
    }
}

private const val LAYOUT = "layout"

/** No account identity, module scopes, campus catalogs or account workspace are mounted here. */
@Composable
internal fun LocalHomeScreen(
    modifier: Modifier,
    preferences: SharedPreferences,
    welcome: () -> Unit,
    login: (Destination?) -> Unit,
) {
    var page by rememberSaveable { mutableStateOf<LocalPage?>(null) }
    val homeScroll = rememberScrollState()
    val back = { page = null }
    BackHandler(enabled = page != null, onBack = back)
    fun layout() = LocalLayout.decode(preferences.getString(LAYOUT, null).orEmpty())
    var current by remember(preferences) { mutableStateOf(layout()) }
    DisposableEffect(preferences) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == LAYOUT) current = layout()
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    Box(modifier.fillMaxSize()) {
        when (page) {
            LocalPage.Schedule -> LocalScheduleScreen(back)
            LocalPage.Plugins -> LocalPluginsScreen(back)
            LocalPage.Appearance -> AppearanceScreen(back)
            LocalPage.Security -> SecurityScreen(onBack = back)
            LocalPage.About -> AboutScreen(onBack = back)
            LocalPage.Layout -> LocalLayoutEditor(current, back) {
                current = it
                preferences.edit { putString(LAYOUT, it.encode()) }
            }
            null -> LocalOverview(current, homeScroll, welcome, login) { page = it }
        }
    }
}

@Composable
private fun LocalOverview(
    layout: LocalLayout,
    scroll: ScrollState,
    welcome: () -> Unit,
    login: (Destination?) -> Unit,
    open: (LocalPage) -> Unit,
) {
    InkScaffold("本地模式", welcome, actions = {
        TopBarAction("布局") { open(LocalPage.Layout) }
        TopBarAction("登录") { login(null) }
    }) { insets ->
        PageContent(insets, scrollState = scroll, contentPadding = PaddingValues(bottom = 24.dp)) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                for (block in layout.order) if (block !in layout.hidden) key(block) {
                    when (block) {
                        LocalBlock.Clock -> ClockSummary(true, rememberLocalSchedule()?.semester, layout.clock, ZoneId.systemDefault())
                        LocalBlock.Schedule -> LocalScheduleCard { open(LocalPage.Schedule) }
                        LocalBlock.Extensions -> LocalPluginCards { open(LocalPage.Plugins) }
                    }
                }
            }
            SettingsSection("本机内容") {
                SettingNavRow("我的课表", "手动排课或导入 ICS 日历", leading = { FeatureIcon(TabScheduleIcon) }) {
                    open(LocalPage.Schedule)
                }
                SettingsRowDivider(58.dp)
                SettingNavRow("本地扩展", "使用无需账号授权的扩展", leading = { FeatureIcon(MiuixIcons.GridView) }) {
                    open(LocalPage.Plugins)
                }
            }
            WorkspaceHint("本地课表和扩展保存在这台设备，所有能打开本应用的人都能查看。登录后不自动合并，也不随校园账号备份。")
            SettingsSection("校园服务 · 登录后使用") {
                SettingNavRow("校园账号登录", "打开校园工作区") { login(null) }
                SettingsRowDivider()
                SettingNavRow("考试与成绩") { login(Destination.ExamsAndGrades) }
                SettingsRowDivider()
                SettingNavRow("校园卡") { login(Destination.Card) }
                SettingsRowDivider()
                SettingNavRow("宿舍用电") { login(Destination.Electricity) }
                SettingsRowDivider()
                SettingNavRow("从备份恢复", "登录原校园账号后导入") { login(Destination.Backup) }
            }
            SettingsSection("应用设置") {
                SettingNavRow("外观", "与校园模式共用") { open(LocalPage.Appearance) }
                SettingsRowDivider()
                SettingNavRow("安全") { open(LocalPage.Security) }
                SettingsRowDivider()
                SettingNavRow("关于") { open(LocalPage.About) }
                SettingsRowDivider()
                SettingNavRow("返回欢迎页", "保留本机内容，下次启动时重新选择模式", onClick = welcome)
            }
        }
    }
}

@Composable
private fun LocalLayoutEditor(layout: LocalLayout, back: () -> Unit, change: (LocalLayout) -> Unit) {
    var clockSettings by rememberSaveable { mutableStateOf(false) }
    if (clockSettings) OverviewOptionsDialog(OverviewItem.Clock, layout.clock, dismiss = { clockSettings = false }) {
        change(layout.copy(clock = it))
        clockSettings = false
    }
    InkScaffold("本地布局", back) { insets ->
        val scroll = rememberScrollState()
        PageContent(insets, scrollState = scroll, contentPadding = PaddingValues(bottom = 24.dp)) {
            WorkspaceHint("开关控制显示，拖动或点按手柄调整顺序。更改仅在本地模式生效。")
            WorkspaceOrder(layout.order, scroll, insets, { it.name }, { it.label }, { change(layout.copy(order = it)) }) { block ->
                SettingSwitchRow(block.label, block !in layout.hidden, { show ->
                    change(layout.copy(hidden = if (show) layout.hidden - block else layout.hidden + block))
                })
            }
            SettingsSection("卡片设置") {
                SettingNavRow("时钟设置", "时间格式、表盘和动画") { clockSettings = true }
                SettingsRowDivider()
                SettingActionRow("恢复默认布局", confirmAction("恢复默认布局？", "重置卡片顺序、显隐与时钟设置，保留课表和扩展。", "恢复") {
                    change(LocalLayout())
                })
            }
        }
    }
}
