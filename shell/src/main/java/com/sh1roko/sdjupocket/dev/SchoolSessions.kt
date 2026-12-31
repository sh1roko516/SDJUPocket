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
private const val DEMO_SESSION = "sdju.jwgl.session@1"
internal val enrolments = SessionRequest(DEMO_ADAPTER, DEMO_SESSION, "demo.enrolments.read")
internal val jwglRead = SessionRequest(DEMO_ADAPTER, DEMO_SESSION, "jwgl.schedule.read")
internal val academicRead = SessionRequest(DEMO_ADAPTER, DEMO_SESSION, "jwgl.academic.read")
internal val demoAcademicRead = SessionRequest(DEMO_ADAPTER, DEMO_SESSION, "demo.academic.read")
internal val SessionRequest.campusOnly get() = this == jwglRead || this == academicRead
internal val Entry.campusReader get() = spec.requests.any { it.campusOnly }
internal val Entry.campusScope get() = if (academicRead in spec.requests) "考试安排、成绩与绩点" else "教务课表"
internal val scheduleRead = SessionRequest(DEMO_ADAPTER, DEMO_SESSION, "demo.schedule.read")
internal val selectionRead = SessionRequest(DEMO_ADAPTER, DEMO_SESSION, "demo.selection.read")
internal val selectionAdd = SessionRequest(DEMO_ADAPTER, DEMO_SESSION, "demo.selection.add", mode = "action")
internal val selectionDrop = SessionRequest(DEMO_ADAPTER, DEMO_SESSION, "demo.selection.drop", mode = "action")
internal val supportedSchoolRequests = setOf(enrolments, selectionRead, selectionAdd, selectionDrop,
    scheduleRead, jwglRead, demoAcademicRead, academicRead)
internal val demoAccounts = listOf("a", "b")
internal const val SESSION_DURATION = 24 * 60 * 60 * 1000L

private val privateProfile = Regex("campus-[a-f0-9]{64}")
internal fun String.isCampusProfile() = privateProfile.matches(this)
private fun Collection<SessionRequest>.supported() = all { it in supportedSchoolRequests } &&
    (none { it.campusOnly } || size == 1) &&
    (none { it.mode == "action" } || selectionRead in this)

/** The school profile is an opaque per-installation identifier. Credentials never enter this store. */
internal data class SchoolState(
    val adapterDigest: String? = null,
    val account: String? = null,
    val sessionId: String? = null,
    val issuedAt: Long = 0,
    val approvals: Map<String, Set<SessionRequest>> = emptyMap(),
    val expired: Boolean = false,
    val damaged: Boolean = false,
) {
    val campus get() = account?.isCampusProfile() == true
    // The local profile and the online JWT are independent. A server challenge does
    // not remove the local schedule or switch its rules to the guest partition.
    val expiresAt get() = if (campus) Long.MAX_VALUE else issuedAt + SESSION_DURATION

    fun activeAt(now: Long) = campus || (account != null && now >= issuedAt && now < expiresAt)

    // Compare the package bytes against the asset from this APK, never a claimed publisher or id.
    fun trusted(entry: Entry?) = entry != null && entry.spec.id == DEMO_ADAPTER && entry.digest == adapterDigest

    fun granted(entry: Entry, request: SessionRequest): Boolean =
        adapterDigest != null && account != null && sessionId != null && entry.enabled &&
            (campus == request.campusOnly) &&
            request in supportedSchoolRequests && request in entry.spec.requests &&
            request in approvals[entry.digest].orEmpty()

    fun queriesGranted(entry: Entry) = entry.spec.requests.all { it.mode != "query" || granted(entry, it) }
}

internal fun Inventory.schoolStatus(entry: Entry): SchoolStatus {
    if (entry.spec.requests.isEmpty()) return SchoolStatus.NONE
    if (!entry.spec.requests.supported()) return SchoolStatus.UNSUPPORTED
    val adapter = byId[DEMO_ADAPTER]
    if (!school.trusted(adapter) || resolution[DEMO_ADAPTER]?.ready != true) return SchoolStatus.PROVIDER
    if (school.account == null || school.campus != entry.campusReader) return SchoolStatus.SIGN_IN
    return if (school.queriesGranted(entry)) SchoolStatus.READY else SchoolStatus.GRANT
}

/** An account-dependent call chain shares one storage partition, including its consumers. */
internal fun Inventory.schoolParticipants(root: Entry): List<Entry> =
    serviceChain(root).filter { it.spec.requests.isNotEmpty() }

// A real and a demo query can never both be authorized under the same account.
internal fun Inventory.conflictingSchoolSources(owner: Entry, key: String, addition: Entry): Boolean {
    val candidates = serviceProviders(owner, key) + addition
    val readers = candidates.flatMap(::schoolParticipants)
    // The bundled local example also uses the fixed demo semester, not a live calendar.
    return readers.any { it.campusReader } &&
        (readers.any { !it.campusReader } || candidates.any { it.spec.id == "schedule.local" })
}

// Composite services keep their local rules in the same signed-in profile even when all
// selected sources happen to be offline. Guests and each school account stay separate.
internal fun Inventory.usesProfile(root: Entry): Boolean = serviceChain(root).any {
    it.spec.requests.isNotEmpty() ||
        (it.spec.sourceModes.isNotEmpty() && "local.storage" in it.spec.permissions)
}

