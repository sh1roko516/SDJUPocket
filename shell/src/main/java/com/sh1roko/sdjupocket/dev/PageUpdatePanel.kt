package com.sh1roko.sdjupocket.dev

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.sh1roko.sdjupocket.ui.component.SettingActionRow
import com.sh1roko.sdjupocket.ui.component.SettingsReveal
import com.sh1roko.sdjupocket.ui.component.SettingsRow
import com.sh1roko.sdjupocket.ui.component.SettingsRowDivider
import com.sh1roko.sdjupocket.ui.component.SettingsSection

@Composable
internal fun PageUpdatePanel(
    inventory: Inventory,
    current: Entry,
    target: Entry,
    rollback: Boolean,
    busy: Boolean,
    reviewing: Boolean,
    onReview: () -> Unit,
    onConfirm: () -> Unit,
) {
    val version = "v${target.spec.version}"
    val reveal = remember { BringIntoViewRequester() }
    SettingsSection(if (rollback) "版本管理" else "更新内容") {
        if (!rollback) {
            VersionChanges(inventory, current, target)
            SettingsRowDivider()
        }
        when {
            busy -> SettingsRow("正在处理…")
            reviewing -> SettingActionRow("取消", onReview, trailingText = "收起")
            rollback -> SettingActionRow("回退到上一版", onReview, trailingText = version)
            else -> SettingActionRow("更新插件", onReview, trailingText = version)
        }
        SettingsReveal(reviewing, onRevealed = { reveal.bringIntoView() }) {
            Column(Modifier.bringIntoViewRequester(reveal)) {
                SettingsRowDivider()
                if (rollback) {
                    SettingsRow("v${current.spec.version}  →  $version", subtitle = "${target.spec.name} · 签名密钥一致")
                    VersionChanges(inventory, current, target)
                    SettingsRowDivider()
                    SettingsRow("回退将删除新版", subtitle =
                        "恢复上一版的代码、设置和本地记录。当前版本的代码、设置和记录将被删除，无法撤销。")
                } else {
                    val older = inventory.previous[current.spec.id]
                    val retention = if (older == null) "只保留当前版本供回退。"
                        else "只保留当前版本供回退。更早的 v${older.spec.version} 及其设置和记录将被删除。"
                    SettingsRow("各版本的存储和设置相互独立", subtitle =
                        "新版从默认设置和空存储开始。$retention")
                }
                SettingsRow("授权不会沿用", subtitle =
                    "服务来源需重新选择，学校权限需重新授权。待收事件不会保留。" +
                        if (current.enabled) "" else "插件将保持停用。")
                SettingsRowDivider()
                SettingActionRow(
                    if (rollback) "确认回退" else "确认更新", onConfirm,
                    danger = rollback, trailingText = version,
                )
            }
        }
    }
}

@Composable
private fun VersionChanges(inventory: Inventory, current: Entry, target: Entry) {
    val rows = remember(inventory, current, target) { inventory.versionChanges(current, target) }
    rows.forEachIndexed { index, (title, details) ->
        if (index > 0) SettingsRowDivider()
        SettingsRow(title, subtitle = details)
    }
}

private fun permissionName(key: String) = when (key) {
    "local.storage" -> "私有存储 · $key"
    "local.events" -> "服务事件 · $key"
    "chaoxing.account.read" -> "学习通适配器 · 读取课程、作业与考试"
    "chaoxing.records.read" -> "学习页面 · 读取学习记录"
    "school.query" -> "学校查询 · $key"
    "school.action" -> "模拟学校操作 · 逐次确认"
    else -> key
}

private fun Inventory.versionChanges(current: Entry, target: Entry) = buildList<Pair<String, String>> {
    val from = current.spec
    val to = target.spec
    fun row(title: String, lines: List<String>) {
        if (lines.isNotEmpty()) add(title to lines.joinToString("\n"))
    }
    fun <T> compare(label: String, before: List<T>, after: List<T>, describe: (T) -> String) {
        row("新增$label", (after - before).map(describe))
        row("移除$label", (before - after).map(describe))
    }
    row("来源模式变化", (from.sourceModes.keys + to.sourceModes.keys).mapNotNull { key ->
        if (from.sourceModes[key] == to.sourceModes[key]) null else when (to.sourceModes[key]) {
            "multiple" -> "$key · 多选，需试读"
            "single" -> "$key · 单选，需试读"
            else -> "$key · 不再要求试读"
        }
    })
    compare("权限", from.permissions, to.permissions, ::permissionName)
    compare("学校请求", from.requests, to.requests) { "${it.title()}\n${it.description()}" }
    row("插件依赖变化", (from.dependencies.keys + to.dependencies.keys).mapNotNull { id ->
        val old = from.dependencies[id]
        val new = to.dependencies[id]
        when {
            old == new -> null
            old == null -> "新增 $id · 最低版本 $new"
            new == null -> "移除 $id · 最低版本 $old"
            else -> "$id · 最低版本 $old → $new"
        }
    })
    // page@1 declares exactly one input for each required capability. Labels do not grant access.
    row("新增服务来源", (to.requires - from.requires).map { "${to.inputs.getValue(it)} · $it" })
    row("移除服务来源", (from.requires - to.requires).map { "${from.inputs.getValue(it)} · $it" })
    compare("提供的能力", from.provides, to.provides) { it }
    if (isEmpty()) add("权限和依赖无变化" to "学校请求、服务来源及提供的能力均未变化。")

    // Replacing a provider clears its bindings. Removing it from the graph entirely would
    // incorrectly flag plugins whose version requirements are still satisfied.
    val projected = entries.map { if (it == current) target.copy(enabled = current.enabled) else it }
    val consumers = entries.filter { owner ->
        owner != current && config(owner).bindings.values.any { group -> group.any { it.matches(current) } }
    }
    val configs = projected.associate { owner ->
        val saved = config(owner)
        owner.digest to if (owner.spec.id == to.id) saved.copy(bindings = emptyMap()) else saved.without(current.digest)
    }
    val after = Inventory(projected, emptyList(), configs).resolution
    if (current.enabled) row("目标版本缺少依赖", after.getValue(to.id).issues)
    val blocked = entries.filter { owner ->
        owner != current && resolution.getValue(owner.spec.id).ready && !after.getValue(owner.spec.id).ready
    }
    fun identify(owner: Entry) = "${owner.spec.name} · ${owner.spec.id}"
    row("需重新选择来源的插件", consumers.map(::identify))
    row("将缺少依赖的插件", blocked.map(::identify))
}
