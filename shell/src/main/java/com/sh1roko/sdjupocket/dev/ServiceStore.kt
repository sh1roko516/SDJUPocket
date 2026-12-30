package com.sh1roko.sdjupocket.dev

import com.sh1roko.sdjupocket.dev.sdju.ProtectedRecords
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.CheckedOutputStream

// Signal a successful atomic publication without exposing any records to observers.
private val publication = MutableStateFlow(0L)
internal val servicePublications = publication.asStateFlow()

/** A scoped key is never accepted from JS. Keep the original addresses for local-only services. */
internal fun storageAddress(digest: String, account: String?): String {
    if (account == null) return digest
    require(account in demoAccounts || account.isCampusProfile())
    val bytes = "demo-school/$account/$digest".encodeToByteArray()
    return MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
}

/**
 * Host-only snapshot in noBackupFilesDir. All addresses come from verified archive digests.
 * One top-level invocation and its nested calls share one transaction, including FIFO reads.
 * Dropping that transaction discards every staged change.
 */
internal class ServiceStore(private val root: File, private val records: ProtectedRecords? = null) {
    private val file = File(root, "services-v1.bin")

    class Damaged(cause: Exception) : IllegalStateException("插件存储损坏，已保留原文件", cause)

    private data class Key(val digest: String, val key: String) {
        init {
            require(DIGEST.matches(digest) && NAME.matches(key)) { "插件数据键无效" }
        }
    }

    private data class Channel(val provider: String, val consumer: String, val capability: String, val topic: String) {
        init {
            require(DIGEST.matches(provider) && DIGEST.matches(consumer) && provider != consumer &&
                validCapability(capability) && NAME.matches(topic)) { "插件事件地址无效" }
        }
    }

    private data class Event(val channel: Channel, val value: String)

    private class Snapshot(val revision: Long = 0, val encrypted: Boolean = false) {
        val entries = mutableMapOf<Key, String>()
        val events = mutableListOf<Event>()

        fun put(key: Key, value: String) {
            validateValue(value)
            require(key in entries || (entries.size < MAX_KEYS &&
                entries.keys.count { it.digest == key.digest } < 16)) { "插件存储已满" }
            entries[key] = value
        }

        fun enqueue(channel: Channel, value: String) {
            validateValue(value)
            require(events.size < MAX_EVENTS &&
                events.count { it.channel.provider == channel.provider } < 16 &&
                events.count { it.channel.consumer == channel.consumer } < 16 &&
                events.count { it.channel == channel } < 8) { "插件事件队列已满" }
            events.add(Event(channel, value))
        }
    }

    fun begin() = synchronized(lock) { Transaction(resetEpoch) }

    fun isDamaged(): Boolean = synchronized(lock) {
        try {
            read()
            false
        } catch (_: Damaged) {
            true
        }
    }

    /** Only after user confirmation. An intact snapshot or a transient I/O failure must not be erased. */
    fun resetDamaged() = synchronized(lock) {
        check(isDamaged()) { "插件存储正常，未清空数据" }
        write(Snapshot(), { true })
        // A corrupted revision cannot safely be incremented. Invalidate all in-flight sessions
        // in this process, including those held by a different ServiceStore for this directory.
        resetEpoch = Any()
    }

    /** Before the first campus login, upgrade any existing guest or demo data in one atomic write. */
    fun protectExisting() = synchronized(lock) {
        checkNotNull(records)
        val state = read()
        if (!state.encrypted) write(state, { true }, protect = true)
    }

    private fun profiles(): List<String> = demoAccounts + (root.list()?.filter { it.isCampusProfile() }
        ?: if (root.exists()) throw java.io.IOException("Cannot inspect school profiles") else emptyList())

    // An uninstall or a source change applies to every partition, in one atomic publication.
    fun transferRules(previous: String, current: String) = synchronized(lock) {
        // Dev 46 added private campus profiles. Preserve their rules even when signed out.
        begin().apply {
            for (user in listOf(null) + profiles()) {
                val from = storageAddress(previous, user)
                val to = storageAddress(current, user)
                if (get(to, "rules0") != null) continue
                for (index in 0..3) {
                    val key = "rules$index"
                    val value = get(from, key) ?: break
                    remove(from, key)
                    set(to, key, value)
                }
            }
        }.commit()
    }

    fun clearPlugin(digest: String) = clearVersions(setOf(digest))

