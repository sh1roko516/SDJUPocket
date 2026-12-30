package com.sh1roko.sdjupocket.extensions

import com.sh1roko.sdjupocket.extensions.catalog.CatalogEntry
import com.sh1roko.sdjupocket.extensions.catalog.CatalogRemote
import com.sh1roko.sdjupocket.extensions.catalog.CatalogSnapshot
import com.sh1roko.sdjupocket.extensions.catalog.CatalogVerifier
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest

internal val CatalogEntry.skipKey get() = "$id/$channel/$version"

internal data class CatalogRecord(
    val index: CatalogSnapshot,
    val bytes: ByteArray,
    val importedAt: Long,
    val channel: String = "stable",
    val skipped: Set<String> = emptySet(),
    val indexUrl: String? = null,
    val publisher: String,
)

/** Host-owned provenance follows the archive through a channel change and rollback. */
internal data class CatalogOrigin(
    val kind: CatalogKind,
    val channel: String,
    val sequence: Int,
    val publisher: String,
) {
    fun blocks(directory: CatalogRecord?, pkg: PluginPackage): Boolean {
        val index = directory?.index ?: return true
        if (index.source != pkg.source || sequence > index.sequence ||
            publisher != directory.publisher && publisher !in index.retiredKeys) return true
        val row = index.entries.find { it.id == pkg.id && it.channel == channel } ?: return true
        return PluginCodec.version(pkg.version) > PluginCodec.version(row.version) ||
            pkg.version == row.version && pkg.sha256 != row.sha256 || index.blocks(pkg.id, pkg.version)
    }
}

internal data class PluginRecord(
    val pkg: PluginPackage,
    val previousDigest: String? = null,
    val enabled: Boolean = false,
    val grants: Set<String> = emptySet(),
    val origin: CatalogOrigin? = null,
    val previousOrigin: CatalogOrigin? = null,
    val previousPackage: PluginPackage? = null,
    val settingsAnchor: String? = null,
) {
    fun installed(directory: CatalogRecord?): InstalledPlugin {
        val blocked = origin?.blocks(directory, pkg) == true
        val canRollback = previousPackage != null && previousOrigin?.blocks(directory, previousPackage) != true
        val issuer = when {
            // A random binding and the exact archive jointly identify unsigned preferences.
            // Keep the catalog:<digest> storage format for compatibility with older backups.
            origin != null && origin.publisher.startsWith("unsigned-") -> {
                val binding = "${origin.publisher}:${pkg.sha256}".toByteArray()
                "catalog:${CatalogVerifier.digest(binding)}"
            }
            origin != null -> "catalog:${origin.publisher}"
            settingsAnchor != null -> "file:$settingsAnchor"
            else -> null
        }
        return InstalledPlugin(
            pkg, enabled && !blocked, if (blocked) emptySet() else grants, canRollback, origin?.channel, blocked, issuer,
            catalogKind = origin?.kind,
            rollbackVersion = if (canRollback) previousPackage.version else null,
            rollbackChannel = previousOrigin?.channel.takeIf { canRollback },
            rollbackIssue = when {
                canRollback || previousDigest == null -> null
                previousPackage == null -> RollbackIssue.ArchiveUnavailable
                directory?.index?.blocks(pkg.id, previousPackage.version) == true -> RollbackIssue.Withdrawn
                else -> RollbackIssue.Unverified
            },
        )
    }
}

/** Only the small pointer commits a change. No backup pointer can resurrect an old grant. */
internal class PluginFiles(private val dir: File, private val quotaBytes: Long) {
    private val staging = File(dir, "staging")
    // Installing an APK-supplied component may also need to initialize its official catalog.
    private val catalogStaging = File(dir, "catalog-staging")
    private val pauseMarker = File(dir, "paused")
    // Keep the exact v1 file name and checksum domain for previously trusted community catalogs.
    private fun catalog(kind: CatalogKind) = when (kind) {
        CatalogKind.Community -> File(dir, "catalog-v1.bin")
        CatalogKind.Official -> File(dir, "catalog-official-v1.bin")
        else -> File(dir, "catalog-${kind.slot}-v1.bin")
    }

