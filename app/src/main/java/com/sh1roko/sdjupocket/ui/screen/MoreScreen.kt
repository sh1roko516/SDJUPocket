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
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sh1roko.sdjupocket.data.local.ThemeMode
import com.sh1roko.sdjupocket.di.ServiceLocator
import com.sh1roko.sdjupocket.modules.ModuleStore
import com.sh1roko.sdjupocket.ui.component.FeatureIcon
import com.sh1roko.sdjupocket.ui.component.SettingNavRow
import com.sh1roko.sdjupocket.ui.component.SettingsRowDivider
import com.sh1roko.sdjupocket.ui.component.SettingsSection
import com.sh1roko.sdjupocket.ui.theme.ElectricityIcon
import com.sh1roko.sdjupocket.ui.theme.TabOverviewIcon
import com.sh1roko.sdjupocket.ui.theme.TabScheduleIcon
import com.sh1roko.sdjupocket.ui.theme.TabStudyIcon
import com.sh1roko.sdjupocket.ui.viewmodel.SettingsViewModel
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Alarm
import top.yukonga.miuix.kmp.icon.extended.Link
import top.yukonga.miuix.kmp.icon.extended.Backup
import top.yukonga.miuix.kmp.icon.extended.BankCards
import top.yukonga.miuix.kmp.icon.extended.ContactsCircle
import top.yukonga.miuix.kmp.icon.extended.GridView
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.icon.extended.Location
import top.yukonga.miuix.kmp.icon.extended.Lock
import top.yukonga.miuix.kmp.icon.extended.Notes
import top.yukonga.miuix.kmp.icon.extended.Settings
import top.yukonga.miuix.kmp.icon.extended.Store
import top.yukonga.miuix.kmp.icon.extended.Theme

@Composable
internal fun MoreScreen(
    contentPadding: PaddingValues,
    workspaceName: String,
    onOpen: (Destination) -> Unit,
    scrollUnderTopBar: Boolean = false,
    settingsViewModel: SettingsViewModel = viewModel(),
) {
    val settings by settingsViewModel.settings.collectAsState()
    val modules by ModuleStore.get(LocalContext.current).state.collectAsState()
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
        for ((section, entries) in modules.more) {
            if (entries.isEmpty()) continue
            key(section) {
                SettingsSection(section) {
                    entries.forEachIndexed { index, entry ->
                        key(entry.id) {
                            if (index > 0) SettingsRowDivider(startInset = 64.dp)
                            val target = entry.destination
                            val subtitle = when (target) {
                                Destination.Account -> auth.userName.ifBlank { auth.loginName }
                                else -> entry.subtitle
                            }
                            val value = when (target) {
                                Destination.Appearance -> when (settings.themeMode) {
                                    ThemeMode.System -> "跟随系统"
                                    ThemeMode.Light -> "浅色"
                                    ThemeMode.Dark -> "深色"
                                }
                                Destination.OverviewSettings -> workspaceName.take(12)
                                Destination.Modules -> "${managedModules.count { modules.enabled(it) }} 项启用"
                                else -> null
                            }
                            SettingNavRow(
                                entry.title, subtitle = subtitle, value = value,
                                leading = { FeatureIcon(target.moreIcon) },
                            ) { onOpen(target) }
                        }
                    }
                }
            }
        }
    }
}

private val Destination.moreIcon: ImageVector
    get() = when (this) {
        Destination.ExamsAndGrades -> MiuixIcons.Notes
        Destination.TrainingPlan -> TabStudyIcon
        Destination.Seats -> TabScheduleIcon
        Destination.Electricity -> ElectricityIcon
        Destination.Card -> MiuixIcons.BankCards
        Destination.CampusMap -> MiuixIcons.Location
        Destination.Station -> MiuixIcons.Store
        Destination.Appearance -> MiuixIcons.Theme
        Destination.OverviewSettings -> TabOverviewIcon
        Destination.Modules -> MiuixIcons.Settings
        Destination.Plugins -> MiuixIcons.Link
        Destination.Reminders -> MiuixIcons.Alarm
        Destination.Widgets -> MiuixIcons.GridView
        Destination.Account -> MiuixIcons.ContactsCircle
        Destination.Backup -> MiuixIcons.Backup
        Destination.Security -> MiuixIcons.Lock
        else -> MiuixIcons.Info
    }
