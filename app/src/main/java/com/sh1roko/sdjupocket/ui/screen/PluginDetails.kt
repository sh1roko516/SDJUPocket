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
import com.sh1roko.sdjupocket.extensions.CatalogKind
import com.sh1roko.sdjupocket.extensions.InstalledPlugin
import com.sh1roko.sdjupocket.extensions.PluginChange
import com.sh1roko.sdjupocket.extensions.PluginCodec
import com.sh1roko.sdjupocket.extensions.PluginPackage
import com.sh1roko.sdjupocket.extensions.PluginState
import com.sh1roko.sdjupocket.extensions.RollbackIssue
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

internal fun permissionName(permission: String) = when (permission) {
    PluginCodec.EXAMS_READ -> "读取考试安排"
    PluginCodec.EXAM_SUMMARY_READ -> "展示考试摘要"
    PluginCodec.COURSE_READ -> "读取下一节课"
    PluginCodec.WEEK_READ -> "读取本周课表"
    PluginCodec.ASSIGNMENTS_READ -> "读取待交作业摘要"
    else -> permission
}

private fun permissionNotice(permission: String) = when (permission) {
    PluginCodec.EXAM_SUMMARY_READ -> "由口袋电机显示最近一场或三场考试的名称、时间和待考总数，按卡片设置显示地点、类型及已公布的座位号。点击可打开考试安排。"
    PluginCodec.EXAMS_READ -> "读取当前账号下一场考试的名称和时间，用于展示倒计时，可打开口袋电机的考试安排。"
    PluginCodec.COURSE_READ -> "从当前账号的离线课表读取今天或明天尚未开始的下一节课，仅展示课程名和开始时间。"
    PluginCodec.WEEK_READ -> "从当前账号的离线课表读取校区本周一至周日的课程，包含已合并的本地课程。仅展示日期、时段、课名和地点，每天最多 16 次课。"
    PluginCodec.ASSIGNMENTS_READ -> "展示学习通待交总数、最近一项的标题、课程、截止时间和倒计时。显示卡片时，口袋电机可按学习页的登录设置联网同步。"
    else -> error("Unsupported permission")
}

private fun PluginPackage.accessNotice() = permissions.joinToString("\n", transform = ::permissionNotice)
    .ifEmpty { "不读取账号数据。" } + "扩展本身不能联网。"

private const val RESET_NOTICE = "更换版本后会停用并清除当前账号对它的授权。"

internal fun removePluginPrompt(id: String, itemName: String = "扩展") = PluginPrompt(
    "移除$itemName？",
    "将从当前账号移除 $id 并清除历史版本和授权。工作区保留卡片与快捷动作的位置。原始安装文件和教务数据会保留。",
    "移除", PluginChange.Remove(id),
)

@Composable
internal fun PluginRollback(plugin: InstalledPlugin, interactive: Boolean, request: (PluginPrompt) -> Unit) {
    val target = plugin.rollbackVersion
    if (plugin.canRollback && target != null) {
        val itemName = plugin.installKind?.itemName ?: "插件"
        val channel = plugin.rollbackChannel?.let { " · ${channelName(it)}" }.orEmpty()
        val notice = "仅可回滚一次。$RESET_NOTICE"
        SettingsRow("回滚至 $target$channel", subtitle = notice, trailing = {
            TopBarAction("回滚", enabled = interactive) {
                request(PluginPrompt(
                    "回滚$itemName？", "${plugin.pkg.id} · ${plugin.pkg.version} → $target$channel\n\n$notice",
                    "回滚", PluginChange.Rollback(plugin.pkg.id),
                ))
            }
        })
    } else {
        val reason = when (plugin.rollbackIssue) {
            RollbackIssue.ArchiveUnavailable -> "上一版文件丢失、损坏或不再兼容。"
            RollbackIssue.Withdrawn -> "上一版已撤回或低于最低安全版本。"
            RollbackIssue.Unverified -> "无法核实上一版的安装来源。"
            null -> return
        }
        SettingsRow("无法回滚", subtitle = reason)
    }
    SettingsRowDivider()
}