    val paused: Boolean get() = pauseMarker.exists()

    fun setPaused(value: Boolean, publish: PluginCommit) {
        if (value) write(pauseMarker, byteArrayOf(), publish = publish) else publish { Files.deleteIfExists(pauseMarker.toPath()) }
    }

    private val officialMirror = File(dir, "catalog-official-recovery-v1.bin")

    fun hasCatalog(kind: CatalogKind) = catalog(kind).exists() ||
        (kind == CatalogKind.Official && officialMirror.exists())

    /** One atomic record binds the index, account, confirmation, URL, sequence and preferences. */
    fun loadCatalog(kind: CatalogKind): CatalogRecord? {
        readCatalog(kind, catalog(kind))?.let { return it }
        if (kind != CatalogKind.Official) return null
        // Only a verified, account-bound copy of the same published revision may repair this slot.
        val recovered = readCatalog(kind, officialMirror) ?: return null
        return readOrNull {
            write(catalog(kind), encodeCatalog(kind, recovered))
            recovered
        }
    }

    private fun readCatalog(kind: CatalogKind, source: File): CatalogRecord? = readOrNull {
        val raw = catalogBytes(source)
        val payload = raw.copyOf(raw.size - CHECKSUM_SIZE)
        require(catalogChecksum(kind, payload).contentEquals(raw.copyOfRange(payload.size, raw.size)))
        DataInputStream(payload.inputStream()).use { input ->
            val fingerprint = input.readUTF()
            val sequence = input.readInt()
            val importedAt = input.readLong()
            val channel = input.readUTF()
            require(channel == "stable" || channel == "preview")
            val length = input.readInt()
            require(length in 1..CatalogVerifier.MAX_INDEX_BYTES)
            val bytes = ByteArray(length).also { input.readFully(it) }
            val index = CatalogVerifier.restore(bytes, fingerprint, sequence, allowUnsigned = kind.isCommunity)
            checkCatalogKind(kind, index)
            require(index.isFresh(importedAt) || kind == CatalogKind.Official && BundledOfficial.isEmbeddedIndex(index))
            val skipped = index.entries.filter { input.readBoolean() }.map { it.skipKey }.toSet()
            val publisher = if (index.signed) index.fingerprint else input.readUTF().also {
                require(UNSIGNED_PUBLISHER.matches(it))
            }
            // Pre-URL records end after the last preference. They must continue to encode byte-for-byte.
            val url = if (input.available() == 0) null else {
                require(kind.isCommunity)
                val address = input.readUTF()
                require(CatalogRemote.validateIndexUrl(address) == address && input.read() == -1)
                address
            }
            CatalogRecord(index, bytes, importedAt, channel, skipped, url, publisher)
        }
    }

    fun forgetCommunityCatalog(kind: CatalogKind, publish: PluginCommit) {
        require(kind.isCommunity)
        publish { Files.deleteIfExists(catalog(kind).toPath()) }
    }

    fun checkCatalog(kind: CatalogKind, expected: CatalogRecord?) {
        val matches = if (expected == null) !hasCatalog(kind) else {
            readOrNull { catalogBytes(catalog(kind)).contentEquals(encodeCatalog(kind, expected)) } == true
        }
        require(matches) { "目录记录已变化或损坏，请重新打开扩展管理" }
    }

    fun saveCatalog(kind: CatalogKind, old: CatalogRecord?, next: CatalogRecord, publish: PluginCommit) {
        checkCatalog(kind, old)
        val bytes = encodeCatalog(kind, next)
        if (kind.isCommunity) return write(catalog(kind), bytes, publish = publish)
        write(catalog(kind), bytes, temp = catalogStaging) { commit ->
            publish {
                // A crash can leave at most one good copy, never a fallback to an older revocation list.
                Files.deleteIfExists(officialMirror.toPath())
                commit()
            }
        }
        // The primary is already committed. A full disk must not turn success into an apparent failure.
        try {
            write(officialMirror, bytes)
        } catch (_: IOException) {
            // The next successful import or preference change will recreate the mirror.
        } catch (_: SecurityException) {
            // Keep the primary authoritative even if secondary storage becomes unavailable.
        }
    }

