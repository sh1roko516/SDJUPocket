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
    else -> if (isCampusProfile()) "校园账号" else "未知账号"
}

private fun SchoolState.accountLabel() = when {
    damaged -> "记录损坏"
    expired -> "已过期"
    else -> account?.accountName() ?: "未选择"
}

// Permission names and descriptions must come from host policy, never from a plugin label.
internal fun SessionRequest.title() = when (this) {
    enrolments -> "读取模拟课程与学分"
    academicRead -> "读取真实考试安排、成绩与绩点"
    demoAcademicRead -> "读取模拟考试安排与成绩"
    scheduleRead -> "读取模拟周课表"
    jwglRead -> "读取真实教务课表、学期和每日课次"
    selectionRead -> "读取模拟可选课程和已选课程"
    selectionAdd -> "发起模拟选课"
    selectionDrop -> "发起模拟退课"
    else -> "暂不支持此请求"
}

internal fun SessionRequest.description() = "$provider · $session\n$operation"

private fun SchoolState.grantSummary(item: Entry): String {
    val granted = item.spec.requests.filter { granted(item, it) }
    return when {
        granted.isEmpty() -> "未授权"
        granted.size == item.spec.requests.size -> "已授权"
        !queriesGranted(item) -> "已授权 ${granted.size} 项"
        selectionAdd in granted -> "查询、选课"
        selectionDrop in granted -> "查询、退课"
        else -> "仅查询"
    }
}

@Composable
internal fun SchoolAccountLink(inventory: Inventory, model: ShellModel) {
    SettingNavRow("学校账号", "校园与模拟账号 · 管理插件授权", inventory.school.accountLabel()) {
        model.settings(SettingsPage.Account())
    }
}