@Composable
internal fun PluginDetails(
    plugin: InstalledPlugin,
    state: PluginState,
    interactive: Boolean,
    overview: PluginOverview?,
    request: (PluginConfirmation) -> Unit,
    fresh: Boolean = false,
    onBrowse: ((CatalogKind) -> Unit)? = null,
) {
    val pkg = plugin.pkg
    val id = pkg.id
    val paused = state.paused
    val kind = plugin.installKind
    val itemName = kind?.itemName ?: "插件"
    val directory = kind?.let { state.directory(it) }
    val entry = directory?.catalog?.entries?.find { it.id == id && it.channel == plugin.channel }
    val missing = pkg.permissions - plugin.grants
    SettingsSection("${kind?.sourceTitle ?: "本地安装"} · 当前账号") {
        val verification = if (kind != null && directory?.catalog != null) kind.verificationLabel(directory.catalog.signed) else null
        SettingsRow(pkg.name, subtitle = listOfNotNull("$id · ${pkg.version}", verification).joinToString("\n"))
        when {
            plugin.blocked -> {
                val reason = when {
                    directory?.catalogDamaged == true -> "目录记录损坏，来源和历史撤回无法确认。"
                    directory?.catalog?.blocks(id, pkg.version) == true ->
                        directory.catalog.withdrawalNotice(id, pkg.version).orEmpty()
                    else -> "无法确认此版本的来源或目录记录。"
                }
                val recovery = when {
                    directory?.catalogDamaged == true -> "可在下方移除此$itemName。"
                    plugin.canRollback -> "请回滚到安全版本，或从目录选择更高的安全版本。"
                    else -> "没有可回滚的安全版本。请从目录升级到安全版本，或移除此$itemName。"
                }
                SettingsRow("已隔离 · 无法运行或读取数据", subtitle = "$reason$recovery")
            }
            entry?.status == "delisted" -> SettingsRow("普通下架 · 不影响当前版本使用", subtitle = entry.reason)
        }
        SettingsRowDivider()
        for (permission in pkg.permissions) {
            val name = permissionName(permission)
            val notice = permissionNotice(permission)
            SettingSwitchRow(
                title = "允许$name",
                subtitle = notice,
                checked = permission in plugin.grants,
                enabled = interactive && !plugin.blocked,
                onCheckedChange = { grant ->
                    val action = if (grant) "授权" else "撤销"
                    val message = when {
                        grant -> notice + "扩展本身不能联网。"
                        plugin.enabled -> "撤销后会同时停用此$itemName，隐藏它的卡片、页面和快捷动作。"
                        else -> "再次启用前需要重新授权。"
                    }
                    request(PluginPrompt(
                        if (grant) "允许$name？" else "撤销「$name」权限？",
                        "$id\n\n$message", action, PluginChange.Grant(id, permission, grant),
                    ))
                },
            )
            SettingsRowDivider()
        }
        SettingSwitchRow(
            title = "启用$itemName",
            subtitle = when {
                plugin.blocked -> "隔离期间无法启用或授予权限。"
                !plugin.ready -> "请先允许${missing.joinToString("、", transform = ::permissionName)}。"
                paused -> "全部扩展已暂停，恢复后将按此设置显示。"
                overview == null -> "安全启动期间不会显示扩展卡片或页面。"
                pkg.cards.isEmpty() -> "启用后可在表格导入页选择模板。停用不移除已经导入的记录。"
                plugin.enabled && pkg.pages.isNotEmpty() && PluginCodec.WEEK_READ in pkg.permissions ->
                    "页面已显示在「更多」底部。符合条件的本周课表页面还会出现在「工作区 → 底栏 → 课表」。"
                plugin.enabled && pkg.pages.isNotEmpty() -> "页面已显示在「更多」底部。"
                plugin.enabled && pkg.permissions.isNotEmpty() -> "停用时会同时撤销此${itemName}的所有权限。"
                pkg.pages.isNotEmpty() -> "启用后在「更多」显示页面，可在工作区添加快捷动作。"
                plugin.enabled -> "已启用，可在下方管理概览卡片。"
                else -> "启用后可添加概览卡片。"
            },
            checked = plugin.enabled,
            enabled = interactive && !plugin.blocked && (plugin.ready || plugin.enabled),
            onCheckedChange = { enable ->
                val action = if (enable) "启用" else "停用"
                val message = when {
                    !enable && pkg.permissions.isNotEmpty() -> "全部入口将隐藏，当前账号对此${itemName}的所有授权会同时撤销。"
                    !enable -> "全部入口将隐藏，安装包仍会保留。"
                    paused -> "全部扩展仍处于暂停状态，恢复后此${itemName}才会生效。"
                    pkg.cards.isEmpty() -> "将提供 ${pkg.tableMappings.size} 个表格模板，扩展无法访问文件内容。"
                    pkg.pages.isNotEmpty() -> "将在「更多」显示 ${pkg.pages.size} 个页面，并提供 ${pkg.cards.size} 张可选概览卡片。"
                    else -> "将为当前账号提供 ${pkg.cards.size} 张概览卡片。"
                }
                request(PluginPrompt("$action$itemName？", "$id\n\n$message", action, PluginChange.Enable(id, enable)))
            },
        )
    }
    if (paused) SettingsSection("全局状态") {
        PausePlugins(paused, interactive, request)
    }
    if (pkg.cards.isNotEmpty() && plugin.enabled && plugin.ready && !plugin.blocked && !paused) {
        if (overview != null) {
            PluginPlacements(overview, plugin, interactive, request)
        } else SettingsSection("安全启动") {
            SettingsRow("扩展展示已暂停", subtitle = "正常启动口袋电机后可在这里添加概览卡片。")
        }
    }
    SettingsSection("版本管理") {
        InstalledCatalogRelease(plugin, state, fresh, interactive, request, onBrowse)
        PluginRollback(plugin, interactive, request)
        SettingsRow("移除$itemName", subtitle = "清除当前账号的安装包、历史版本和授权。", trailing = {
            TopBarAction("移除", enabled = interactive) { request(removePluginPrompt(id, itemName)) }
        })
    }
    PluginManifest(pkg, previous = null, installed = true, channel = plugin.channel, kind = kind, signed = directory?.catalog?.signed)
    PluginCards(pkg, expandFirst = false, itemName = itemName)
}