internal fun Inventory.serviceChain(root: Entry): List<Entry> {
    val visited = mutableSetOf<String>()
    val participants = mutableListOf<Entry>()
    fun visit(entry: Entry) {
        if (!visited.add(entry.digest)) return
        participants.add(entry)
        entry.spec.inputs.keys.forEach { serviceProviders(entry, it).forEach(::visit) }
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
            if (Files.size(file.toPath()) !in 5L..MAX_BYTES) return damaged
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
                require(version == LEGACY || version == SCOPED || version == CAMPUS)
                val user = data.readUTF().also {
                    require(if (version == CAMPUS) it.isCampusProfile() else it in demoAccounts)
                }
                val session = UUID(data.readLong(), data.readLong()).toString()
                val started = data.readLong().also { require(it in 1..Long.MAX_VALUE - SESSION_DURATION) }
                val pin = data.readUTF()
                val approvals = readApprovals(data, version)
                require(approvals.values.all { it.any { request -> request.campusOnly } == user.isCampusProfile() })
                require(data.readInt() == checksum && data.read() == -1)
                val current = empty.copy(account = user, sessionId = session, issuedAt = started)
                when {
                    !current.activeAt(clock()) -> {
                        // Once observed, expiry is irreversible even if the device clock later rolls back.
                        persist { it.writeInt(EXPIRED) }
                        empty.copy(expired = true)
                    }
                    pin != adapterDigest.orEmpty() || (adapterDigest == null && approvals.isNotEmpty()) ->
                        current.also(::write)
                    version == LEGACY -> current.copy(approvals = approvals).also(::write)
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

    private fun readApprovals(data: DataInputStream, version: Int): Map<String, Set<SessionRequest>> {
        // The old digest list authorized exactly one query. Never infer additional grants from a manifest.
        val validLegacyQuery = if (version == LEGACY) {
            val operation = data.readUTF()
            val session = data.readUTF()
            operation == enrolments.operation && session == enrolments.session
        } else false
        val approvals = mutableMapOf<String, Set<SessionRequest>>()
        repeat(data.readUnsignedByte().also { require(it <= MAX_OWNERS) }) {
            val digest = data.readUTF()
            require(hash.matches(digest) && digest !in approvals)
            approvals[digest] = if (version == LEGACY) setOf(enrolments) else buildSet {
                repeat(data.readUnsignedByte().also { require(it in 1..supportedSchoolRequests.size) }) {
                    require(add(SessionRequest(data.readUTF(), data.readUTF(), data.readUTF(), data.readUTF())))
                }
                require(supported())
            }
        }
        return if (version == LEGACY && !validLegacyQuery) emptyMap() else approvals
    }

    fun useAccount(account: String?) {
        if (account == null) {
            Files.deleteIfExists(file.toPath())
            return
        }
        require(account in demoAccounts) { "请选择模拟校园账号" }
        write(SchoolState(adapterDigest, account, UUID.randomUUID().toString(), clock()))
    }

    fun useCampus(profile: String, session: String) {
        require(profile.isCampusProfile())
        write(SchoolState(adapterDigest, profile, session, clock()))
    }

    fun allow(state: SchoolState, owner: Entry, request: SessionRequest, allowed: Boolean) {
        require(state == read(strict = true) && state.activeAt(clock())) { "会话已变化，请重新检查学校账号" }
        require(state.campus == request.campusOnly) { "请切换为对应的学校账号" }
        require(hash.matches(owner.digest) && request in owner.spec.requests && request in supportedSchoolRequests) {
            "插件或请求已变化，请重新检查"
        }
        val previous = state.approvals[owner.digest].orEmpty()
        val updated = when {
            allowed -> {
                require(adapterDigest != null && owner.enabled && owner.spec.requests.supported())
                require(request.mode == "query" || state.queriesGranted(owner)) { "请先授权只读查询" }
                previous + request
            }
            request.mode == "query" -> previous.filterTo(mutableSetOf()) { it != request && it.mode != "action" }
            else -> previous - request
        }
        val approvals = if (updated.isEmpty()) state.approvals - owner.digest
            else state.approvals + (owner.digest to updated)
        write(state.copy(approvals = approvals))
    }

    /** Called before removal, reinstall or disable, including a damaged package with only a digest. */
    fun forget(digest: String, strict: Boolean = false) {
        val state = read(strict)
        if (state.account == null) return
        val retained = if (digest == adapterDigest) emptyMap() else state.approvals - digest
        if (retained != state.approvals) write(state.copy(approvals = retained))
    }

    private fun write(state: SchoolState) {
        val session = UUID.fromString(state.sessionId)
        persist { data ->
            data.writeInt(if (state.campus) CAMPUS else SCOPED)
            data.writeUTF(requireNotNull(state.account))
            data.writeLong(session.mostSignificantBits)
            data.writeLong(session.leastSignificantBits)
            data.writeLong(state.issuedAt)
            data.writeUTF(adapterDigest.orEmpty())
            require(state.approvals.size <= MAX_OWNERS)
            data.writeByte(state.approvals.size)
            for ((digest, requests) in state.approvals.toSortedMap()) {
                data.writeUTF(digest)
                data.writeByte(requests.size)
                for (request in requests.sortedBy { it.operation }) {
                    data.writeUTF(request.provider)
                    data.writeUTF(request.session)
                    data.writeUTF(request.operation)
                    data.writeUTF(request.mode)
                }
            }
        }
    }

    private fun persist(write: (DataOutputStream) -> Unit) {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { data ->
            write(data)
            data.writeInt(CRC32().apply { update(bytes.toByteArray()) }.value.toInt())
        }
        require(bytes.size() <= MAX_BYTES)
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
        const val LEGACY = 1
        const val EXPIRED = 2
        const val SCOPED = 3
        const val CAMPUS = 4
        const val MAX_OWNERS = 32
        const val MAX_BYTES = 16_384L
        val hash = Regex("[0-9a-f]{64}")
    }
}