@Composable
internal fun SchoolAccessLink(item: Entry, inventory: Inventory, model: ShellModel) {
    val status = inventory.schoolStatus(item)
    val summary = if (status == SchoolStatus.READY) inventory.school.grantSummary(item) else status.label()
    SettingNavRow("学校授权", inventory.school.accountLabel(), summary) {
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
        school.campus -> "切换到模拟账号将退出校园账号，清除原有授权。模拟账号不能访问真实教务数据。"
        school.damaged -> "学校账号记录已损坏。重新登录或选择账号后会重建记录，插件需重新授权。"
        school.expired -> "上次模拟会话已过期。请选择账号并重新授权。"
        active != null -> {
            val end = Instant.ofEpochMilli(school.expiresAt).atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("M 月 d 日 HH:mm"))
            "模拟会话有效至 $end。只使用本地虚构数据，不会登录真实教务系统。"
        }
        else -> "模拟会话有效期为 24 小时。只使用本地虚构数据，不会登录真实教务系统。"
    }
    CampusSignIn(state, model, school)
    SettingsSection("模拟教务") {
        for ((index, id) in demoAccounts.withIndex()) {
            if (index != 0) SettingsRowDivider()
            SettingChoiceRow(id.accountName(), id == active, {
                if (!state.busy && model.ui.value === state) {
                    if (active == null && !school.damaged) model.useAccount(id)
                    else pending = id.takeUnless { it == active || it == pending }
                }
            }, subtitle = if (id == "a") "学分查询有春秋两季记录 · 选课独立保存" else "学分查询仅有秋季记录 · 选课独立保存")
        }
        if ((active != null && !school.campus) || school.damaged) {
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
            SettingsRow("将清除当前学校授权", subtitle = "下次查询或操作需重新授权。插件和偏好设置会保留。")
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
    if (active != null && !school.campus) SettingsSection("模拟选课") {
        var resetting by remember(inventory.revision, school.sessionId) { mutableStateOf(false) }
        SettingsReveal(!resetting) {
            SettingActionRow("重置模拟选课记录", { resetting = true })
        }
        SettingsReveal(resetting) {
            SettingsRow("清空${active.accountName()}的已选课程？",
                subtitle = "重置后无法恢复。保留授权和其他模拟账号的记录。")
            SettingActionRow("确认清空", {
                if (!state.busy && resetting && model.ui.value === state) {
                    resetting = false
                    model.resetSelection(state)
                }
            }, danger = true)
            SettingActionRow("取消", { resetting = false })
        }
    }
    SettingsSection("学校适配器") { SchoolAdapterRow(state, model) }
    val requesters = inventory.entries.filter { it.spec.requests.isNotEmpty() }
    SettingsSection("插件授权") {
        if (requesters.isEmpty()) {
            SettingsRow("暂无申请", subtitle = "安装需要学校权限的插件后，可以在这里查看和撤销授权。")
        }
        requesters.forEachIndexed { index, item ->
            if (index != 0) SettingsRowDivider()
            val page = SettingsPage.Access(item.spec.id)
            SettingNavRow(item.spec.name, item.spec.id, school.grantSummary(item)) {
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
            "无法读取内置适配器", subtitle = "请检查开发版安装包后重试。学校查询不接受其他同名插件。",
        )
        adapter == null -> {
            SettingsRow("尚未安装学校适配器", subtitle = "真实和模拟教务共用内置适配器，查询需分别授权。")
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
        else -> SettingValueRow("内置学校适配器", "已启用")
    }
}

@Composable
internal fun SchoolSetupRow(item: Entry, state: ShellState, model: ShellModel, status: SchoolStatus) {
    val inventory = requireNotNull(state.inventory)
    when (status) {
        SchoolStatus.PROVIDER -> SchoolAdapterRow(state, model)
        SchoolStatus.SIGN_IN -> SettingNavRow("选择学校账号",
            if (academicRead in item.spec.requests) "请先登录校园账号，再点「连接考试与成绩」。"
            else if (item.campusReader) "请先登录上海电机学院校园账号。"
            else "使用模拟账号体验查询，不会访问真实教务系统。") {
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
    val canGrant = ready && item.enabled && school.account != null
    val (queries, actions) = item.spec.requests.partition { it.mode == "query" }
    SettingsSection("只读查询") {
        when {
            status == SchoolStatus.PROVIDER -> SchoolAdapterRow(state, model)
            !item.enabled -> SettingsRow("插件已停用", subtitle = "请在插件详情中启用后再授权。")
            !ready -> SettingsRow("依赖未就绪", subtitle = "请在插件详情中检查所需插件与能力。")
            status == SchoolStatus.SIGN_IN -> SettingsRow(
                if (item.campusReader) "请先登录校园账号" else "请先选择模拟账号",
            )
            status == SchoolStatus.UNSUPPORTED -> SettingsRow("此版本不支持插件申请的学校服务。")
            else -> Unit
        }
        if (actions.any { school.granted(item, it) }) {
            SettingsRow("撤销查询权限会同时撤销此插件的选课和退课权限。")
        }
        SchoolRequestRows(item, state, model, queries, canGrant && status == SchoolStatus.GRANT)
    }
    if (actions.isNotEmpty()) {
        SettingsSection("模拟操作 · 可选") {
            if (status == SchoolStatus.GRANT) {
                SettingsRow("请先授权只读查询", subtitle = "只查看课程无需授权以下操作。")
            } else {
                SettingsRow("每次操作都要在口袋电机中确认", subtitle = "授权只允许插件发起请求，不会选课或退课。")
            }
            SchoolRequestRows(item, state, model, actions, canGrant && status == SchoolStatus.READY)
        }
    }
    val sharing = if (item.spec.provides.isEmpty()) "" else "若将它设为其他插件的服务来源，调用方也可能收到查询结果。"
    val scope = if (academicRead in item.spec.requests) "此查询可读取真实考试安排、历年成绩和绩点，包括缓存。"
        else if (jwglRead in item.spec.requests) "此查询可读取真实教务课表和已缓存的学期，不会提交选课或退课。"
        else "仅使用本地模拟数据。"
    Hint("${scope}插件无法读取登录凭据。$sharing")
}

@Composable
private fun SchoolRequestRows(
    item: Entry, state: ShellState, model: ShellModel, requests: List<SessionRequest>, canGrant: Boolean,
) {
    val inventory = requireNotNull(state.inventory)
    val school = inventory.school
    var pending by remember(school.sessionId, item.digest, inventory.revision) { mutableStateOf<SessionRequest?>(null) }
    requests.forEachIndexed { index, request ->
        val action = request.mode == "action"
        if (index > 0 || action) SettingsRowDivider()
        SettingsRow(request.title(), subtitle = request.description())
        if (school.granted(item, request)) {
            val revoke = when (request) {
                selectionAdd -> "撤销选课授权"
                selectionDrop -> "撤销退课授权"
                else -> "撤销查询授权"
            }
            SettingActionRow(revoke, {
                if (!state.busy && model.ui.value === state) model.allowQuery(item, request, false)
            }, trailingText = "已授权", danger = true)
        } else if (canGrant) {
            val label = if (action) "允许${request.title()}" else "允许只读查询"
            SettingActionRow(label, {
                if (!state.busy && model.ui.value === state) pending = request.takeUnless { it == pending }
            }, trailingText = "未授权")
            SettingsReveal(pending == request) {
                val scope = "仅限当前插件包和${school.accountLabel()}的本次会话。"
                val detail = if (action) "每次操作都需你在口袋电机中核对账号、课程并确认。"
                    else if (request == academicRead) "可读取考试地点、历年成绩与绩点。请在学校账号中连接考试与成绩。"
                    else if (request == jwglRead) "可查询每周的课程、时间和教室，查看学期与每日课次。重新登录、切换账号或退出后需再次授权。"
                    else "切换账号、退出或会话到期后需要重新授权。"
                SettingsRow("允许「${item.spec.name}」${request.title()}？", subtitle = scope + detail)
                SettingActionRow("确认授权", {
                    if (pending == request && !state.busy && model.ui.value === state) {
                        pending = null
                        model.allowQuery(item, request, true)
                    }
                }, trailingText = if (action) request.title() else "只读")
                SettingActionRow("取消", { if (pending == request) pending = null })
            }
        }
    }
}