    fun clearVersions(digests: Set<String>, eventsOnly: Boolean = false) = synchronized(lock) {
        begin().apply {
            val profiles = profiles()
            for (digest in digests) {
                for (address in listOf(digest) + profiles.map { storageAddress(digest, it) }) {
                    if (eventsOnly) clearEvents(address) else clear(address)
                }
            }
        }.commit()
    }

    fun pruneSources(consumer: String, sources: Map<String, SourceRef>, invalidate: Boolean = false) =
        synchronized(lock) {
            begin().apply {
                pruneUnbound(consumer, sources, invalidate)
                for (account in profiles()) {
                    pruneUnbound(storageAddress(consumer, account), sources.mapValues { (_, ref) ->
                        ref.copy(digest = storageAddress(ref.digest, account))
                    }, invalidate)
                }
            }.commit()
        }

    fun clear(digest: String) = synchronized(lock) {
        begin().apply { clear(digest) }.commit()
    }

    fun pruneUnbound(consumer: String, sources: Map<String, SourceRef>, invalidate: Boolean = false) = synchronized(lock) {
        begin().apply { pruneUnbound(consumer, sources, invalidate) }.commit()
    }

    internal inner class Transaction internal constructor(private val epoch: Any) {
        private val snapshot = read()
        private var closed = false
        private var dirty = false

        private inline fun <T> access(block: Snapshot.() -> T): T = synchronized(lock) {
            check(!closed && epoch === resetEpoch) { "本次插件调用已结束" }
            snapshot.block()
        }

        fun get(digest: String, key: String): String? = access { entries[Key(digest, key)] }

        fun set(digest: String, key: String, value: String) = access {
            put(Key(digest, key), value)
            dirty = true
        }

        fun remove(digest: String, key: String) = access {
            if (entries.remove(Key(digest, key)) != null) dirty = true
        }

        fun emit(provider: String, consumer: String, capability: String, topic: String, value: String) = access {
            enqueue(Channel(provider, consumer, capability, topic), value)
            dirty = true
        }

        fun poll(provider: String, consumer: String, capability: String, topic: String): String? = access {
            val channel = Channel(provider, consumer, capability, topic)
            val index = events.indexOfFirst { it.channel == channel }
            if (index < 0) return@access null
            dirty = true
            events.removeAt(index).value
        }

        fun clear(digest: String) = access {
            clearEvents(digest)
            entries.keys.removeAll { it.digest == digest }
            Unit
        }

        fun clearEvents(digest: String) = access {
            require(DIGEST.matches(digest)) { "插件标识无效" }
            events.removeAll { it.channel.provider == digest || it.channel.consumer == digest }
            dirty = true
        }

        fun pruneUnbound(consumer: String, sources: Map<String, SourceRef>, invalidate: Boolean) = access {
            require(DIGEST.matches(consumer)) { "插件标识无效" }
            if (events.removeAll {
                val c = it.channel
                c.consumer == consumer && sources[c.capability]?.digest != c.provider
            } || invalidate) dirty = true
        }

        // Providers may stage cache writes while projecting data. Discard them on subscription reads.
        fun finishRead() = access {
            closed = true
            check(read().revision == revision) { "插件数据已变化" }
        }

        fun commit(active: () -> Boolean = { true }) = access {
            closed = true
            check(read().revision == revision) { "插件数据已变化，请重新运行" }
            check(active()) { "本次插件调用已取消" }
            if (dirty) write(this, active)
        }
    }

    private fun read(): Snapshot {
        if (Files.notExists(file.toPath())) return Snapshot()
        try {
            val length = Files.size(file.toPath())
            require(length in 4L..MAX_ENVELOPE_BYTES)
            val raw = file.readBytes()
            val header = DataInputStream(raw.inputStream()).readInt()
            val body = when (header) {
                VERSION -> raw
                ENCRYPTED -> {
                    val cipher = records ?: throw IOException("Protected service storage unavailable")
                    try {
                        cipher.restore(raw.copyOfRange(4, raw.size))
                    } catch (invalid: javax.crypto.BadPaddingException) {
                        throw Damaged(invalid)
                    } catch (unavailable: java.security.GeneralSecurityException) {
                        // A temporarily locked Android Keystore is not evidence of a corrupt file.
                        throw IOException("Protected service storage unavailable", unavailable)
                    }
                }
                else -> throw IllegalArgumentException()
            }
            require(body.size.toLong() in 1L..MAX_BYTES)
            val crc = CRC32()
            DataInputStream(CheckedInputStream(body.inputStream(), crc)).use { data ->
                require(data.readInt() == VERSION)
                val state = Snapshot(data.readLong().also { require(it > 0) }, header == ENCRYPTED)
                repeat(data.readUnsignedShort().also { require(it <= MAX_KEYS) }) {
                    val key = Key(data.field(), data.field())
                    require(key !in state.entries)
                    state.put(key, data.field())
                }
                repeat(data.readUnsignedShort().also { require(it <= MAX_EVENTS) }) {
                    val channel = Channel(data.field(), data.field(), data.field(), data.field())
                    state.enqueue(channel, data.field())
                }
                val checksum = crc.value.toInt()
                require(data.readInt() == checksum && data.read() == -1)
                return state
            }
        } catch (failure: Exception) {
            when (failure) {
                is EOFException, is CharacterCodingException, is IllegalArgumentException ->
                    throw Damaged(failure)
                else -> throw failure
            }
        }
    }

