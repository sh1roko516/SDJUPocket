package com.sh1roko.sdjupocket.extensions

import android.content.Context
import com.sh1roko.sdjupocket.extensions.catalog.CatalogEntry
import com.sh1roko.sdjupocket.extensions.catalog.CatalogSnapshot
import com.sh1roko.sdjupocket.extensions.catalog.CatalogVerifier
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal typealias PluginCommit = (() -> Unit) -> Unit

internal data class InstalledPlugin(
    val pkg: PluginPackage,
    val enabled: Boolean,
    val grants: Set<String>,
    val canRollback: Boolean,
    val channel: String? = null,
    val blocked: Boolean = false,
    val settingsIssuer: String? = null,
) {
    val settingsOrigin = SettingsOrigin(pkg.source, pkg.sha256, settingsIssuer ?: "file:${pkg.sha256}")
    val ready get() = grants == pkg.permissions
}

internal data class PluginState(
    val plugins: List<InstalledPlugin> = emptyList(),
    val paused: Boolean = false,
    val quarantined: Set<String> = emptySet(),
    val revision: Long = 0,
    val catalog: CatalogSnapshot? = null,
    val catalogDamaged: Boolean = false,
    val catalogImportedAtMillis: Long? = null,
    val channel: String = "stable",
    private val skipped: Set<String> = emptySet(),
) {
    fun isSkipped(entry: CatalogEntry) = entry.skipKey in skipped

    /** Check again on delivery, passing the revision captured before the request. */
    fun allows(pkg: PluginPackage, permission: String, expectedRevision: Long = revision): Boolean {
        if (paused || revision != expectedRevision || pkg.id in quarantined || permission !in pkg.permissions) return false
        return plugins.any {
            !it.blocked && it.enabled && it.ready && it.pkg.id == pkg.id && it.pkg.sha256 == pkg.sha256 &&
                permission in it.grants
        }
    }
}

internal sealed interface PluginChange {
    /** A local replacement must be confirmed against the exact package shown to the user. */
    data class Install(val bytes: ByteArray, val replaceDigest: String? = null) : PluginChange
    data class ImportCatalog(val bytes: ByteArray, val fingerprint: String, val sequence: Int) : PluginChange
    data class InstallFromCatalog(
        val bytes: ByteArray, val entry: CatalogEntry, val replaceDigest: String? = null,
    ) : PluginChange
    data class SkipVersion(val entry: CatalogEntry, val skip: Boolean) : PluginChange
    data object ForgetCatalog : PluginChange
    data class SelectChannel(val channel: String) : PluginChange
    data class Enable(val id: String, val enabled: Boolean) : PluginChange
    data class Grant(val id: String, val permission: String, val grant: Boolean) : PluginChange
    data class Rollback(val id: String) : PluginChange
    data class Remove(val id: String) : PluginChange
    data class Pause(val paused: Boolean) : PluginChange
}

