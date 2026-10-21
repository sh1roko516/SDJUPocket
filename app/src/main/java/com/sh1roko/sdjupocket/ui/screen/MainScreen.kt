package com.sh1roko.sdjupocket.ui.screen

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import com.sh1roko.sdjupocket.R
import com.sh1roko.sdjupocket.ui.theme.TabDadaCodeIcon
import com.sh1roko.sdjupocket.ui.theme.TabMoreIcon
import com.sh1roko.sdjupocket.ui.theme.TabOverviewIcon
import com.sh1roko.sdjupocket.ui.theme.TabScheduleIcon
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar

/** 底部 4 个 tab 的定义。icon 不带状态，选中态由 NavigationBarItem 着色。 */
private data class MainTab(
    @StringRes val labelRes: Int,
    val icon: ImageVector,
)

private val MainTabs = listOf(
    MainTab(R.string.tab_overview, TabOverviewIcon),
    MainTab(R.string.tab_dada_code, TabDadaCodeIcon),
    MainTab(R.string.tab_schedule, TabScheduleIcon),
    MainTab(R.string.tab_more, TabMoreIcon),
)

/**
 * M0 主界面：Miuix Scaffold + 固定标题栏 + 底部 NavigationBar。
 * 目前用 rememberSaveable 的 Int 状态切 tab；接入 Navigation 时替换这段即可。
 */
@Composable
fun MainScreen(modifier: Modifier = Modifier) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    Scaffold(
        modifier = modifier,
        topBar = {
            SmallTopAppBar(title = stringResource(R.string.app_name))
        },
        bottomBar = {
            NavigationBar {
                MainTabs.forEachIndexed { index, tab ->
                    NavigationBarItem(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        icon = tab.icon,
                        label = stringResource(tab.labelRes),
                    )
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.Center,
        ) {
            when (selectedTab) {
                0 -> OverviewScreen()
                1 -> DadaCodeScreen()
                2 -> ScheduleScreen()
                else -> MoreScreen()
            }
        }
    }
}
