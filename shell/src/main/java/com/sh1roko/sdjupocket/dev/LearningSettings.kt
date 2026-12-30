package com.sh1roko.sdjupocket.dev

import androidx.compose.runtime.*
import com.sh1roko.sdjupocket.ui.component.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal fun LearningAccess.label(entry: Entry?) = when {
    damaged -> "需重新登录"
    paused -> "需验证"
    session == null -> "未登录"
    entry == null -> "已登录"
    !allowed(entry) -> "待授权"
    entry.learningReader -> "检查来源"
    else -> "已授权"
}

@Composable
internal fun LearningLink(inventory: Inventory, model: ShellModel, entry: Entry? = null) {
    val access = inventory.learning
    val status = if (!access.paused && entry != null && inventory.canReadLearning(entry)) "已授权" else access.label(entry)
    SettingNavRow("学习通账号", "登录、同步与读取权限", status) { model.settings(SettingsPage.Learning()) }
}

@Composable
internal fun LearningSettings(state: ShellState, model: ShellModel) {
    val inventory = requireNotNull(state.inventory)
    val access = inventory.learning
    val active = access.session != null
    var replace by remember(access.session, access.paused) { mutableStateOf(access.paused) }
    var leaving by remember(state) { mutableStateOf(false) }
    var grant by remember(state) { mutableStateOf<String?>(null) }
    if (access.damaged) SettingsSection("无法解密本地凭据") {
        SettingsRow("可重新登录，或移除无法读取的本地记录。")
        SettingActionRow("清除损坏的登录记录", { model.signOutLearning(state) }, danger = true)
    }
    if (state.syncing) {
        SettingsSection("学习通") {
            SettingsRow("正在验证并同步", subtitle = "等待学习通返回课程、作业与考试")
            SettingActionRow("取消", model::stopSync)
        }
    }
    if (active) {
        val time = access.fetchedAt?.let {
            Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("M 月 d 日 HH:mm"))
        }
        SettingsSection("我的学习通") {
            SettingsRow(when {
                access.paused -> "需重新验证 · 已暂停同步"
                access.renewable -> "已登录 · 支持自动续期"
                else -> "网页登录 · 过期后需手动验证"
            },
                subtitle = when {
                    time == null -> "还没有本地记录，请同步"
                    access.partial -> "上次同步 $time · 部分资料暂不可用"
                    else -> "上次同步 $time"
                })
            if (!state.busy) {
                SettingsRowDivider()
                if (!access.paused) SettingActionRow("立即同步", { model.syncLearning(state) })
                SettingActionRow(if (replace) "收起登录" else "重新登录或切换账号", { replace = !replace })
            }
        }
    }
    if (!active || replace) key(access.session) {
        LearningForm(state.busy) { model.syncLearning(state, it) }
        Hint("本页由口袋电机提供。账号仅用于本机登录，插件不会收到密码或登录凭据。登录后需单独授权读取记录。")
    }
    if (!active) return

    val plugins = inventory.entries.filter { it.usesLearning }.sortedBy { it.learningReader }
    SettingsSection("允许读取课程、作业和考试") {
        if (plugins.isEmpty()) SettingsRow("尚未安装学习插件")
        plugins.forEachIndexed { index, entry ->
            if (index != 0) SettingsRowDivider()
            val approved = access.allowed(entry)
            val source = if (entry.learningReader) inventory.serviceProvider(entry, CHAOXING_RECORDS) else null
            val issue = when {
                !entry.enabled -> "已停用"
                inventory.config(entry).damaged -> "请先重置已损坏的插件设置"
                entry.learningReader && source == null -> "请先在插件设置中选择来源"
                source != null && !access.allowed(source) -> "请先授权来源「${source.spec.name}」"
                else -> null
            }
            val origin = when {
                state.examples.any { it.entry.digest == entry.digest } -> "内置"
                entry.signer != null -> "已签名"
                else -> "未验证发布者"
            }
            SettingSwitchRow(entry.spec.name, approved, { checked ->
                if (checked) grant = entry.digest.takeIf { grant != it }
                else model.allowLearning(entry, false, state)
            }, subtitle = listOfNotNull("$origin · ${entry.spec.id}", issue).joinToString("\n"),
                enabled = !state.busy && (approved || issue == null))
            SettingsReveal(!approved && grant == entry.digest) {
                SettingsRow("允许读取当前账号的学习记录？", subtitle =
                    "请核对插件来源。课程、作业与考试可能包含个人信息。授权仅适用于此版本。\n安装包摘要 ${entry.digest.take(16)}")
                SettingActionRow("确认允许读取", { model.allowLearning(entry, true, state) })
            }
        }
    }
    Hint("授权后打开页面会先显示本地记录，超过 5 分钟自动同步。更换账号或插件版本后需重新授权。")
    if (!state.busy) SettingsSection("本机数据") {
        SettingActionRow("退出学习通", { leaving = !leaving }, danger = true)
        SettingsReveal(leaving) {
            SettingsRow("清除 Dev 的登录凭据、学习记录和授权？", subtitle = "原版口袋电机不受影响。")
            SettingActionRow("确认退出", { model.signOutLearning(state) }, danger = true)
        }
    }
}