/** A single application-scoped writer. Call on IO under the host's account-generation check. */
internal class PluginStore(
    private val root: File,
    private val quotaBytes: Long = 24L * 1024 * 1024,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    private val sessions = mutableMapOf<String, Session>()

    private fun session(owner: String): Session {
        require(owner.isNotBlank()) { "请先登录再管理插件" }
        val key = MessageDigest.getInstance("SHA-256").digest(owner.toByteArray()).toHexString()
        return sessions.getOrPut(key) { Session(PluginFiles(File(root, key), quotaBytes), nowMillis) }
    }

    @Synchronized
    fun observe(owner: String): StateFlow<PluginState> = withStorage {
        session(owner).apply { recheck() }.flow.asStateFlow()
    }

    @Synchronized
    fun change(
        owner: String, expected: PluginState, change: PluginChange, publish: PluginCommit = { it() },
    ) = withStorage {
        val session = session(owner)
        require(session.flow.value === expected) { "插件状态已变化，请重新确认" }
        session.recheck()
        require(session.flow.value === expected) { "目录记录损坏，已隔离相关插件" }
        try {
            session.applyChange(change, publish)
        } catch (failure: Exception) {
            session.recheck()
            throw failure
        }
    }

    private inline fun <T> withStorage(block: () -> T): T = try {
        block()
    } catch (_: IOException) {
        throw IllegalArgumentException("插件文件读写失败，请检查可用空间后重试")
    } catch (_: SecurityException) {
        throw IllegalArgumentException("无法访问插件文件，请稍后重试")
    }

    private class Session(private val files: PluginFiles, private val nowMillis: () -> Long) {
        // A null record reserves the ID of a damaged or unsupported installation until removal.
        private val records = files.load()
        private var catalog = if (files.hasCatalog) files.loadCatalog() else null
        private var damaged = catalog == null && (files.hasCatalog || records.values.any { it?.origin != null })
        val flow = MutableStateFlow(snapshot(files.paused))

        private fun snapshot(paused: Boolean) = PluginState(
            plugins = records.values.filterNotNull().map { it.installed(catalog?.index) },
            paused = paused,
            quarantined = records.filterValues { it == null }.keys,
            revision = revisions.incrementAndGet(),
            catalog = catalog?.index,
            catalogDamaged = damaged,
            catalogImportedAtMillis = catalog?.importedAt,
            channel = catalog?.channel ?: "stable",
            skipped = catalog?.skipped.orEmpty(),
        )

        fun recheck() {
            if (damaged) return
            try {
                files.checkCatalog(catalog)
            } catch (_: IllegalArgumentException) {
                damaged = true
                catalog = null
                flow.value = snapshot(flow.value.paused)
            }
        }

        fun applyChange(change: PluginChange, publish: PluginCommit) {
            when (change) {
                is PluginChange.Install -> install(change.bytes, change.replaceDigest, null, publish)
                is PluginChange.InstallFromCatalog -> install(change.bytes, change.replaceDigest, change.entry, publish)
                is PluginChange.ImportCatalog -> importCatalog(change, publish)
                PluginChange.ForgetCatalog -> {
                    require(damaged || catalog != null) { "还没有绑定目录" }
                    require(records.values.all { it != null && it.origin == null }) {
                        "请先移除所有目录安装和已隔离的插件"
                    }
                    files.forgetCatalog(publish)
                    catalog = null
                    damaged = false
                }
                is PluginChange.SelectChannel -> {
                    require(change.channel == "stable" || change.channel == "preview") { "不支持此更新渠道" }
                    val current = currentCatalog()
                    if (current.channel == change.channel) return
                    saveCatalog(current.copy(channel = change.channel), publish)
                }
                is PluginChange.SkipVersion -> {
                    val current = currentCatalog()
                    val entry = change.entry
                    val old = record(entry.id)
                    require(old.origin != null && entry.channel == current.channel && entry in current.index.entries &&
                        entry.installable && PluginCodec.version(entry.version) > PluginCodec.version(old.pkg.version)) {
                        "仅可跳过当前渠道的可用更新"
                    }
                    if ((entry.skipKey in current.skipped) == change.skip) return
                    val skipped = if (change.skip) current.skipped + entry.skipKey else current.skipped - entry.skipKey
                    saveCatalog(current.copy(skipped = skipped), publish)
                }
                is PluginChange.Pause -> {
                    if (flow.value.paused == change.paused) return
                    files.setPaused(change.paused, publish)
                }
                is PluginChange.Remove -> {
                    require(change.id in records) { "插件已移除" }
                    files.remove(change.id, publish)
                    records.remove(change.id)
                }
                is PluginChange.Rollback -> {
                    val old = record(change.id)
                    val previous = files.previous(old)
                    checkAllowed(previous, old.previousOrigin)
                    val anchor = old.settingsAnchor?.takeUnless { it == previous.sha256 }
                    save(PluginRecord(previous, origin = old.previousOrigin, settingsAnchor = anchor), publish)
                }
                is PluginChange.Enable -> {
                    val old = record(change.id)
                    if (change.enabled) checkAllowed(old.pkg, old.origin)
                    require(!change.enabled || old.grants == old.pkg.permissions) {
                        "请先授予插件需要的权限"
                    }
                    val grants = if (change.enabled) old.grants else emptySet()
                    if (!save(old.copy(enabled = change.enabled, grants = grants), publish)) return
                }
                is PluginChange.Grant -> {
                    val old = record(change.id)
                    if (change.grant) checkAllowed(old.pkg, old.origin)
                    require(change.permission in old.pkg.permissions) { "插件未声明此权限" }
                    val grants = if (change.grant) old.grants + change.permission else old.grants - change.permission
                    if (!save(old.copy(grants = grants, enabled = change.grant && old.enabled), publish)) return
                }
            }
            flow.value = snapshot(if (change is PluginChange.Pause) change.paused else flow.value.paused)
        }

        private fun record(id: String) = requireNotNull(records[id]) { "插件不存在或已隔离，请先移除后重新安装" }

        private fun currentCatalog() = requireNotNull(catalog) { "签名目录不可用，请检查目录记录" }

        private fun checkAllowed(pkg: PluginPackage, origin: CatalogOrigin?) {
            if (origin == null) return
            val current = currentCatalog()
            files.checkCatalog(current)
            require(!origin.blocks(current.index, pkg)) { "该版本已撤回或来源无法确认，请安装安全版本" }
        }

        private fun importCatalog(change: PluginChange.ImportCatalog, publish: PluginCommit) {
            require(!damaged) { "原目录记录损坏，无法确认来源和历史撤回" }
            require(change.bytes.size <= CatalogVerifier.MAX_INDEX_BYTES) { "目录超过 256 KiB" }
            val bytes = change.bytes.copyOf()
            val old = catalog
            val now = nowMillis()
            val index = CatalogVerifier.verify(bytes, old?.index, now)
            for (record in records.values.filterNotNull()) {
                if (record.origin == null) continue
                for (pkg in listOfNotNull(record.pkg, record.previousPackage)) {
                    index.requireSameRelease(pkg.id, pkg.version, pkg.sha256)
                }
            }
            require(change.fingerprint == index.fingerprint && change.sequence == index.sequence) {
                "目录签名身份或序号已变化，请重新确认"
            }
            val skipped = old?.skipped.orEmpty().intersect(index.entries.map { it.skipKey }.toSet())
            val next = CatalogRecord(index, bytes, now, old?.channel ?: "stable", skipped)
            saveCatalog(next, whileFresh(index, publish))
        }

        private fun saveCatalog(next: CatalogRecord, publish: PluginCommit) {
            files.saveCatalog(catalog, next, publish)
            catalog = next
        }

        /** Check expiry inside the account-generation guard, after staging and fsync. */
        private fun whileFresh(index: CatalogSnapshot, publish: PluginCommit): PluginCommit = { commit ->
            publish {
                require(index.isFresh(nowMillis())) { "目录已失效，请先导入最新目录" }
                commit()
            }
        }

        private fun install(input: ByteArray, replaceDigest: String?, entry: CatalogEntry?, publish: PluginCommit) {
            require(input.size <= PluginCodec.MAX_ARCHIVE_BYTES) { "插件包超过大小限制" }
            val bytes = input.copyOf()
            val index = entry?.let {
                val current = currentCatalog()
                require(current.channel == it.channel) { "请先切换到所选渠道" }
                files.checkCatalog(current)
                current.index
            }
            val pkg = if (index == null) PluginCodec.parse(bytes) else {
                CatalogVerifier.verifyPackage(index, requireNotNull(entry), bytes, nowMillis())
            }
            val origin = index?.let { CatalogOrigin(requireNotNull(entry).channel, it.sequence, it.fingerprint) }
            val old = if (pkg.id in records) record(pkg.id) else null
            require(old?.pkg?.sha256 == replaceDigest) { "请核对当前插件后确认重新安装" }
            if (old == null) {
                require(records.size < MAX_PLUGINS) { "当前账号最多安装 16 个插件" }
            } else {
                require((old.origin == null) == (origin == null)) { "手动安装与签名目录安装不能互相覆盖" }
                require(old.pkg.source == pkg.source) { "来源标识不同，无法覆盖安装" }
                require(PluginCodec.version(pkg.version) > PluginCodec.version(old.pkg.version)) {
                    "请选择更高版本的插件包"
                }
            }
            // An author's source label never carries trust or permissions across a replacement.
            val anchor = if (old == null || origin != null) null else old.settingsAnchor
                ?: old.pkg.sha256.takeIf { old.pkg.cards.any { it.settings != null } }
            val next = PluginRecord(
                pkg, previousDigest = old?.pkg?.sha256, origin = origin, settingsAnchor = anchor,
                previousOrigin = old?.origin, previousPackage = old?.pkg,
            )
            save(next, if (index == null) publish else whileFresh(index, publish), bytes)
        }

        private fun save(next: PluginRecord, publish: PluginCommit, bytes: ByteArray? = null): Boolean {
            val id = next.pkg.id
            val old = records[id]
            if (old == next) return false
            files.save(old, next, bytes, publish)
            records[id] = next
            return true
        }
    }

    companion object {
        private const val MAX_PLUGINS = 16
        // These are in-process request generations. No request survives process death.
        private val revisions = AtomicLong()

        fun create(context: Context) = PluginStore(File(context.noBackupFilesDir, "plugins-v1"))
    }
}
