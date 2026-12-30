package com.sh1roko.sdjupocket.extensions

import android.content.Context
import com.sh1roko.sdjupocket.extensions.catalog.CatalogEntry
import com.sh1roko.sdjupocket.extensions.catalog.CatalogSnapshot
import com.sh1roko.sdjupocket.extensions.catalog.CatalogVerifier
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal typealias PluginCommit = (() -> Unit) -> Unit

internal enum class RollbackIssue { ArchiveUnavailable, Withdrawn, Unverified }

internal data class InstalledPlugin(
    val pkg: PluginPackage,
    val enabled: Boolean,
    val grants: Set<String>,
    val canRollback: Boolean,
    val channel: String? = null,
    val blocked: Boolean = false,
    val settingsIssuer: String? = null,
    val catalogKind: CatalogKind? = null,
    val rollbackVersion: String? = null,
    val rollbackChannel: String? = null,
    val rollbackIssue: RollbackIssue? = null,
) {
    // Older directory installs only recorded a channel. A package label never establishes official status.
    val installKind get() = catalogKind ?: channel?.let { CatalogKind.Community }
    val settingsOrigin = SettingsOrigin(pkg.source, pkg.sha256, settingsIssuer ?: "file:${pkg.sha256}")
    val ready get() = grants == pkg.permissions
}

