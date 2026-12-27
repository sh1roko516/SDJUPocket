package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.data.local.ThemeMode
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.ui.component.FeatureIcon
import com.sh1roko.sdjupocket.ui.component.SettingNavRow
import com.sh1roko.sdjupocket.ui.component.SettingsRowDivider
import com.sh1roko.sdjupocket.ui.component.SettingsSection
import com.sh1roko.sdjupocket.ui.theme.ElectricityIcon
import com.sh1roko.sdjupocket.ui.theme.TabStudyIcon
import com.sh1roko.sdjupocket.ui.theme.TabScheduleIcon
import com.sh1roko.sdjupocket.ui.theme.TabOverviewIcon
import com.sh1roko.sdjupocket.ui.viewmodel.SettingsViewModel
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.GridView
import top.yukonga.miuix.kmp.icon.extended.Backup
import top.yukonga.miuix.kmp.icon.extended.BankCards
import top.yukonga.miuix.kmp.icon.extended.ContactsCircle
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.Location
import top.yukonga.miuix.kmp.icon.extended.Lock
import top.yukonga.miuix.kmp.icon.extended.Store
import top.yukonga.miuix.kmp.icon.extended.Notes
import top.yukonga.miuix.kmp.icon.extended.Theme

@Composable
internal fun MoreScreen(
    contentPadding: PaddingValues,
    onOpen: (Destination) -> Unit,
    scrollUnderTopBar: Boolean = false,
    settingsViewModel: SettingsViewModel = viewModel(),
) {
    val settings by settingsViewModel.settings.collectAsState()
    val auth = ServiceLocator.authRepository
    Column(
        modifier = Modifier.fillMaxSize()
            .padding(top = if (scrollUnderTopBar) 0.dp else contentPadding.calculateTopPadding())
            .verticalScroll(rememberScrollState())
            .padding(
                top = if (scrollUnderTopBar) contentPadding.calculateTopPadding() else 0.dp,
                bottom = contentPadding.calculateBottomPadding() + 24.dp,
            ),
    ) {
        SettingsSection("学校事务") {
            SettingNavRow(
                "考试与成绩",
                subtitle = "教务考试安排与已公布成绩",
                leading = { FeatureIcon(MiuixIcons.Notes) },
            ) { onOpen(Destination.ExamsAndGrades) }
            SettingsRowDivider(startInset = 64.dp)
            SettingNavRow(
                "培养方案",
                subtitle = "学分进度与课程完成情况",
                leading = { FeatureIcon(TabStudyIcon) },
            ) { onOpen(Destination.TrainingPlan) }
            SettingsRowDivider(startInset = 64.dp)
            SettingNavRow(
                "资讯通知",
                subtitle = "校务公告、一周安排与校内通知",
                leading = { FeatureIcon(MiuixIcons.Info) },
            ) { onOpen(Destination.Notices) }
            SettingsRowDivider(startInset = 64.dp)
            SettingNavRow(
                "座位预约",
                subtitle = "图书馆座位、研讨室与预约记录",
                leading = { FeatureIcon(TabScheduleIcon) },
            ) { onOpen(Destination.Seats) }
        }
        SettingsSection("生活服务") {
            SettingNavRow(
                "宿舍用电",
                subtitle = "剩余电量与用电趋势",
                leading = { FeatureIcon(ElectricityIcon) },
            ) { onOpen(Destination.Electricity) }
            SettingsRowDivider(startInset = 64.dp)
            SettingNavRow(
                "校园卡",
                subtitle = "余额与交易明细",
                leading = { FeatureIcon(MiuixIcons.BankCards) },
            ) { onOpen(Destination.Card) }
            SettingsRowDivider(startInset = 64.dp)
            SettingNavRow(
                "校园地图",
                subtitle = "校区切换、定位和离线底图",
                leading = { FeatureIcon(MiuixIcons.Location) },
            ) { onOpen(Destination.CampusMap) }
            SettingsRowDivider(startInset = 64.dp)
            SettingNavRow(
                "菜鸟驿站",
                subtitle = "身份码与待取包裹",
                leading = { FeatureIcon(MiuixIcons.Store) },
            ) { onOpen(Destination.Station) }
        }
        SettingsSection("个性化") {
            SettingNavRow(
                title = "外观设置",
                subtitle = "配色、全局壁纸与导航栏",
                leading = { FeatureIcon(MiuixIcons.Theme) },
                value = when (settings.themeMode) {
                    ThemeMode.System -> "跟随系统"
                    ThemeMode.Light -> "浅色"
                    ThemeMode.Dark -> "深色"
                },
            ) { onOpen(Destination.Appearance) }
            SettingsRowDivider(startInset = 64.dp)
            SettingNavRow(
                title = "自定义概览页",
                subtitle = "卡片内容、显隐与排序",
                value = "${settings.overview.visible.size} 张",
                leading = { FeatureIcon(TabOverviewIcon) },
            ) { onOpen(Destination.OverviewSettings) }
            SettingsRowDivider(startInset = 64.dp)
            SettingNavRow(
                title = "桌面小组件",
                subtitle = "课表与宿舍电量",
                leading = { FeatureIcon(MiuixIcons.GridView) },
            ) { onOpen(Destination.Widgets) }
        }
        SettingsSection("账号与应用") {
            SettingNavRow(
                title = "登录信息",
                subtitle = auth.userName.ifBlank { auth.loginName },
                leading = { FeatureIcon(MiuixIcons.ContactsCircle) },
            ) { onOpen(Destination.Account) }
            SettingsRowDivider(startInset = 64.dp)
            SettingNavRow(
                "备份与导出",
                subtitle = "加密备份与同账号合并",
                leading = { FeatureIcon(MiuixIcons.Backup) },
            ) { onOpen(Destination.Backup) }
            SettingsRowDivider(startInset = 64.dp)
            SettingNavRow(
                "安全",
                subtitle = "PIN 锁屏、生物识别与截屏保护",
                leading = { FeatureIcon(MiuixIcons.Lock) },
            ) { onOpen(Destination.Security) }
            SettingsRowDivider(startInset = 64.dp)
            SettingNavRow(
                "关于",
                leading = { FeatureIcon(MiuixIcons.Info) },
            ) { onOpen(Destination.About) }
        }
    }
}
