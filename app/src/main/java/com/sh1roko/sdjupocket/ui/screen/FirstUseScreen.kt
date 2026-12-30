package com.sh1roko.sdjupocket.ui.screen

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.R
import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import com.sh1roko.sdjupocket.ui.component.AppCard
import com.sh1roko.sdjupocket.ui.component.FeatureIcon
import com.sh1roko.sdjupocket.ui.component.PageContent
import com.sh1roko.sdjupocket.ui.component.SettingNavRow
import com.sh1roko.sdjupocket.ui.component.SettingSwitchRow
import com.sh1roko.sdjupocket.ui.component.SettingsRowDivider
import com.sh1roko.sdjupocket.ui.component.SettingsSection
import com.sh1roko.sdjupocket.ui.component.SubPageScaffold
import com.sh1roko.sdjupocket.ui.component.resultEntrance
import com.sh1roko.sdjupocket.workspace.Workspace
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Backup
import top.yukonga.miuix.kmp.icon.extended.GridView
import top.yukonga.miuix.kmp.icon.extended.Notes
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal val firstUseTabs = ModuleSnapshot().tabs.map { it.id }.filter { it != Workspace.HOME && it != Workspace.MORE }

@Composable
internal fun FirstUseScreen(
    modifier: Modifier,
    start: StartRoute,
    onStart: (StartRoute) -> Unit,
    selected: Set<OverviewItem>,
    onSelect: (Set<OverviewItem>) -> Unit,
    tabs: Set<String>,
    onTabs: (Set<String>) -> Unit,
    publish: (Long) -> Unit,
    onLoggedIn: (generation: Long, freshLogin: Boolean) -> Unit,
) {
    // Remove the old form synchronously, including its input connection and back handler.
    key(start) {
        val page = modifier.resultEntrance()
        when (start) {
            StartRoute.Welcome -> WelcomePage(page, onStart)
            StartRoute.Custom -> InitialLayout(page, selected, onSelect, tabs, onTabs, onStart)
            StartRoute.Local -> Unit // The local workspace has its own navigation and lifetime.
            else -> LoginScreen(
                onLoggedIn = onLoggedIn,
                publish = publish,
                modifier = page,
                restoring = start == StartRoute.RestoreLogin || start == StartRoute.LocalRestore,
                onBack = {
                    onStart(when (start) {
                        StartRoute.CustomLogin -> StartRoute.Custom
                        StartRoute.LocalLogin, StartRoute.LocalRestore -> StartRoute.Local
                        else -> StartRoute.Welcome
                    })
                },
            )
        }
    }
}

@Composable
private fun WelcomePage(modifier: Modifier, open: (StartRoute) -> Unit) {
    val colors = MiuixTheme.colorScheme
    val tint = colors.primary
    Box(
        modifier.fillMaxSize().background(
            Brush.verticalGradient(listOf(tint.copy(alpha = 0.12f), tint.copy(alpha = 0f))),
        ).safeDrawingPadding(),
    ) {
        PageContent(
            insets = PaddingValues(0.dp),
            maxWidth = 460.dp,
            contentPadding = PaddingValues(horizontal = 22.dp, vertical = 28.dp),
            alignment = Alignment.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Image(
                painterResource(R.drawable.ic_launcher_foreground),
                contentDescription = null,
                modifier = Modifier.size(96.dp).clip(RoundedCornerShape(27.dp))
                    .background(colorResource(R.color.ic_launcher_background)),
            )
            Column(
                Modifier.fillMaxWidth().padding(bottom = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    stringResource(R.string.app_name), Modifier.semantics { heading() },
                    style = MiuixTheme.textStyles.title1, color = colors.onBackground,
                )
                Text(
                    "登录校园账号，查看课表、成绩和校园卡",
                    style = MiuixTheme.textStyles.body2,
                    color = colors.onSurfaceVariantSummary, textAlign = TextAlign.Center,
                )
            }
            Button(
                onClick = { open(StartRoute.Login) },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColorsPrimary(),
            ) { Text("校园账号登录") }
            AppCard(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(vertical = 2.dp)) {
                SettingNavRow("自定义起步", "先选概览卡片和底栏页面", leading = { FeatureIcon(MiuixIcons.GridView) }) {
                    open(StartRoute.Custom)
                }
                SettingsRowDivider(58.dp)
                SettingNavRow("本地模式", "无需登录，在本机安排课程", leading = { FeatureIcon(MiuixIcons.Notes) }) {
                    open(StartRoute.Local)
                }
                SettingsRowDivider(58.dp)
                SettingNavRow("从备份恢复", "登录原校园账号后选择备份文件", leading = { FeatureIcon(MiuixIcons.Backup) }) {
                    open(StartRoute.RestoreLogin)
                }
            }
        }
    }
}

@Composable
private fun InitialLayout(
    modifier: Modifier,
    selected: Set<OverviewItem>,
    onSelect: (Set<OverviewItem>) -> Unit,
    tabs: Set<String>,
    onTabs: (Set<String>) -> Unit,
    open: (StartRoute) -> Unit,
) {
    val back = { open(StartRoute.Welcome) }
    BackHandler(onBack = back)
    SubPageScaffold("设置起始布局", back, modifier) {
        WorkspaceHint("新账号登录后会应用你的选择。已有工作区保持原样。以后可以在「更多 → 工作区」中调整。")
        SettingsSection("底栏页面") {
            firstUseTabs.forEachIndexed { index, id ->
                if (index > 0) SettingsRowDivider()
                SettingSwitchRow(workspaceLabel(id), id in tabs, { show ->
                    onTabs(if (show) tabs + id else tabs - id)
                })
            }
        }
        WorkspaceHint("概览和更多始终保留。隐藏入口不会停用对应组件。")
        SettingsSection("概览卡片") {
            OverviewItem.entries.forEachIndexed { index, item ->
                if (index > 0) SettingsRowDivider()
                SettingSwitchRow(item.title, item in selected, { show ->
                    onSelect(if (show) selected + item else selected - item)
                })
            }
        }
        Button(
            onClick = { open(StartRoute.CustomLogin) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 20.dp),
            colors = ButtonDefaults.buttonColorsPrimary(),
        ) { Text("继续登录") }
    }
}