    private fun catalogBytes(source: File) = source.inputStream().use { input ->
        val size = input.channel.size()
        val maximum = CatalogVerifier.MAX_INDEX_BYTES + 512L + 3L * CatalogRemote.MAX_URL_LENGTH
        require(size in (CHECKSUM_SIZE + 1L)..maximum)
        ByteArray(size.toInt()).also {
            DataInputStream(input).readFully(it)
            require(input.read() == -1)
        }
    }

    private fun catalogChecksum(kind: CatalogKind, payload: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").run {
            update("${dir.name} ${catalog(kind).nameWithoutExtension} ".toByteArray())
            digest(payload)
        }

    private fun encodeCatalog(kind: CatalogKind, record: CatalogRecord): ByteArray {
        val output = ByteArrayOutputStream()
        DataOutputStream(output).use {
            it.writeUTF(record.index.fingerprint)
            it.writeInt(record.index.sequence)
            it.writeLong(record.importedAt)
            it.writeUTF(record.channel)
            it.writeInt(record.bytes.size)
            it.write(record.bytes)
            for (row in record.index.entries) it.writeBoolean(row.skipKey in record.skipped)
            if (!record.index.signed) it.writeUTF(record.publisher)
            record.indexUrl?.let(it::writeUTF)
        }
        val payload = output.toByteArray()
        return payload + catalogChecksum(kind, payload)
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
        catalogStaging.delete()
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
            require(!target.exists()) { "此扩展已安装，请重新打开扩展管理" }
        } else {
            require(readOrNull { metadata(id) } == encode(old)) { "扩展记录已变化，请重新打开扩展管理" }
            if (bytes != null || next.enabled || !old.grants.containsAll(next.grants)) {
                require(readOrNull { archive(id, old.pkg.sha256) } == old.pkg) {
                    "当前扩展文件已损坏，请移除后重新安装"
                }
            }
        }
        // Two independently verified sources can publish identical bytes. Never stage over,
        // or clean up on cancellation, an archive referenced by the currently committed pointer.
        val retained = bytes != null && old?.retains(next.pkg.sha256) == true &&
            readOrNull { archive(id, next.pkg.sha256) } == next.pkg
        val added = if (bytes != null && !retained) archiveFile(id, next.pkg.sha256) else null
        if (added != null && bytes != null) {
            val existing = if (!dir.exists()) emptyArray() else dir.listFiles() ?: throw IOException()
            val total = existing.sumOf { if (ARCHIVE.matches(it.name)) it.length() else 0L }
            require(total + bytes.size <= quotaBytes) { "扩展存储空间不足，请移除不需要的扩展后重试" }
            write(added, bytes)
        }
        try {
            write(target, encode(next).toByteArray(), publish = publish)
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
            "历史版本不可用，已保留当前扩展"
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
        // Provenance comes from the verified host record, never the manifest's ID or source.
        val kind = CatalogKind.entries.firstOrNull { it.pointerTag == fields[0] }
        val anchored = fields[0] == LOCAL_SETTINGS
        require((fields.size == 5 && fields[0] == LOCAL) || (fields.size == 7 && kind != null) ||
            (fields.size == 6 && anchored && DIGEST.matches(fields[4])))
        val pkg = archive(id, fields[1])
        val previous = fields[2].takeUnless { it == "-" }
        require(previous == null || DIGEST.matches(previous))
        val record = PluginRecord(
            pkg,
            previousDigest = previous,
            enabled = fields[3].startsWith("1"),
            grants = buildSet {
                for (read in PluginCapability.entries) {
                    if (fields[3].getOrNull(read.flag) == '1') add(read.permission)
                }
            },
            origin = kind?.let { origin(it, fields[4]) },
            previousOrigin = if (kind != null && previous != null) origin(kind, fields[5]) else null,
            settingsAnchor = if (anchored) fields[4] else null,
        )
        require(raw == encode(record))
        return if (previous != null) {
            record.copy(previousPackage = readOrNull { previous(record) })
        } else record
    }

