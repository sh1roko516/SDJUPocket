package com.sh1roko.sdjupocket.extensions

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest

internal data class PluginRecord(
    val pkg: PluginPackage,
    val previousDigest: String? = null,
    val enabled: Boolean = false,
    val granted: Boolean = false,
    val canRollback: Boolean = previousDigest != null,
) {
    val installed get() = InstalledPlugin(pkg, enabled, granted, canRollback)
}

/** Only the small pointer commits a change. No backup pointer can resurrect an old grant. */
internal class PluginFiles(private val dir: File, private val quotaBytes: Long) {
    private val staging = File(dir, "staging")
    private val pauseMarker = File(dir, "paused")

    val paused: Boolean get() = pauseMarker.exists()

    fun setPaused(value: Boolean, publish: PluginCommit) {
        if (value) write(pauseMarker, byteArrayOf(), publish) else publish { Files.deleteIfExists(pauseMarker.toPath()) }
    }

    fun load(): MutableMap<String, PluginRecord?> {
        val records = sortedMapOf<String, PluginRecord?>()
        if (!dir.exists()) return records
        val children = dir.listFiles() ?: throw IOException()
        for (file in children) {
            val id = POINTER.matchEntire(file.name)?.groupValues?.get(1) ?: continue
            records[id] = readOrNull { readRecord(id) }
        }
        // Keep quarantined packages intact until the user chooses to remove them.
        staging.delete()
        for (file in children) {
            val match = ARCHIVE.matchEntire(file.name) ?: continue
            val id = match.groupValues[1]
            val slot = records[id]
            if (id !in records || slot != null && !slot.retains(match.groupValues[2])) file.delete()
        }
        return records
    }

    fun save(old: PluginRecord?, next: PluginRecord, bytes: ByteArray?, publish: PluginCommit) {
        val id = next.pkg.id
        val target = pointer(id)
        if (old == null) {
            require(!target.exists()) { "此插件已安装，请重新打开插件管理" }
        } else {
            require(readOrNull { metadata(id) } == encode(old)) { "插件记录已变化，请重新打开插件管理" }
            if (bytes != null || next.enabled || next.granted) {
                require(readOrNull { archive(id, old.pkg.sha256) } == old.pkg) {
                    "当前插件文件已损坏，请移除后重新安装"
                }
            }
        }
        val added = bytes?.let { archiveFile(id, next.pkg.sha256) }
        if (added != null) {
            val existing = if (!dir.exists()) emptyArray() else dir.listFiles() ?: throw IOException()
            val total = existing.sumOf { if (ARCHIVE.matches(it.name)) it.length() else 0L }
            require(total + bytes.size <= quotaBytes) { "插件存储空间不足，请移除不需要的插件后重试" }
            write(added, bytes)
        }
        try {
            write(target, encode(next).toByteArray(), publish)
        } catch (failure: Throwable) {
            added?.delete()
            throw failure
        }
        if (old != null) {
            listOfNotNull(old.pkg.sha256, old.previousDigest).filterNot { next.retains(it) }.forEach {
                archiveFile(id, it).delete()
            }
        }
    }

    fun remove(id: String, publish: PluginCommit) {
        publish { Files.deleteIfExists(pointer(id).toPath()) }
        dir.listFiles()?.forEach { file ->
            if (ARCHIVE.matchEntire(file.name)?.groupValues?.get(1) == id) file.delete()
        }
    }

    fun previous(record: PluginRecord): PluginPackage {
        val digest = requireNotNull(record.previousDigest) { "没有可回滚的版本" }
        val pkg = readOrNull { archive(record.pkg.id, digest) }
        require(pkg != null && pkg.source == record.pkg.source &&
            PluginCodec.version(pkg.version) < PluginCodec.version(record.pkg.version)) {
            "历史版本不可用，已保留当前插件"
        }
        return pkg
    }

    private fun PluginRecord.retains(digest: String) = digest == pkg.sha256 || digest == previousDigest

    private fun pointer(id: String) = File(dir, "p-$id.ptr")
    private fun archiveFile(id: String, digest: String) = File(dir, "p-$id.$digest.sdplugin")

    private fun archive(id: String, digest: String): PluginPackage {
        require(DIGEST.matches(digest))
        val bytes = archiveFile(id, digest).inputStream().use(PluginCodec::read)
        val pkg = PluginCodec.parse(bytes)
        require(pkg.id == id && pkg.sha256 == digest)
        return pkg
    }

    private fun metadata(id: String) = pointer(id).inputStream().use { input ->
        require(input.channel.size() in 1L..512L)
        input.readBytes().pluginUtf8()
    }

    private fun readRecord(id: String): PluginRecord {
        val raw = metadata(id)
        val fields = raw.split(' ')
        // Provenance is set by the host, never by manifest.source. A signed catalog must
        // use its own provenance and verified publisher identity. Unknown origins stay isolated.
        require(fields.size == 5 && fields[0] == LOCAL)
        val pkg = archive(id, fields[1])
        val previous = fields[2].takeUnless { it == "-" }
        require(previous == null || DIGEST.matches(previous))
        val record = PluginRecord(
            pkg,
            previousDigest = previous,
            enabled = fields[3].startsWith("1"),
            granted = fields[3].endsWith("1"),
        )
        require(raw == encode(record))
        require(!record.granted || pkg.permissions == setOf(PluginCodec.EXAMS_READ))
        require(!record.enabled || pkg.permissions.isEmpty() || record.granted)
        return if (previous != null && readOrNull { previous(record) } == null) {
            record.copy(canRollback = false)
        } else record
    }

    private fun encode(record: PluginRecord): String {
        val flags = (if (record.enabled) "1" else "0") + (if (record.granted) "1" else "0")
        val payload = "$LOCAL ${record.pkg.sha256} ${record.previousDigest ?: "-"} $flags"
        // Corruption check, bound to the account directory and plugin ID.
        val input = "${dir.name} ${record.pkg.id} $payload"
        val checksum = MessageDigest.getInstance("SHA-256").digest(input.toByteArray()).toHexString()
        return "$payload $checksum"
    }

    private inline fun <T> readOrNull(read: () -> T): T? = try {
        read()
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: IOException) {
        null
    }

    private fun write(target: File, bytes: ByteArray, publish: PluginCommit = { it() }) {
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException()
        try {
            staging.outputStream().use {
                it.write(bytes)
                it.fd.sync()
            }
            publish { Files.move(staging.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING) }
        } finally {
            staging.delete()
        }
    }

    private companion object {
        const val LOCAL = "local-v1"
        const val ID = """([a-z][a-z0-9.]{1,95})"""
        val DIGEST = Regex("[0-9a-f]{64}")
        val POINTER = Regex("""p-$ID\.ptr""")
        val ARCHIVE = Regex("""p-$ID\.($DIGEST)\.sdplugin""")
    }
}
