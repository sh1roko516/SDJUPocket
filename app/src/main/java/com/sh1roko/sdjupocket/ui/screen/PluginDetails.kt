package com.sh1roko.sdjupocket.ui.screen

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sh1roko.sdjupocket.extensions.InstalledPlugin
import com.sh1roko.sdjupocket.extensions.PluginChange
import com.sh1roko.sdjupocket.extensions.PluginCodec
import com.sh1roko.sdjupocket.extensions.PluginPackage
import com.sh1roko.sdjupocket.ui.component.SettingSwitchRow
import com.sh1roko.sdjupocket.ui.component.SettingValueRow
import com.sh1roko.sdjupocket.ui.component.SettingsReveal
import com.sh1roko.sdjupocket.ui.component.SettingsRow
import com.sh1roko.sdjupocket.ui.component.SettingsRowDivider
import com.sh1roko.sdjupocket.ui.component.SettingsSection
import com.sh1roko.sdjupocket.ui.component.TopBarAction
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val EXAMS_NOTICE = "读取当前账号下一场考试的名称和时间，用于展示倒计时，可打开口袋电机的考试安排。插件不能联网。"
private const val RESET_NOTICE = "插件将停用，当前账号对它的授权会清除。"

internal fun removePluginPrompt(id: String) = PluginPrompt(
    "移除插件？",
    "将从当前账号移除 $id 并清除历史版本和授权。工作区保留卡片位置。原始安装文件和教务数据会保留。",
    "移除", PluginChange.Remove(id),
)

@Composable
internal fun PluginDetails(
    plugin: InstalledPlugin,
    paused: Boolean,
    interactive: Boolean,
    request: (PluginPrompt) -> Unit,
) {
    val pkg = plugin.pkg
    val id = pkg.id
    val needsExams = PluginCodec.EXAMS_READ in pkg.permissions
    val ready = !needsExams || plugin.granted
    SettingsSection("当前账号") {
        SettingsRow(pkg.name, subtitle = "$id · ${pkg.version}")
        if (plugin.enabled) SettingsRow("添加到概览", subtitle = "在「更多 → 工作区 → 卡片」中添加插件卡片。")
        SettingsRowDivider()
        if (needsExams) {
            SettingSwitchRow(
                title = "允许读取考试安排",
                subtitle = EXAMS_NOTICE,
                checked = plugin.granted,
                enabled = interactive,
                onCheckedChange = { grant ->
                    val action = if (grant) "授权" else "撤销"
                    val message = if (grant) EXAMS_NOTICE else "撤销后会同时停用插件，卡片将停止显示考试数据。"
                    request(PluginPrompt(
                        if (grant) "允许读取考试安排？" else "撤销考试权限？",
                        "$id\n\n$message", action, PluginChange.Grant(id, grant),
                    ))
                },
            )
            SettingsRowDivider()
        }
        SettingSwitchRow(
            title = "启用插件",
            subtitle = when {
                !ready -> "请先允许读取考试安排。"
                paused -> "全部插件已暂停。恢复后将按此设置显示卡片。"
                plugin.enabled && needsExams -> "停用时会同时撤销考试权限。"
                else -> "启用后可在概览查看插件卡片。"
            },
            checked = plugin.enabled,
            enabled = interactive && (ready || plugin.enabled),
            onCheckedChange = { enable ->
                val action = if (enable) "启用" else "停用"
                val message = when {
                    !enable && needsExams -> "插件卡片将隐藏，当前账号的考试权限会同时撤销。"
                    !enable -> "插件卡片将隐藏，安装包仍会保留。"
                    paused -> "全部插件仍处于暂停状态。恢复后将显示此插件的卡片。"
                    else -> "此插件将为当前账号提供 ${pkg.cards.size} 张概览卡片。"
                }
                request(PluginPrompt("${action}插件？", "$id\n\n$message", action, PluginChange.Enable(id, enable)))
            },
        )
    }
    SettingsSection("版本管理") {
        if (plugin.canRollback) {
            SettingsRow(
                "回滚到上一版本", subtitle = RESET_NOTICE,
                trailing = {
                    TopBarAction("回滚", enabled = interactive) {
                        request(PluginPrompt(
                            "回滚插件？", "将用上一个可用版本替换 $id 的 ${pkg.version} 版。$RESET_NOTICE",
                            "回滚", PluginChange.Rollback(id),
                        ))
                    }
                },
            )
            SettingsRowDivider()
        }
        SettingsRow("移除插件", subtitle = "清除当前账号的安装包、历史版本和授权。", trailing = {
            TopBarAction("移除", enabled = interactive) { request(removePluginPrompt(id)) }
        })
    }
    PluginManifest(pkg, previous = null, installed = true)
    PluginCards(pkg, expandFirst = false)
}