    private fun origin(kind: CatalogKind, value: String): CatalogOrigin {
        val fields = value.split(':')
        require(fields.size == 3 && (fields[0] == "stable" || fields[0] == "preview"))
        val sequence = fields[1].toInt()
        require(sequence > 0)
        when (kind) {
            CatalogKind.Official -> require(fields[2] == OfficialCatalog.FINGERPRINT)
            else -> require(
                fields[2] != OfficialCatalog.FINGERPRINT &&
                    (UNSIGNED_PUBLISHER.matches(fields[2]) || DIGEST.matches(fields[2])),
            )
        }
        return CatalogOrigin(kind, fields[0], sequence, fields[2])
    }

    private val CatalogKind.pointerTag: String
        get() = when (this) {
            CatalogKind.Official -> OFFICIAL
            CatalogKind.Community -> COMMUNITY
            else -> "catalog-$slot-v1"
        }

    private fun CatalogOrigin.encode() = "$channel:$sequence:$publisher"

    private fun encode(record: PluginRecord): String {
        // Check the declared set before indexing flags, including when validating damaged pointers.
        require(record.pkg.permissions.containsAll(record.grants))
        require(!record.enabled || record.grants == record.pkg.permissions)
        // Old checksums cover enabled + exams even for zero permissions. Append only the
        // positions needed by this package. Undeclared and not-yet-granted positions stay zero.
        val last = record.pkg.permissions.maxOfOrNull { checkNotNull(PluginCapability.forPermission(it)).flag } ?: 1
        val flags = CharArray(last + 1) { '0' }.apply {
            if (record.enabled) this[0] = '1'
            for (grant in record.grants) this[checkNotNull(PluginCapability.forPermission(grant)).flag] = '1'
        }.concatToString()
        val common = "${record.pkg.sha256} ${record.previousDigest ?: "-"} $flags"
        val payload = when {
            record.origin != null -> {
                val type = record.origin.kind.pointerTag
                "$type $common ${record.origin.encode()} ${record.previousOrigin?.encode() ?: "-"}"
            }
            record.settingsAnchor != null -> "$LOCAL_SETTINGS $common ${record.settingsAnchor}"
            else -> "$LOCAL $common"
        }
        // Corruption check, bound to the account directory and plugin ID.
        // These older manual/community pointers were previously quarantined. Never revive their
        // old grants when allowing the same package IDs for new, explicitly confirmed installs.
        val legacyCollision = record.origin?.kind != CatalogKind.Official &&
            (record.pkg.id.legacyReserved() || record.pkg.source.legacyReserved())
        val domain = if (legacyCollision) "confirmed-v2 " else ""
        val input = "$domain${dir.name} ${record.pkg.id} $payload"
        val checksum = MessageDigest.getInstance("SHA-256").digest(input.toByteArray()).toHexString()
        return "$payload $checksum"
    }

    private fun String.legacyReserved() = this == "pocket.components" || startsWith("pocket.components.")

    private inline fun <T> readOrNull(read: () -> T): T? = try {
        read()
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: IOException) {
        null
    }

    private fun write(target: File, bytes: ByteArray, temp: File = staging, publish: PluginCommit = { it() }) {
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException()
        try {
            temp.outputStream().use {
                it.write(bytes)
                it.fd.sync()
            }
            publish { Files.move(temp.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING) }
        } finally {
            temp.delete()
        }
    }

    private companion object {
        const val LOCAL = "local-v1"
        const val LOCAL_SETTINGS = "local-v2"
        const val COMMUNITY = "catalog-v1"
        const val OFFICIAL = "component-v1"
        const val CHECKSUM_SIZE = 32
        const val ID = """([a-z][a-z0-9.]{1,95})"""
        val DIGEST = Regex("[0-9a-f]{64}")
        val UNSIGNED_PUBLISHER = Regex("unsigned-[a-f0-9]{64}")
        val POINTER = Regex("""p-$ID\.ptr""")
        val ARCHIVE = Regex("""p-$ID\.($DIGEST)\.sdplugin""")
    }
}
