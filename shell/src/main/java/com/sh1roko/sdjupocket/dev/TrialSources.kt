package com.sh1roko.sdjupocket.dev

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.sh1roko.sdjupocket.ui.component.*

@Composable
internal fun TrialSources(owner: Entry, capability: String, state: ShellState, model: ShellModel) {
    val inventory = requireNotNull(state.inventory)
    val multiple = owner.spec.sourceModes[capability] == "multiple"
    val choices = inventory.config(owner).bindings[capability].orEmpty()
    var removing by remember(owner.digest, capability, inventory.revision) { mutableStateOf<SourceRef?>(null) }
    val title = owner.spec.inputs.getValue(capability)
    val options = inventory.entries.filter { it != owner && capability in it.spec.provides }
    val examples = state.examples.filter {
        it.entry.isService && capability in it.entry.spec.provides && it.entry.spec.id !in inventory.byId
    }
    val destination = SettingsPage.Plugin(owner.spec.id)
    SettingsSection("${owner.spec.name} · $title") {
        val note = if (multiple) "最多选择 $SOURCE_LIMIT 个，顺序由你决定。服务根据偏好处理返回的数据。"
            else "每次使用一个来源。试读通过后，再决定是否授权。"
        SettingsRow(if (choices.isEmpty()) "尚未选择" else "已选来源", subtitle = note)
        choices.forEachIndexed { index, ref ->
            val item = inventory.byId[ref.id]?.takeIf(ref::matches)
            val active = item != null && inventory.sample(owner, capability, item) != null &&
                inventory.sourceGap(item) == null && inventory.pendingSchoolPlugin(item) == null
            SettingsRowDivider()
            val label = item?.spec?.name ?: ref.id
            SettingsRow(if (multiple) "${index + 1} · $label" else label,
                subtitle = if (active) "已授权 · ${ref.id}" else "来源不可用，已保留选择。请检查下方设置。")
            if (item != null && owner.canSendActionsTo(item)) {
                SettingSwitchRow("允许本地编辑", ref.actions, {
                    model.allowActions(state, owner, capability, item, it)
                }, subtitle = "点击或提交表单时，页面可以请求此来源修改本地数据。")
            }
            if (index > 0) SettingActionRow("将「$label」置顶", {
                model.reviseSources(state, owner, capability, listOf(ref) + (choices - ref))
            })
            val successor = choices.getOrNull(1)?.takeIf { index == 0 }
            if (successor != null && removing == ref) {
                val next = inventory.byId[successor.id]?.spec?.name ?: successor.id
                SettingsRow("撤销后将改用「$next」作为首选来源", subtitle = successor.id)
                SettingActionRow("确认撤销并切换", {
                    model.reviseSources(state, owner, capability, choices - ref)
                }, danger = true)
                SettingActionRow("取消", { removing = null })
            } else {
                SettingActionRow("撤销「$label」授权", {
                    if (successor != null) removing = ref
                    else model.reviseSources(state, owner, capability, choices - ref)
                }, danger = true)
            }
        }
        if (owner.spec.settings.isNotEmpty() && destination !in state.pages) {
            SettingsRowDivider()
            SettingNavRow("服务设置", subtitle = owner.spec.name) { model.settings(destination) }
        }
    }
    if (options.isEmpty() && examples.isEmpty()) SettingsSection("暂无可用来源") {
        SettingsRow("请从插件管理导入提供 $capability 的插件。")
    }
    for (provider in options.sortedBy { item -> choices.none { it.matches(item) } }) key(provider.digest) {
        val linked = choices.any { it.matches(provider) }
        val bundled = state.examples.any { it.entry.digest == provider.digest }
        val sample = inventory.sample(owner, capability, provider)
        val gap = inventory.sourceGap(provider)
        val school = inventory.pendingSchoolPlugin(provider)
        val settings = SettingsPage.Plugin(provider.spec.id)
        val source = if (bundled) "内置示例" else "本地插件"
        SettingsSection("$source · ${provider.spec.id} · ${provider.digest.take(8)}") {
            SettingsRow(provider.spec.name, subtitle = provider.spec.samples[capability])
            SettingsRowDivider()
            val input = gap?.let { SettingsPage.Service(it.owner.spec.id, it.capability) }
            when {
                !owner.enabled -> SettingsRow("请先启用${owner.spec.name}")
                inventory.config(provider).damaged -> SettingsRow("设置已损坏，请先重置提供者设置")
                !provider.enabled -> SettingActionRow("启用此来源", {
                    if (!state.busy && model.ui.value === state) model.toggleSource(provider)
                })
                !provider.isService -> SettingsRow("此来源仅提供静态示例")
                school != null -> SchoolSetupRow(school, state, model, inventory.schoolStatus(school))
                gap != null && input != null && input !in state.pages -> {
                    SettingNavRow("配置${gap.owner.spec.inputs.getValue(gap.capability)}",
                        subtitle = "请先为「${gap.owner.spec.name}」选择来源") { model.settings(input) }
                }
                sample == null || gap != null -> SettingsRow("依赖未满足或存在循环")
                else -> {
                    val readers = inventory.schoolParticipants(provider)
                    if (readers.any { academicRead in it.spec.requests } && state.pages.none { it is SettingsPage.Account }) {
                        SettingNavRow("学校账号", subtitle = "首次使用或登录过期时，请先「连接考试与成绩」") {
                            model.settings(SettingsPage.Account())
                        }
                        SettingsRowDivider()
                    }
                    val detail = if (readers.isEmpty()) "本次只读，不保存选择"
                        else if (readers.any { it.campusReader })
                            "将向「${owner.spec.name}」提供本次真实教务查询的结果"
                        else "将向「${owner.spec.name}」提供本次模拟学校查询的结果"
                    val action = if (linked) "重新试读" else "试读"
                    SettingNavRow("$action${provider.spec.name}", subtitle = detail) {
                        model.trial(state, SourceTrial(owner, capability, provider, inventory.revision))
                    }
                }
            }
            for ((key, label) in provider.spec.inputs) {
                val nested = SettingsPage.Service(provider.spec.id, key)
                if (nested != input && nested !in state.pages) {
                    SettingsRowDivider()
                    SettingNavRow("管理$label", subtitle = provider.spec.name) { model.settings(nested) }
                }
            }
            if (inventory.configurable(provider) && settings !in state.pages) {
                SettingsRowDivider()
                SettingNavRow("提供者设置", subtitle = provider.spec.name) { model.settings(settings) }
            }
        }
    }
    if (examples.isNotEmpty()) SettingsSection("可安装的内置来源") {
        examples.forEachIndexed { index, example ->
            val item = example.entry
            if (index != 0) SettingsRowDivider()
            SettingNavRow("安装${item.spec.name}", subtitle = item.spec.samples[capability]) {
                model.installSource(example, state)
            }
        }
    }
    Hint("试读会运行插件，由「${owner.spec.name}」检查候选数据并生成摘要。请只授权信任的插件。\n$capability")
}