@Composable
internal fun PluginInstallPreview(
    pkg: PluginPackage,
    previous: PluginPackage?,
    quarantined: Boolean,
    interactive: Boolean,
    confirm: (title: String, message: String, action: String) -> Unit,
) {
    val blocked = when {
        quarantined -> "同标识的插件已隔离，请先移除后再安装。"
        previous == null -> null
        previous.source != pkg.source -> "来源与已安装版本（${previous.source}）不一致，无法升级。"
        PluginCodec.version(pkg.version) <= PluginCodec.version(previous.version) ->
            "请选择高于已安装版本 ${previous.version} 的插件包。"
        else -> null
    }
    val upgrade = previous != null
    val added = previous != null && PluginCodec.EXAMS_READ in (pkg.permissions - previous.permissions)
    val action = if (upgrade) "升级" else "安装"
    val notice = when {
        added -> "新版新增读取考试安排的权限。$RESET_NOTICE"
        upgrade -> RESET_NOTICE
        else -> "安装后默认未启用，不会自动获得授权。"
    }
    PluginManifest(pkg, previous, installed = false)
    PluginCards(pkg, expandFirst = blocked == null)
    SettingsSection("安装检查") {
        if (blocked != null) {
            SettingsRow("无法${action}", subtitle = blocked)
        } else {
            SettingsRow(
                if (upgrade) "更新当前账号的插件" else "安装到当前账号",
                subtitle = if (upgrade) "${notice}取消可保留现有版本。" else notice,
            )
            Button(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                enabled = interactive,
                onClick = {
                    val update = if (previous == null) pkg.version else "${previous.version} → ${pkg.version}"
                    val permission = if (PluginCodec.EXAMS_READ in pkg.permissions) EXAMS_NOTICE else "不读取账号数据，不能联网。"
                    confirm(
                        "${action}插件？",
                        "${pkg.id} · $update\n声明来源 ${pkg.source}，发布者身份未经验证。\n\n$permission\n\n$notice",
                        action,
                    )
                },
            ) {
                Text(action)
            }
        }
    }
}

@Composable
private fun PluginManifest(pkg: PluginPackage, previous: PluginPackage?, installed: Boolean) {
    SettingsSection("插件信息") {
        if (!installed) {
            val versions = if (previous == null) pkg.version else "${previous.version} → ${pkg.version}"
            SettingsRow(pkg.name, subtitle = "${pkg.id} · $versions")
            SettingsRowDivider()
        }
        SettingsRow("声明来源 · ${pkg.source}", subtitle = "来源由插件作者填写，发布者身份未经验证。请仅安装可信文件。")
        if (!installed || pkg.permissions.isEmpty()) {
            SettingsRowDivider()
            SettingsRow(
                "所需数据",
                subtitle = if (PluginCodec.EXAMS_READ in pkg.permissions) EXAMS_NOTICE else "不读取账号数据",
            )
        }
        SettingsRowDivider()
        SettingValueRow("联网目标", "无")
        SettingsRowDivider()
        SelectionContainer { SettingsRow("文件 SHA-256", subtitle = pkg.sha256) }
    }
}

@Composable
private fun PluginCards(pkg: PluginPackage, expandFirst: Boolean) {
    var expanded by remember(pkg.sha256, expandFirst) {
        mutableStateOf(pkg.cards.firstOrNull()?.id?.takeIf { expandFirst })
    }
    SettingsSection("卡片预览 · 不读取账号数据") {
        pkg.cards.forEachIndexed { index, card ->
            if (index > 0) SettingsRowDivider()
            val open = expanded == card.id
            SettingsRow(
                title = card.title,
                subtitle = card.id,
                onClick = { expanded = if (open) null else card.id },
                trailing = {
                    Text(if (open) "收起" else "展开", style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.primary)
                },
            )
            SettingsReveal(open) { PluginCardPreview(card) }
        }
    }
}
