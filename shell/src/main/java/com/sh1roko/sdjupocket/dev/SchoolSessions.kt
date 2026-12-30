package com.sh1roko.sdjupocket.dev

import com.sh1roko.sdjupocket.platform.runtime.SessionRequest
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.zip.CRC32

internal enum class SchoolStatus { NONE, UNSUPPORTED, PROVIDER, SIGN_IN, GRANT, READY }

internal const val DEMO_ADAPTER = "school.sdju"
internal val enrolments = SessionRequest(DEMO_ADAPTER, "sdju.jwgl.session@1", "demo.enrolments.read")
internal val demoAccounts = listOf("a", "b")
internal const val SESSION_DURATION = 24 * 60 * 60 * 1000L

/** Only mock identities are persisted. No password, cookie, header or response is stored here. */
internal data class SchoolState(
    val adapterDigest: String? = null,
    val account: String? = null,
    val sessionId: String? = null,
    val issuedAt: Long = 0,
    val approvals: Set<String> = emptySet(),
    val expired: Boolean = false,
    val damaged: Boolean = false,
) {
    val expiresAt get() = issuedAt + SESSION_DURATION

    fun activeAt(now: Long) = account != null && now >= issuedAt && now < expiresAt

    // Compare the package bytes against the asset from this APK, never a claimed publisher or id.
    fun trusted(entry: Entry?) = entry != null && entry.spec.id == DEMO_ADAPTER && entry.digest == adapterDigest

    fun granted(entry: Entry, request: SessionRequest): Boolean =
        account != null && request == enrolments && request in entry.spec.requests && entry.digest in approvals
}

internal fun Inventory.schoolStatus(entry: Entry): SchoolStatus {
    if (entry.spec.requests.isEmpty()) return SchoolStatus.NONE
    if (entry.spec.requests.any { it != enrolments }) return SchoolStatus.UNSUPPORTED
    val adapter = byId[DEMO_ADAPTER]
    if (!school.trusted(adapter) || resolution[DEMO_ADAPTER]?.ready != true) return SchoolStatus.PROVIDER
    if (school.account == null) return SchoolStatus.SIGN_IN
    return if (school.granted(entry, enrolments)) SchoolStatus.READY else SchoolStatus.GRANT
}

/** An account-dependent call chain shares one storage partition, including its consumers. */
internal fun Inventory.schoolParticipants(root: Entry): List<Entry> {
    val visited = mutableSetOf<String>()
    val participants = mutableListOf<Entry>()
    fun visit(entry: Entry) {
        if (!visited.add(entry.digest)) return
        if (entry.spec.requests.isNotEmpty()) participants.add(entry)
        entry.spec.inputs.keys.forEach { serviceProvider(entry, it)?.let(::visit) }
    }
    visit(root)
    return participants
}

/** Called under the shelf lock. A session and its scoped grants are always published together. */
internal class SchoolSessions(
    private val root: File,
    private val adapterDigest: String?,
    private val clock: () -> Long,
) {
    private val file = File(root, "demo-school-v1.bin")

    fun read(strict: Boolean = false): SchoolState {
        val empty = SchoolState(adapterDigest)
        if (Files.notExists(file.toPath())) return empty
        val damaged = empty.copy(damaged = true)
        return try {
            if (Files.size(file.toPath()) !in 5L..8192L) return damaged
            val bytes = file.readBytes()
            val body = bytes.size - 4
            if (body < 1) return damaged
            val checksum = CRC32().apply { update(bytes, 0, body) }.value.toInt()
            DataInputStream(bytes.inputStream()).use { data ->
                val version = data.readInt()
                if (version == EXPIRED) {
                    require(data.readInt() == checksum && data.read() == -1)
                    return empty.copy(expired = true)
                }
                require(version == 1)
                val user = data.readUTF().also { require(it in demoAccounts) }
                val session = UUID(data.readLong(), data.readLong()).toString()
                val started = data.readLong().also { require(it in 1..Long.MAX_VALUE - SESSION_DURATION) }
                val pin = data.readUTF()
                val operation = data.readUTF()
                val capability = data.readUTF()
                val approvals = mutableSetOf<String>()
                repeat(data.readUnsignedByte().also { require(it <= 32) }) {
                    val digest = data.readUTF()
                    require(hash.matches(digest) && approvals.add(digest))
                }
                require(data.readInt() == checksum && data.read() == -1)
                val current = empty.copy(account = user, sessionId = session, issuedAt = started)
                when {
                    !current.activeAt(clock()) -> {
                        // Once observed, expiry is irreversible even if the device clock later rolls back.
                        persist { it.writeInt(EXPIRED) }
                        empty.copy(expired = true)
                    }
                    pin != adapterDigest || operation != enrolments.operation || capability != enrolments.session ->
                        current.also(::write)
                    else -> current.copy(approvals = approvals)
                }
            }
        } catch (_: IllegalArgumentException) {
            damaged
        } catch (error: IOException) {
            if (strict && error !is java.io.EOFException && error !is java.io.UTFDataFormatException) throw error
            damaged
        }
    }

    fun useAccount(account: String?) {
        if (account == null) {
            Files.deleteIfExists(file.toPath())
            return
        }
        require(account in demoAccounts) { "请选择模拟校园账号" }
        write(SchoolState(adapterDigest, account, UUID.randomUUID().toString(), clock()))
    }

    fun allow(state: SchoolState, owner: Entry, allowed: Boolean) {
        require(state.activeAt(clock())) { "会话已变化，请重新选择模拟账号" }
        val approvals = if (allowed) state.approvals + owner.digest else state.approvals - owner.digest
        write(state.copy(approvals = approvals))
    }

    /** Called before removal, reinstall or disable, including a damaged package with only a digest. */
    fun forget(digest: String, strict: Boolean = false) {
        val state = read(strict)
        if (state.account == null) return
        val retained = if (digest == adapterDigest) emptySet() else state.approvals - digest
        if (retained != state.approvals) write(state.copy(approvals = retained))
    }

    private fun write(state: SchoolState) {
        val session = UUID.fromString(state.sessionId)
        persist { data ->
            data.writeInt(1)
            data.writeUTF(requireNotNull(state.account))
            data.writeLong(session.mostSignificantBits)
            data.writeLong(session.leastSignificantBits)
            data.writeLong(state.issuedAt)
            data.writeUTF(adapterDigest.orEmpty())
            data.writeUTF(enrolments.operation)
            data.writeUTF(enrolments.session)
            data.writeByte(state.approvals.size)
            state.approvals.sorted().forEach(data::writeUTF)
        }
    }

    private fun persist(write: (DataOutputStream) -> Unit) {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { data ->
            write(data)
            data.writeInt(CRC32().apply { update(bytes.toByteArray()) }.value.toInt())
        }
        val pending = File(root, "demo-school.pending")
        try {
            pending.outputStream().use {
                bytes.writeTo(it)
                it.fd.sync()
            }
            Files.move(pending.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            pending.delete()
        }
    }

    private companion object {
        const val EXPIRED = 2
        val hash = Regex("[0-9a-f]{64}")
    }
}