@Composable
internal fun SourceTrialDialog(trial: SourceTrial, state: ShellState, model: ShellModel) {
    val (owner, key, provider) = trial
    val receipt = state.receipt
    val current = requireNotNull(state.inventory).config(owner).bindings[key].orEmpty()
    val linked = current.any { it.matches(provider) }
    var actions by remember(trial) { mutableStateOf(false) }
    val dismiss = { if (model.ui.value.trial === trial) model.stopComputation() }
    Dialog(onDismissRequest = dismiss) {
        AppCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(vertical = 6.dp)) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                SettingsRow("试读 · ${provider.spec.name}", subtitle = "${provider.spec.id} · ${provider.digest.take(10)}")
                SettingsRowDivider()
                when {
                    state.running -> SettingsRow("正在试读…", subtitle = "等待插件检查返回的数据")
                    receipt == null -> SettingsRow("未能使用此来源", subtitle = state.error)
                    linked -> SettingsRow("「${owner.spec.name}」返回的摘要", subtitle = receipt.summary)
                    else -> {
                        SettingsRow("「${owner.spec.name}」返回的摘要", subtitle = receipt.summary)
                        SettingsRowDivider()
                        val campus = requireNotNull(state.inventory).schoolParticipants(provider)
                            .any { it.campusReader }
                        SettingsRow("允许后续调用？", subtitle =
                            "「${owner.spec.name}」将与此来源交换请求和结果，可随时撤销授权。" +
                                if (campus) "已获准调用它的插件也可能收到真实教务数据。" else "")
                        if (owner.canSendActionsTo(provider)) {
                            SettingSwitchRow("允许本地编辑", actions, { actions = it },
                                subtitle = "开启后，页面可在点击按钮或提交表单时请求修改来源的本地数据。")
                        }
                        if (current.isNotEmpty() && current.size < SOURCE_LIMIT && owner.spec.sourceModes[key] == "multiple") {
                            if (requireNotNull(state.inventory).conflictingSchoolSources(owner, key, provider)) {
                                SettingsRow("真实教务与示例课表学期不同，请替换原来源")
                            } else {
                                SettingActionRow("授权并追加", { model.acceptTrial(state, receipt, true, actions) })
                            }
                        }
                        val title = if (current.isEmpty()) "授权并选用" else "替换已选来源"
                        SettingActionRow(title, { model.acceptTrial(state, receipt, false, actions) })
                    }
                }
                SettingActionRow(if (linked && !state.running) "关闭" else "取消", dismiss)
            }
        }
    }
}
