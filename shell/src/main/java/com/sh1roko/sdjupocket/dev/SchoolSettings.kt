package com.sh1roko.sdjupocket.dev

import androidx.compose.runtime.*
import com.sh1roko.sdjupocket.platform.runtime.SessionRequest
import com.sh1roko.sdjupocket.ui.component.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal val SchoolStatus.needsAttention get() = this != SchoolStatus.NONE && this != SchoolStatus.READY

internal fun Inventory.pendingSchoolPlugin(entry: Entry) = schoolParticipants(entry).firstOrNull {
    schoolStatus(it).needsAttention
}

internal fun SchoolStatus.label(): String = when (this) {
    SchoolStatus.NONE -> ""
    SchoolStatus.UNSUPPORTED -> "暂不支持"
    SchoolStatus.PROVIDER -> "需适配器"
    SchoolStatus.SIGN_IN -> "待选账号"
    SchoolStatus.GRANT -> "待授权"
    SchoolStatus.READY -> "已授权"
}

private fun String.accountName() = when (this) {
    "a" -> "模拟账号 A"
    "b" -> "模拟账号 B"
    else -> "未知账号"
}

private fun SchoolState.accountLabel() = when {
    damaged -> "记录损坏"
    expired -> "已过期"
    else -> account?.accountName() ?: "未选择"
}

// Permission names and descriptions must come from host policy, never from a plugin label.
internal fun SessionRequest.title() =
    if (this == enrolments)
        "读取模拟课程与学分"
    else "暂不支持此请求"

internal fun SessionRequest.description() = "$provider · $session\n$operation"

@Composable
internal fun SchoolAccountLink(inventory: Inventory, model: ShellModel) {
    SettingNavRow("学校账号", "模拟教务 · 管理查询授权", inventory.school.accountLabel()) {
        model.settings(SettingsPage.Account())
    }
}

@Composable
internal fun SchoolAccessLink(item: Entry, inventory: Inventory, model: ShellModel) {
    SettingNavRow("学校授权", inventory.school.accountLabel(), inventory.schoolStatus(item).label()) {
        model.settings(SettingsPage.Access(item.spec.id))
    }
}

@Composable
internal fun SchoolAccountPage(state: ShellState, model: ShellModel) {
    val inventory = requireNotNull(state.inventory)
    val school = inventory.school
    val active = school.account
    var pending by remember(school.sessionId) { mutableStateOf<String?>(null) }
    val note = when {
        school.damaged -> "模拟账号记录已损坏。重新选择后会重建记录，插件需重新授权。"
        school.expired -> "上次模拟会话已过期。请选择账号并重新授权。"
        active != null -> {
            val end = Instant.ofEpochMilli(school.expiresAt).atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("M 月 d 日 HH:mm"))
            "模拟会话有效至 $end。只使用本地虚构数据，不会登录真实教务系统。"
        }
        else -> "模拟会话有效期为 24 小时。只使用本地虚构数据，不会登录真实教务系统。"
    }
    SettingsSection("上海电机学院 · 模拟教务") {
        for ((index, id) in demoAccounts.withIndex()) {
            if (index != 0) SettingsRowDivider()
            SettingChoiceRow(id.accountName(), id == active, {
                if (!state.busy && model.ui.value === state) {
                    if (active == null && !school.damaged) model.useAccount(id)
                    else pending = id.takeUnless { it == active || it == pending }
                }
            }, subtitle = if (id == "a") "秋季、春季均有课程" else "仅秋季有课程")
        }
        if (active != null || school.damaged) {
            SettingsRowDivider()
            SettingActionRow(if (school.damaged) "重置账号记录" else "退出模拟账号",
                { if (!state.busy) pending = if (pending == "") null else "" })
        }
        val choice = pending
        SettingsReveal(choice != null) {
            val action = when {
                choice.isNullOrEmpty() -> if (school.damaged) "确认重置" else "确认退出"
                school.damaged -> "重置并使用${choice.accountName()}"
                else -> "切换到${choice.accountName()}"
            }
            SettingsRowDivider()
            SettingsRow("将清除当前学校授权", subtitle = "下次查询需再次授权。插件和偏好设置会保留。")
            SettingActionRow(action, {
                if (choice != null && pending == choice && !state.busy && model.ui.value === state) {
                    pending = null
                    model.useAccount(choice.takeIf { it.isNotEmpty() })
                }
            }, danger = true, trailingText = if (choice.isNullOrEmpty()) "清除授权" else "确认")
            SettingActionRow("取消", { pending = null })
        }
    }
    Hint(note)
    SettingsSection("学校适配器") { SchoolAdapterRow(state, model) }
    val requesters = inventory.entries.filter { it.spec.requests.isNotEmpty() }
    SettingsSection("插件查询权限") {
        if (requesters.isEmpty()) {
            SettingsRow("暂无申请", subtitle = "在插件管理中安装「教务查询」后，可以在这里查看和撤销授权。")
        }
        requesters.forEachIndexed { index, item ->
            if (index != 0) SettingsRowDivider()
            val grants = item.spec.requests.count { school.granted(item, it) }
            val summary = if (grants == 0) "未授权" else "已授权 $grants 项"
            val page = SettingsPage.Access(item.spec.id)
            SettingNavRow(item.spec.name, item.spec.id, summary) {
                if (page == state.pages.dropLast(1).lastOrNull()) model.close() else model.settings(page)
            }
        }
    }
}