    private fun write(
        state: Snapshot,
        active: () -> Boolean,
        protect: Boolean = state.encrypted || profiles().any { it.isCampusProfile() },
    ) {
        check(root.isDirectory || root.mkdirs())
        val pending = File(root, "services-v1.pending")
        try {
            // Never write the plaintext to a temporary file, even if sealing or fsync fails.
            val body = ByteArrayOutputStream().use { buffer ->
                val crc = CRC32()
                val data = DataOutputStream(CheckedOutputStream(buffer, crc))
                data.writeInt(VERSION)
                data.writeLong(Math.addExact(state.revision, 1L))
                data.writeShort(state.entries.size)
                state.entries.forEach { (key, value) ->
                    data.field(key.digest)
                    data.field(key.key)
                    data.field(value)
                }
                data.writeShort(state.events.size)
                state.events.forEach { (channel, value) ->
                    data.field(channel.provider)
                    data.field(channel.consumer)
                    data.field(channel.capability)
                    data.field(channel.topic)
                    data.field(value)
                }
                data.writeInt(crc.value.toInt())
                data.flush()
                buffer.toByteArray()
            }
            require(body.size.toLong() <= MAX_BYTES)
            val encoded = if (protect) {
                val cipher = records ?: throw IOException("Protected service storage unavailable")
                cipher.protect(body).also { require(it.size.toLong() in 1L..MAX_ENVELOPE_BYTES - 4) }
            } else body
            pending.outputStream().use { output ->
                if (protect) DataOutputStream(output).writeInt(ENCRYPTED)
                output.write(encoded)
                output.fd.sync()
            }
            // Flushing can take far longer than the final atomic rename.
            check(active()) { "本次插件调用已取消" }
            Files.move(pending.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            publication.value++
        } finally {
            pending.delete()
        }
    }

    private fun DataOutputStream.field(value: String) {
        val bytes = value.encodeToByteArray(throwOnInvalidSequence = true)
        writeShort(bytes.size)
        write(bytes)
    }

    private fun DataInputStream.field(): String {
        val count = readUnsignedShort()
        require(count <= VALUE_BYTES)
        return ByteArray(count).also { readFully(it) }.decodeToString(throwOnInvalidSequence = true)
    }

    private companion object {
        // Only the app process opens this file. Isolated workers access the validated host bridge.
        val lock = Any()
        var resetEpoch = Any()
        val DIGEST = Regex("[0-9a-f]{64}")
        val NAME = Regex("[a-z][a-z0-9_-]{0,31}")
        val CAPABILITY = Regex("[a-z][a-z0-9-]*(?:[.][a-z][a-z0-9-]*)+@[1-9][0-9]{0,3}")
        const val VERSION = 1
        const val ENCRYPTED = 2
        const val MAX_ENVELOPE_BYTES = 4L * 1024 * 1024
        const val VALUE_BYTES = 2048
        const val MAX_KEYS = 32 * 16
        const val MAX_EVENTS = 128
        const val MAX_BYTES = 2L * 1024 * 1024

        fun validCapability(value: String) = value.length <= 85 &&
            value.substringBefore('@').length <= 80 && CAPABILITY.matches(value)

        fun validateValue(value: String) {
            val valid = try {
                value.length <= VALUE_BYTES && value.encodeToByteArray(throwOnInvalidSequence = true).size <= VALUE_BYTES
            } catch (_: CharacterCodingException) {
                false
            }
            require(valid) { "插件数据必须为不超过 2048 字节的 UTF-8 文本" }
        }
    }
}
