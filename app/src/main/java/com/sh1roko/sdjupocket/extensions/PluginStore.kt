package com.sh1roko.sdjupocket.extensions

import android.content.Context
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
    val granted: Boolean,
    val canRollback: Boolean,
)

internal data class PluginState(
    val plugins: List<InstalledPlugin> = emptyList(),
    val paused: Boolean = false,
    val quarantined: Set<String> = emptySet(),
    val revision: Long = 0,
) {
    /** Check again on delivery, passing the revision captured before the request. */
    fun allows(pkg: PluginPackage, permission: String, expectedRevision: Long = revision): Boolean {
        if (paused || revision != expectedRevision || permission != PluginCodec.EXAMS_READ) return false
        return plugins.any {
            it.enabled && it.granted && it.pkg.id == pkg.id && it.pkg.sha256 == pkg.sha256 &&
                permission in it.pkg.permissions
        }
    }
}

internal sealed interface PluginChange {
    /** A local replacement must be confirmed against the exact package shown to the user. */
    data class Install(val bytes: ByteArray, val replaceDigest: String? = null) : PluginChange
    data class Enable(val id: String, val enabled: Boolean) : PluginChange
    data class Grant(val id: String, val grant: Boolean) : PluginChange
    data class Rollback(val id: String) : PluginChange
    data class Remove(val id: String) : PluginChange
    data class Pause(val paused: Boolean) : PluginChange
}

/** A single application-scoped writer. Call on IO under the host's account-generation check. */
internal class PluginStore(
    private val root: File,
    private val quotaBytes: Long = 24L * 1024 * 1024,
) {
    private val sessions = mutableMapOf<String, Session>()

    private fun session(owner: String): Session {
        require(owner.isNotBlank()) { "请先登录再管理插件" }
        val key = MessageDigest.getInstance("SHA-256").digest(owner.toByteArray()).toHexString()
        return sessions.getOrPut(key) { Session(PluginFiles(File(root, key), quotaBytes)) }
    }

    @Synchronized
    fun observe(owner: String): StateFlow<PluginState> = withStorage {
        session(owner).flow.asStateFlow()
    }

    @Synchronized
    fun change(
        owner: String, expected: PluginState, change: PluginChange, publish: PluginCommit = { it() },
    ) = withStorage {
        val session = session(owner)
        require(session.flow.value === expected) { "插件状态已变化，请重新确认" }
        session.applyChange(change, publish)
    }

    private inline fun <T> withStorage(block: () -> T): T = try {
        block()
    } catch (_: IOException) {
        throw IllegalArgumentException("插件文件读写失败，请检查可用空间后重试")
    } catch (_: SecurityException) {
        throw IllegalArgumentException("无法访问插件文件，请稍后重试")
    }

    private class Session(private val files: PluginFiles) {
        // A null record reserves the ID of a damaged or unsupported installation until removal.
        private val records = files.load()
        val flow = MutableStateFlow(snapshot(files.paused))

        private fun snapshot(paused: Boolean) = PluginState(
            plugins = records.values.filterNotNull().map { it.installed },
            paused = paused,
            quarantined = records.filterValues { it == null }.keys,
            revision = revisions.incrementAndGet(),
        )

        fun applyChange(change: PluginChange, publish: PluginCommit) {
            when (change) {
                is PluginChange.Install -> install(change, publish)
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
                    save(PluginRecord(previous), publish)
                }
                is PluginChange.Enable -> {
                    val old = record(change.id)
                    require(!change.enabled || old.pkg.permissions.isEmpty() || old.granted) {
                        "请先授予插件需要的权限"
                    }
                    if (!save(old.copy(enabled = change.enabled, granted = change.enabled && old.granted), publish)) return
                }
                is PluginChange.Grant -> {
                    val old = record(change.id)
                    require(old.pkg.permissions == setOf(PluginCodec.EXAMS_READ)) { "插件未声明此权限" }
                    if (!save(old.copy(granted = change.grant, enabled = change.grant && old.enabled), publish)) return
                }
            }
            flow.value = snapshot(if (change is PluginChange.Pause) change.paused else flow.value.paused)
        }

        private fun record(id: String) = requireNotNull(records[id]) { "插件不存在或已隔离，请先移除后重新安装" }

        private fun install(change: PluginChange.Install, publish: PluginCommit) {
            require(change.bytes.size <= PluginCodec.MAX_ARCHIVE_BYTES) { "插件包超过大小限制" }
            val bytes = change.bytes.copyOf()
            val pkg = PluginCodec.parse(bytes)
            val old = if (pkg.id in records) record(pkg.id) else null
            require(old?.pkg?.sha256 == change.replaceDigest) { "请核对当前插件后确认重新安装" }
            if (old == null) {
                require(records.size < MAX_PLUGINS) { "当前账号最多安装 16 个插件" }
            } else {
                require(old.pkg.source == pkg.source) { "来源标识不同，无法覆盖安装" }
                require(PluginCodec.version(pkg.version) > PluginCodec.version(old.pkg.version)) {
                    "请选择更高版本的插件包"
                }
            }
            // An author's source label never carries trust or permissions across a replacement.
            save(PluginRecord(pkg, previousDigest = old?.pkg?.sha256), publish, bytes)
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