@Composable
private fun SchoolAdapterRow(state: ShellState, model: ShellModel) {
    val inventory = requireNotNull(state.inventory)
    val adapter = inventory.byId[DEMO_ADAPTER]
    when {
        adapter == null && state.examples.none { inventory.school.trusted(it.entry) } -> SettingsRow(
            "无法读取内置适配器", subtitle = "请检查开发版安装包后重试。模拟查询不接受其他同名插件。",
        )
        adapter == null -> {
            SettingsRow("尚未安装学校适配器", subtitle = "教务查询依赖「上海电机学院适配器示例」。安装不会授权。")
            SettingsRowDivider()
            SettingActionRow("安装内置适配器", {
                if (!state.busy && model.ui.value === state) model.installSchoolAdapter()
            }, trailingText = "安装")
        }
        !inventory.school.trusted(adapter) -> SettingsRow(
            "适配器来源不符", subtitle = "请先卸载占用 $DEMO_ADAPTER 标识的本地插件，再安装内置适配器。",
        )
        inventory.config(adapter).damaged -> SettingsRow(
            "适配器设置损坏", subtitle = "请先在插件设置里重置适配器。",
        )
        !adapter.enabled -> SettingSwitchRow("启用内置适配器", false, {
            if (it && model.ui.value === state) model.toggleSource(adapter)
        }, subtitle = "启用后可管理使用它的插件授权", enabled = !state.busy)
        else -> SettingValueRow("内置模拟适配器", "已启用")
    }
}

@Composable
internal fun SchoolSetupRow(item: Entry, state: ShellState, model: ShellModel, status: SchoolStatus) {
    val inventory = requireNotNull(state.inventory)
    when (status) {
        SchoolStatus.PROVIDER -> SchoolAdapterRow(state, model)
        SchoolStatus.SIGN_IN -> SettingNavRow("选择学校账号", "使用模拟账号体验查询，不会访问真实教务系统。") {
            model.settings(SettingsPage.Account())
        }
        SchoolStatus.GRANT -> if (item == state.selected) SchoolAccessLink(item, inventory, model)
            else SettingNavRow("提供者待授权", "请先为「${item.spec.name}」配置学校权限") {
                model.settings(SettingsPage.Access(item.spec.id))
            }
        SchoolStatus.UNSUPPORTED -> SettingsRow("暂不可运行", subtitle = "此版本不支持插件申请的学校服务。")
        else -> Unit
    }
}

@Composable
internal fun SchoolAccessPage(item: Entry, state: ShellState, model: ShellModel) {
    val inventory = requireNotNull(state.inventory)
    val school = inventory.school
    val status = inventory.schoolStatus(item)
    val bundled = state.examples.any { it.entry.digest == item.digest }
    SettingsSection(if (bundled) "内置示例" else "本地插件 · 未验证发布者") {
        SettingsRow(item.spec.name, subtitle = "${item.spec.id} · ${item.digest.take(12)}")
        SettingsRowDivider()
        if (state.pages.any { it is SettingsPage.Account }) {
            SettingValueRow("学校账号", school.accountLabel())
        } else SchoolAccountLink(inventory, model)
    }
    val ready = inventory.resolution.getValue(item.spec.id).ready
    val canGrant = ready && item.enabled && school.account != null && status == SchoolStatus.GRANT
    SettingsSection("查询范围") {
        when {
            status == SchoolStatus.PROVIDER -> SchoolAdapterRow(state, model)
            !item.enabled -> SettingsRow("插件已停用", subtitle = "请在插件详情中启用后再授权。")
            !ready -> SettingsRow("依赖未就绪", subtitle = "请在插件详情中检查所需插件与能力。")
            status == SchoolStatus.SIGN_IN -> SettingsRow("请先选择模拟账号")
            status == SchoolStatus.UNSUPPORTED -> SettingsRow("此版本不支持插件申请的学校服务。")
            else -> Unit
        }
        item.spec.requests.forEachIndexed { index, request ->
            if (index > 0) SettingsRowDivider()
            val granted = school.granted(item, request)
            var confirming by remember(school.sessionId, item.digest, request, granted) { mutableStateOf(false) }
            SettingsRow(request.title(), subtitle = request.description())
            if (granted) {
                SettingActionRow("撤销授权", {
                    if (!state.busy && model.ui.value === state) model.allowQuery(item, request, false)
                }, trailingText = "已授权", danger = true)
            } else if (canGrant) {
                SettingActionRow("允许只读查询", { if (!state.busy) confirming = !confirming }, trailingText = "未授权")
                SettingsReveal(confirming) {
                    SettingsRow("允许「${item.spec.name}」读取${school.accountLabel()}的课程与学分？",
                        subtitle = "仅限当前插件包和本次账号会话。切换账号、退出或会话到期后需要重新授权。")
                    SettingActionRow("确认授权", {
                        if (confirming && !state.busy && model.ui.value === state) {
                            confirming = false
                            model.allowQuery(item, request, true)
                        }
                    }, trailingText = "只读")
                    SettingActionRow("取消", { confirming = false })
                }
            }
        }
    }
    Hint("插件只能收到模拟查询结果，无法读取登录凭据。若将它设为其他插件的服务来源，调用方也可能收到这些结果。")
}