internal data class PluginState(
    val plugins: List<InstalledPlugin> = emptyList(),
    val paused: Boolean = false,
    val quarantined: Set<String> = emptySet(),
    val revision: Long = 0,
    private val directories: Map<CatalogKind, PluginDirectory> = emptyMap(),
) {
    private val community get() = directory(CatalogKind.Community)
    fun directory(kind: CatalogKind) = directories[kind] ?: PluginDirectory()
    val communitySources = CatalogKind.communities.filter { kind ->
        directories[kind]?.run { catalog != null || catalogDamaged } == true
    }
    val availableSource = CatalogKind.communities.firstOrNull { it !in communitySources }

    // The original single-catalog API always refers to the community directory.
    val catalog get() = community.catalog
    val catalogDamaged get() = community.catalogDamaged
    val catalogImportedAtMillis get() = community.catalogImportedAtMillis
    val channel get() = community.channel
    fun isSkipped(entry: CatalogEntry) = community.isSkipped(entry)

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
    data class InstallBundled(val bundle: BundledOfficial, val replaceDigest: String? = null) : PluginChange
    data class ImportCatalog(
        val bytes: ByteArray, val fingerprint: String, val sequence: Int,
        val kind: CatalogKind = CatalogKind.Community,
        val indexUrl: String? = null,
        val reviewedHash: String = CatalogVerifier.digest(bytes),
    ) : PluginChange
    data class InstallFromCatalog(
        val bytes: ByteArray, val entry: CatalogEntry, val replaceDigest: String? = null,
        val kind: CatalogKind = CatalogKind.Community,
        val switchFrom: CatalogKind? = null,
    ) : PluginChange
    data class SkipVersion(
        val entry: CatalogEntry, val skip: Boolean, val kind: CatalogKind = CatalogKind.Community,
    ) : PluginChange
    data object ForgetCatalog : PluginChange
    data class ForgetDirectory(val kind: CatalogKind) : PluginChange
    data class SelectChannel(val channel: String, val kind: CatalogKind = CatalogKind.Community) : PluginChange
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
        require(owner.isNotBlank()) { "请先登录再管理扩展" }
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
        require(session.flow.value === expected) { "扩展状态已变化，请重新确认" }
        session.recheck()
        require(session.flow.value === expected) { "目录记录损坏，已隔离相关扩展" }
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
        throw IllegalArgumentException("扩展文件读写失败，请检查可用空间后重试")
    } catch (_: SecurityException) {
        throw IllegalArgumentException("无法访问扩展文件，请稍后重试")
    }

    private class Session(private val files: PluginFiles, private val nowMillis: () -> Long) {
        // A null record reserves the ID of a damaged or unsupported installation until removal.
        private val records = files.load()
        private val catalogs = CatalogKind.entries.associateWith { kind ->
            if (files.hasCatalog(kind)) files.loadCatalog(kind) else null
        }.toMutableMap()
        private val damaged = CatalogKind.entries.filterTo(mutableSetOf()) { kind ->
            catalogs[kind] == null && (files.hasCatalog(kind) || records.values.any { it?.origin?.kind == kind })
        }
        val flow = MutableStateFlow(snapshot(files.paused))

        private fun directory(kind: CatalogKind): PluginDirectory {
            val current = catalogs[kind]
            return PluginDirectory(
                catalog = current?.index,
                catalogDamaged = kind in damaged,
                catalogImportedAtMillis = current?.importedAt,
                channel = current?.channel ?: "stable",
                skipped = current?.skipped.orEmpty(),
                indexUrl = current?.indexUrl,
            )
        }

        private fun snapshot(paused: Boolean) = PluginState(
            plugins = records.values.filterNotNull().map { record ->
                record.installed(record.origin?.let { catalogs[it.kind] })
            },
            paused = paused,
            quarantined = records.filterValues { it == null }.keys,
            revision = revisions.incrementAndGet(),
            directories = CatalogKind.entries.filter { it in damaged || catalogs[it] != null }.associateWith(::directory),
        )

        fun recheck() {
            var changed = false
            for (kind in CatalogKind.entries) {
                if (kind in damaged) continue
                try {
                    files.checkCatalog(kind, catalogs[kind])
                } catch (_: IllegalArgumentException) {
                    damaged.add(kind)
                    catalogs[kind] = null
                    changed = true
                }
            }
            if (changed) flow.value = snapshot(flow.value.paused)
        }

        fun applyChange(change: PluginChange, publish: PluginCommit) {
            when (change) {
                is PluginChange.Install -> install(change.bytes, change.replaceDigest, null, publish)
                is PluginChange.InstallBundled -> installBundled(change, publish)
                is PluginChange.InstallFromCatalog -> install(change.bytes, change.replaceDigest, change, publish)
                is PluginChange.ImportCatalog -> importCatalog(change, publish)
                PluginChange.ForgetCatalog -> forget(CatalogKind.Community, publish)
                is PluginChange.ForgetDirectory -> forget(change.kind, publish)
                is PluginChange.SelectChannel -> {
                    require(change.channel == "stable" || change.channel == "preview") { "不支持此更新渠道" }
                    val current = currentCatalog(change.kind)
                    if (current.channel == change.channel) return
                    saveCatalog(change.kind, current.copy(channel = change.channel), publish)
                }
                is PluginChange.SkipVersion -> {
                    val current = currentCatalog(change.kind)
                    val entry = change.entry
                    val old = record(entry.id)
                    require(old.origin?.kind == change.kind && entry.channel == current.channel &&
                        entry in current.index.entries &&
                        entry.installable && PluginCodec.version(entry.version) > PluginCodec.version(old.pkg.version)) {
                        "仅可跳过当前渠道的可用更新"
                    }
                    require(!change.skip || !old.origin.blocks(current, old.pkg)) { "当前版本已隔离，不能隐藏恢复更新" }
                    if ((entry.skipKey in current.skipped) == change.skip) return
                    val skipped = if (change.skip) current.skipped + entry.skipKey else current.skipped - entry.skipKey
                    saveCatalog(change.kind, current.copy(skipped = skipped), whileFresh(current.index, publish))
                }
                is PluginChange.Pause -> {
                    if (flow.value.paused == change.paused) return
                    files.setPaused(change.paused, publish)
                }
                is PluginChange.Remove -> {
                    require(change.id in records) { "扩展已移除" }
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
                        "请先授予扩展需要的权限"
                    }
                    val grants = if (change.enabled) old.grants else emptySet()
                    if (!save(old.copy(enabled = change.enabled, grants = grants), publish)) return
                }
                is PluginChange.Grant -> {
                    val old = record(change.id)
                    if (change.grant) checkAllowed(old.pkg, old.origin)
                    require(change.permission in old.pkg.permissions) { "扩展未声明此权限" }
                    val grants = if (change.grant) old.grants + change.permission else old.grants - change.permission
                    if (!save(old.copy(grants = grants, enabled = change.grant && old.enabled), publish)) return
                }
            }
            flow.value = snapshot(if (change is PluginChange.Pause) change.paused else flow.value.paused)
        }

        private fun record(id: String) = requireNotNull(records[id]) { "扩展不存在或已隔离，请先移除后重新安装" }

        private fun forget(kind: CatalogKind, publish: PluginCommit) {
            require(kind.isCommunity) { "官方组件目录不能解除绑定" }
            require(kind in damaged || catalogs[kind] != null) { "还没有绑定社区目录" }
            require(records.values.all { it != null && it.origin?.kind != kind }) {
                "请先移除社区目录安装和已隔离的扩展"
            }
            files.forgetCommunityCatalog(kind, publish)
            catalogs[kind] = null
            damaged.remove(kind)
        }

        private fun currentCatalog(kind: CatalogKind) =
            requireNotNull(catalogs[kind]) { "扩展目录不可用，请检查目录记录" }

        private fun checkAllowed(pkg: PluginPackage, origin: CatalogOrigin?) {
            if (origin == null) return
            val current = currentCatalog(origin.kind)
            files.checkCatalog(origin.kind, current)
            require(!origin.blocks(current, pkg)) { "该版本已撤回或来源无法确认，请安装安全版本" }
        }

        private fun importCatalog(change: PluginChange.ImportCatalog, publish: PluginCommit) {
            val kind = change.kind
            require(kind !in damaged) { "原目录记录损坏，无法确认来源和历史撤回" }
            require(change.bytes.size <= CatalogVerifier.MAX_INDEX_BYTES) { "目录超过 256 KiB" }
            val bytes = change.bytes.copyOf()
            val old = catalogs[kind]
            val now = nowMillis()
            val index = CatalogVerifier.verify(bytes, old?.index, now, allowUnsigned = kind.isCommunity)
            checkCatalogKind(kind, index)
            val indexUrl = flow.value.directory(kind).checkIndexUrl(kind, index, change.indexUrl)
            flow.value.checkDirectoryBinding(kind, index, indexUrl)
            for (record in records.values.filterNotNull()) {
                if (record.origin?.kind != kind) continue
                for (pkg in listOfNotNull(record.pkg, record.previousPackage)) {
                    index.requireSameRelease(pkg.id, pkg.version, pkg.sha256)
                }
            }
            require(change.fingerprint == index.fingerprint && change.sequence == index.sequence &&
                change.reviewedHash == index.contentHash) {
                "目录身份、内容或序号已变化，请重新确认"
            }
            // A skipped update can become the only recovery after a withdrawal in either channel.
            val skipped = index.entries.filter { entry ->
                val record = records[entry.id]
                entry.installable && record?.origin?.kind == kind && !index.blocks(entry.id, record.pkg.version) &&
                    entry.skipKey in old?.skipped.orEmpty()
            }.mapTo(mutableSetOf()) { it.skipKey }
            val publisher = when {
                index.signed -> index.fingerprint
                old != null -> old.publisher
                else -> "unsigned-" + ByteArray(32).also(SecureRandom()::nextBytes).toHexString()
            }
            val next = CatalogRecord(index, bytes, now, old?.channel ?: "stable", skipped, indexUrl, publisher)
            saveCatalog(kind, next, whileFresh(index, publish))
        }

        private fun saveCatalog(kind: CatalogKind, next: CatalogRecord, publish: PluginCommit) {
            files.saveCatalog(kind, catalogs[kind], next, publish)
            catalogs[kind] = next
        }

        /** Check expiry inside the account-generation guard, after staging and fsync. */
        private fun whileFresh(index: CatalogSnapshot, publish: PluginCommit): PluginCommit = { commit ->
            publish {
                require(index.isFresh(nowMillis())) { "目录已失效，请先导入最新目录" }
                commit()
            }
        }

        /** A built-in copy is a separate, explicit choice, never an automatic recovery on network error. */
        private fun installBundled(change: PluginChange.InstallBundled, publish: PluginCommit) {
            val bundle = change.bundle
            val kind = CatalogKind.Official
            val pkg = bundle.pkg
            bundle.restriction(flow.value)?.let { throw IllegalArgumentException(it) }
            val old = records[pkg.id]
            require(old?.pkg?.sha256 == change.replaceDigest) { "请核对已安装版本后重试" }
            require(old != null || records.size < MAX_PLUGINS) { "当前账号最多安装 16 个扩展" }
            val current = catalogs[kind]
            files.checkCatalog(kind, current)
            val seed = if (current == null || current.index.sequence < bundle.index.sequence) {
                bundle.seed(nowMillis(), current)
            } else null
            val origin = CatalogOrigin(kind, bundle.entry.channel, bundle.index.sequence, bundle.index.fingerprint)
            require(!origin.blocks(seed ?: current, pkg)) { "内置版不可用，请检查官方目录" }
            // Explicitly restoring a lower version drops the newer rollback pointer and all grants.
            val previous = old?.takeIf { PluginCodec.version(it.pkg.version) < PluginCodec.version(pkg.version) }
            val next = PluginRecord(
                pkg, origin = origin, previousPackage = previous?.pkg,
                previousDigest = previous?.pkg?.sha256, previousOrigin = previous?.origin,
            )
            if (seed == null) {
                save(next, publish, bundle.bytes)
            } else {
                // Both pointers are staged before the account guard. If the second rename fails,
                // keep the verified catalog (including revocations), never a partially granted install.
                try {
                    files.saveCatalog(kind, current, seed, publish = { seedCommit ->
                        save(next, { installCommit ->
                            publish {
                                seedCommit()
                                catalogs[kind] = seed
                                installCommit()
                            }
                        }, bundle.bytes)
                    })
                } catch (failure: Exception) {
                    if (catalogs[kind] === seed) flow.value = snapshot(flow.value.paused)
                    throw failure
                }
            }
        }

        private fun install(
            input: ByteArray, replaceDigest: String?, request: PluginChange.InstallFromCatalog?, publish: PluginCommit,
        ) {
            require(input.size <= PluginCodec.MAX_ARCHIVE_BYTES) { "扩展包超过大小限制" }
            val bytes = input.copyOf()
            val directory = request?.let {
                val current = currentCatalog(it.kind)
                require(current.channel == it.entry.channel) { "请先切换到所选渠道" }
                files.checkCatalog(it.kind, current)
                current
            }
            val index = directory?.index
            val pkg = if (index == null) PluginCodec.parse(bytes) else {
                CatalogVerifier.verifyPackage(index, requireNotNull(request).entry, bytes, nowMillis())
            }
            val origin = if (request == null || directory == null) null else {
                CatalogOrigin(request.kind, request.entry.channel, directory.index.sequence, directory.publisher)
            }
            val old = if (pkg.id in records) record(pkg.id) else null
            require(old?.pkg?.sha256 == replaceDigest) { "请核对当前扩展后确认重新安装" }
            val switchFrom = request?.switchFrom
            if (switchFrom != null) {
                require(request.kind.canSwitchFrom(switchFrom) && old?.origin?.kind == switchFrom) {
                    "已安装来源变化，无法切换，请重新预览"
                }
                require(switchFrom !in damaged) { "原目录记录损坏，不能直接切换来源" }
                files.checkCatalog(switchFrom, currentCatalog(switchFrom))
                // A source switch is a fresh installation. Publish just one new pointer so a
                // cancelled write preserves all of the original grants and recovery bytes.
                save(PluginRecord(pkg, origin = origin), whileFresh(requireNotNull(index), publish), bytes)
                return
            }
            if (old == null) {
                require(records.size < MAX_PLUGINS) { "当前账号最多安装 16 个扩展" }
            } else {
                require(old.origin?.kind == origin?.kind) { "手动安装、社区插件和官方组件不能互相覆盖" }
                require(old.pkg.source == pkg.source) { "来源标识不同，无法覆盖安装" }
                require(PluginCodec.version(pkg.version) > PluginCodec.version(old.pkg.version)) {
                    "请选择更高版本的扩展包"
                }
            }
            // An author's source label never carries trust or permissions across a replacement.
            val anchor = if (old == null || origin != null) null else old.settingsAnchor
                ?: old.pkg.sha256.takeIf {
                    // A host presentation may be selected without any plugin-owned settings.
                    old.pkg.cards.any { it.settings != null || it.root is PluginNode.ExamSummary } ||
                        (old.pkg.pages.isNotEmpty() && PluginCodec.WEEK_READ in old.pkg.permissions)
                }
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
