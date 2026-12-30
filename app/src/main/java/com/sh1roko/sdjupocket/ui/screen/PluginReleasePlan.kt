package com.sh1roko.sdjupocket.ui.screen

import com.sh1roko.sdjupocket.extensions.CatalogKind
import com.sh1roko.sdjupocket.extensions.InstalledPlugin
import com.sh1roko.sdjupocket.extensions.PluginCapability
import com.sh1roko.sdjupocket.extensions.PluginCodec
import com.sh1roko.sdjupocket.extensions.PluginState
import com.sh1roko.sdjupocket.extensions.catalog.CatalogEntry
import com.sh1roko.sdjupocket.extensions.catalog.CatalogSnapshot

internal fun CatalogEntry.incompatibility(): String {
    if (apiMin > PluginCodec.API) return "需要 API $apiMin，当前应用支持 API 1 至 ${PluginCodec.API}。请更新口袋电机。"
    for (permission in permissions) {
        val capability = PluginCapability.forPermission(permission)
            ?: return "应用暂不支持此权限（$permission）。"
        if (apiMin < capability.minApi) {
            return "${permissionName(permission)}需要 API ${capability.minApi}，包声明的最低版本为 $apiMin。请联系发布者。"
        }
    }
    return "请核对应用和扩展版本。"
}

internal class Listing(val entry: CatalogEntry, val kind: CatalogKind, state: PluginState) {
    val installed = state.plugins.find { it.pkg.id == entry.id }
    val switchFrom = installed?.installKind?.takeIf { kind.canSwitchFrom(it) }
    private val channels = state.directory(kind).catalog?.entries.orEmpty().filter { it.id == entry.id }
    val minimum = channels.maxByOrNull { PluginCodec.version(it.minSafeVersion) }?.minSafeVersion ?: entry.minSafeVersion
    val withdrawn = channels.flatMap { it.revokedVersions }.distinct().sortedBy(PluginCodec::version)
    val restriction = when {
        entry.status == "revoked" -> "安全撤回" to entry.reason
        entry.status == "delisted" -> "普通下架" to "停止分发，已安装的安全版本可继续使用。\n${entry.reason}"
        !entry.compatible -> "不兼容" to entry.incompatibility()
        entry.id in state.quarantined -> "已隔离" to "请先检查并移除标识相同的损坏记录。"
        switchFrom != null && state.directory(switchFrom).catalogDamaged ->
            "目录损坏" to "请先移除原来源下已隔离的插件，并核对原目录绑定。"
        installed == null || switchFrom != null -> null
        installed.installKind == null -> "本地安装" to "目录版本不能覆盖本地安装的插件。"
        installed.installKind != kind || installed.pkg.source != entry.source ->
            "来源冲突" to "安装来源不同，无法覆盖已安装的版本。"
        installed.blocked && installed.pkg.version == entry.version -> "已隔离" to "请在详情中检查隔离原因和恢复方式。"
        installed.pkg.version == entry.version -> "已安装" to "此版本已安装。"
        PluginCodec.version(installed.pkg.version) > PluginCodec.version(entry.version) ->
            "本机版本较新" to "不能降级安装，请在${kind.itemName}详情中查看回滚选项。"
        else -> null
    }
    val upgrade = installed != null && restriction == null && switchFrom == null
    val skipped = upgrade && installed?.blocked != true && state.directory(kind).isSkipped(entry)
    val label = when {
        restriction != null -> restriction.first
        switchFrom != null -> "可换源"
        skipped -> "已跳过"
        upgrade -> "可升级"
        else -> "未安装"
    }
}

internal fun PluginState.listings(kind: CatalogKind): List<Listing> {
    val directory = directory(kind)
    return directory.catalog?.entries.orEmpty().filter { it.channel == directory.channel }
        .map { Listing(it, kind, this) }
}

internal fun PluginState.listingFor(plugin: InstalledPlugin): Listing? {
    val kind = plugin.installKind ?: return null
    val directory = directory(kind)
    if (directory.catalogDamaged) return null
    val entry = directory.catalog?.entries?.find { it.channel == directory.channel && it.id == plugin.pkg.id }
    return entry?.let { Listing(it, kind, this) }
}

/** Callers also check freshness using the shared screen clock. */
internal fun PluginState.updateFor(plugin: InstalledPlugin): CatalogEntry? =
    listingFor(plugin)?.takeIf { it.upgrade && !it.skipped }?.entry

/** Compare release metadata, never randomized signature bytes or a renewal timestamp. */
internal data class ReleaseDelta(val before: CatalogEntry?, val after: CatalogEntry) {
    val changes = buildList {
        if (before == null) add("新增")
        else if (before.version != after.version) add("${before.version} → ${after.version}")
        if (before?.status != after.status) when (after.status) {
            "delisted" -> add("普通下架")
            "revoked" -> add("安全撤回")
            else -> if (before != null) add("重新上架")
        }
        if (before != null && before.minSafeVersion != after.minSafeVersion) {
            add("最低安全版本升至 ${after.minSafeVersion}")
        }
        val withdrawn = after.revokedVersions - before?.revokedVersions.orEmpty()
        if (withdrawn.isNotEmpty()) add("撤回版本 ${withdrawn.joinToString("、")}")
        if (before != null && before.permissions != after.permissions) add("权限变动")
        if (isEmpty()) add("发布信息调整")
    }
}

internal fun CatalogSnapshot.changesSince(previous: CatalogSnapshot?): List<ReleaseDelta> {
    val old = previous?.entries.orEmpty().associateBy { it.id to it.channel }
    return entries.mapNotNull { next ->
        val prior = old[next.id to next.channel]
        if (prior?.copy(signature = next.signature, updatedAtMillis = next.updatedAtMillis) == next) null
        else ReleaseDelta(prior, next)
    }
}

internal class ManagedVersion(val plugin: InstalledPlugin, val listing: Listing?, fresh: Boolean) {
    val update = listing?.takeIf { fresh && it.upgrade }
    val attention = plugin.blocked || update?.skipped == false
    val directoryStatus = listing?.takeIf { fresh && !it.upgrade }?.let {
        "目录 ${it.entry.version} · ${it.label}"
    }
    val priority = when {
        plugin.blocked -> 0
        update?.skipped == false -> 1
        update != null -> 2
        plugin.canRollback -> 3
        else -> 4
    }
}

/** A package only participates in its installation source and the selected release channel. */
internal fun PluginState.versions(kind: CatalogKind?, fresh: Boolean): List<ManagedVersion> =
    plugins.filter { it.installKind == kind }
        .map { ManagedVersion(it, listingFor(it), fresh) }
        .sortedBy { it.priority }

internal fun CatalogSnapshot.withdrawalNotice(id: String, version: String): String? {
    val rows = entries.filter { it.id == id }
    val raised = rows.maxByOrNull { PluginCodec.version(it.minSafeVersion) } ?: return null
    if (PluginCodec.version(version) < PluginCodec.version(raised.minSafeVersion)) {
        return "低于最低安全版本 ${raised.minSafeVersion}（${channelName(raised.channel)}）。"
    }
    val entry = rows.find { version in it.revokedVersions } ?: return null
    val reason = entry.reason.takeIf { entry.version == version && entry.status == "revoked" }
    return "${channelName(entry.channel)}已撤回 $version。" + reason.orEmpty()
}