@Composable
internal fun PluginInstallPreview(
    page: PluginPage.Preview,
    current: InstalledPlugin?,
    state: PluginState,
    fresh: Boolean,
    interactive: Boolean,
    onManage: () -> Unit,
    confirm: (title: String, message: String, action: String) -> Unit,
) {
    val pkg = page.pkg
    val entry = page.entry
    val kind = page.kind
    val itemName = kind?.itemName ?: "插件"
    val example = page.example != null
    val previous = current?.pkg
    val restoring = page.bundle != null && previous != null &&
        PluginCodec.version(previous.version) > PluginCodec.version(pkg.version)
    val blocked = page.blockedReason(current, pkg.id in state.quarantined, fresh)
    val from = page.switchFrom(current)
    val switching = from != null && kind != null
    val upgrade = previous != null
    val added = pkg.permissions - previous?.permissions.orEmpty()
    val removed = previous?.permissions.orEmpty() - pkg.permissions
    val action = when {
        switching -> "切换来源"
        restoring -> "恢复内置版"
        upgrade -> "升级"
        else -> "安装"
    }
    val notice = if (upgrade) buildString {
        if (added.isNotEmpty()) append("新增权限：${added.joinToString("、", transform = ::permissionName)}。")
        if (removed.isNotEmpty()) append("移除权限：${removed.joinToString("、", transform = ::permissionName)}。")
        if (switching) append("切换后插件将停用并清除授权，不沿用原来源的设置和回滚包。原目录仍保留。")
        else append(RESET_NOTICE)
        if (restoring) append("如需新版，请从官方目录重新安装。")
    } else if (page.bundle != null) {
        "没有官方目录时会一并保存内置目录。请在安装后单独授权并启用。"
    } else "安装后默认未启用，不会自动获得授权。"
    if (switching && blocked == null) {
        SettingsSection("切换影响 · ${previous?.version} → ${pkg.version}") {
            SettingsRow("当前 · ${state.sourceLabel(from)}", subtitle = state.sourceInfo(from))
            SettingsRowDivider()
            SettingsRow("改为 · ${state.sourceLabel(kind)}", subtitle = state.sourceInfo(kind))
            SettingsRowDivider()
            SettingsRow("请确认信任新来源", subtitle = notice)
        }
    } else if (upgrade && blocked == null) {
        SettingsSection(if (restoring) "恢复影响" else "升级影响") {
            val change = when {
                added.isNotEmpty() -> "新增数据访问"
                removed.isNotEmpty() -> "减少数据访问"
                else -> "权限没有新增"
            }
            SettingsRow(change, subtitle = "${notice}扩展本身不能联网或在后台运行。")
            SettingsRowDivider()
            val rollback = when {
                restoring -> "官方目录保持不变，恢复后无法直接回滚到当前版本。"
                current.blocked -> "当前版本已隔离，升级后无法回滚到此版本。"
                else -> "只能回滚到通过检查的上一版，回滚后需重新启用并按需授权。"
            }
            SettingsRow("配置与回滚", subtitle = "保留工作区的卡片和快捷动作位置。$rollback")
        }
    }
    if (example) {
        SettingsSection("内置示例 · 预览使用模拟数据") {
            SettingsRow(pkg.name, subtitle = "版本 ${pkg.version}")
            pkg.cards.forEach { PluginCardPreview(pkg, it) }
        }
    } else PluginManifest(pkg, previous, installed = false, channel = entry?.channel, kind = kind, signed = page.signed)
    if (entry != null && kind != null) {
        SettingsSection("${kind.sourceTitle} · ${entry.author}") {
            SettingsRow("变更说明", subtitle = entry.changes)
            SettingsRowDivider()
            SettingsRow("作者说明的数据用途", subtitle = entry.dataUse)
        }
    }
    if (!example && blocked == null) PluginCards(pkg, expandFirst = true, itemName = itemName)
    SettingsSection(if (example) "当前账号" else "安装检查") {
        if (blocked != null) {
            SettingsRow(if (current == null) "无法安装" else "已保留当前版本", subtitle = blocked)
            if (current != null) {
                Button(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    enabled = interactive, onClick = onManage,
                ) { Text("查看已安装版本") }
            }
        } else {
            if (example) {
                SettingsRow(if (pkg.permissions.isEmpty()) "无需数据授权" else "权限用途", subtitle = pkg.accessNotice())
                SettingsRowDivider()
                val usage = if (pkg.pages.isEmpty()) "可在插件详情中将卡片添加到概览。"
                    else "可添加概览卡片，还可在「更多」打开「${pkg.pages.joinToString("、") { pkg.pageTitle(it) }}」。"
                SettingsRow("启用后", subtitle = usage)
            } else SettingsRow(
                when {
                    switching -> "替换当前账号的插件来源"
                    restoring -> "恢复当前账号的内置版"
                    upgrade -> "更新当前账号的$itemName"
                    else -> "安装到当前账号"
                },
                subtitle = if (upgrade) "${notice}取消可保留现有版本。" else notice,
            )
            Button(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                enabled = interactive,
                onClick = {
                    val update = if (previous == null) pkg.version else "${previous.version} → ${pkg.version}"
                    val permission = pkg.accessNotice()
                    val origin = when {
                        example -> "内置示例 · 随口袋电机提供"
                        page.bundle != null -> "内置版 · 已验证官方签名"
                        switching -> "${state.sourceLabel(from)} → ${state.sourceLabel(kind)}\n" +
                            kind.verificationLabel(page.signed)
                        entry != null && kind != null -> "${kind.sourceTitle} · ${pkg.source} · ${channelName(entry.channel)}\n" +
                            kind.verificationLabel(page.signed)
                        else -> "手动安装 · 声明来源 ${pkg.source}，发布者身份未经验证。"
                    }
                    confirm(
                        when {
                            switching -> "切换插件来源？"
                            restoring -> "恢复「${pkg.name}」内置版？"
                            else -> "$action$itemName？"
                        },
                        "${pkg.id} · $update\n$origin\n\n$permission\n\n$notice",
                        action,
                    )
                },
            ) {
                Text(action)
            }
        }
    }
    if (example) SettingsSection("关于示例") { TechnicalInfo(pkg, includeId = true) }
}

