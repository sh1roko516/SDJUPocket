package com.sh1roko.sdjupocket.dev

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.sh1roko.sdjupocket.ui.component.AppCard
import com.sh1roko.sdjupocket.ui.component.SettingActionRow
import com.sh1roko.sdjupocket.ui.component.SettingsRow
import com.sh1roko.sdjupocket.ui.component.SettingsRowDivider
import kotlinx.coroutines.delay

/** Outside the plugin's rendered tree. No plugin-supplied titles or confirmation state. */
@Composable
internal fun SchoolActionDialog(proposal: SchoolProposal, shown: ShellState, model: ShellModel) {
    LaunchedEffect(proposal) {
        delay(proposal.remainingMs())
        model.cancelProposal(proposal, expired = true)
    }
    val cancel = { model.cancelProposal(proposal) }
    val course = proposal.course
    Dialog(onDismissRequest = cancel) {
        AppCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(vertical = 6.dp)) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                SettingsRow("${proposal.action} · 模拟账号 ${proposal.account.uppercase()}",
                    subtitle = "仅在本机模拟，不会向学校提交\n发起插件 · ${proposal.owner.spec.id}")
                SettingsRowDivider()
                SettingsRow(course.name, subtitle = "${course.id} · ${course.teacher} · ${course.credits} 学分\n${course.time}")
                SettingsRowDivider()
                when {
                    proposal.problem != null -> SettingsRow("无法${proposal.action}", subtitle = proposal.problem)
                    proposal.needsGrant -> {
                        SettingsRow("尚未允许${proposal.action}", subtitle = "授权后，请返回页面重新选择课程。")
                        SettingActionRow("前往授权", { model.schoolFromPage(shown) })
                    }
                    else -> SettingActionRow("确认${proposal.action}", { model.confirmProposal(proposal) },
                        danger = proposal.request == selectionDrop)
                }
                SettingActionRow("取消", cancel)
            }
        }
    }
}