@Composable
private fun PluginManifest(
    pkg: PluginPackage,
    previous: PluginPackage?,
    installed: Boolean,
    channel: String?,
    kind: CatalogKind?,
    signed: Boolean?,
) {
    SettingsSection("${kind?.itemName ?: "插件"}信息") {
        if (!installed) {
            val versions = if (previous == null) pkg.version else "${previous.version} → ${pkg.version}"
            SettingsRow(pkg.name, subtitle = "${pkg.id} · $versions")
            SettingsRowDivider()
        }
        if (channel == null || kind == null) {
            val source = if (installed) "本地安装包括内置示例和手动导入的文件。手动导入时请自行核验来源。"
                else "来源由插件作者填写，发布者身份未经验证。请仅安装可信文件。"
            SettingsRow("本地安装 · 声明来源 ${pkg.source}", subtitle = source)
        } else {
            SettingsRow(
                "${kind.sourceTitle} · ${channelName(channel)} · ${pkg.source}",
                subtitle = when {
                    signed == null -> "目录暂不可用，无法确认来源。"
                    !signed -> "文件摘要与未签名的目录一致，发布者身份未经验证。请自行核对安装包来源及权限。"
                    kind == CatalogKind.Official -> "已验证官方签名和文件摘要。所需权限由你逐项授予。"
                    else -> "已通过社区目录验证签名和文件摘要。作者信息由第三方提供。"
                },
            )
        }
        if (!installed || pkg.permissions.isEmpty()) {
            SettingsRowDivider()
            SettingsRow(
                "所需数据",
                subtitle = pkg.accessNotice(),
            )
        }
        SettingsRowDivider()
        TechnicalInfo(pkg)
    }
}

@Composable
private fun TechnicalInfo(pkg: PluginPackage, includeId: Boolean = false) {
    var showDetails by remember(pkg.sha256) { mutableStateOf(false) }
    SettingsRow(
        "技术信息", subtitle = "扩展 API 与文件校验值",
        onClick = { showDetails = !showDetails },
        trailing = { ExpandLabel(showDetails) },
    )
    SettingsReveal(showDetails) {
        SettingsRowDivider()
        if (includeId) {
            SettingsRow("扩展标识", subtitle = pkg.id)
            SettingsRowDivider()
        }
        SettingValueRow("宿主 API", if (pkg.apiMin == pkg.apiMax) "${pkg.apiMin}" else "${pkg.apiMin}–${pkg.apiMax}")
        SettingsRowDivider()
        SettingValueRow("联网与后台运行", "无")
        SettingsRowDivider()
        SelectionContainer { SettingsRow("文件 SHA-256", subtitle = pkg.sha256) }
    }
}

@Composable
internal fun ExpandLabel(open: Boolean) {
    Text(
        if (open) "收起" else "展开",
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.primary,
    )
}

@Composable
private fun PluginCards(pkg: PluginPackage, expandFirst: Boolean, itemName: String) {
    if (pkg.tableMappings.isNotEmpty()) SettingsSection("表格导入模板") { TableMappingInfo(pkg) }
    if (pkg.cards.isEmpty()) return
    if (pkg.pages.isNotEmpty()) {
        val titles = remember(pkg) { pkg.cards.associate { it.id to pkg.cardTitle(it) } }
        SettingsSection("${itemName}页面 · 启用后显示在「更多」") {
            pkg.pages.forEachIndexed { index, page ->
                if (index > 0) SettingsRowDivider()
                SettingsRow(pkg.pageTitle(page), subtitle = page.cardIds.joinToString(" → ") { titles.getValue(it) })
            }
        }
    }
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
                trailing = { ExpandLabel(open) },
            )
            SettingsReveal(open) { PluginCardPreview(pkg, card) }
        }
    }
}
