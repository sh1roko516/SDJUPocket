package com.sh1roko.sdjupocket.dev

import com.sh1roko.sdjupocket.dev.sdju.CampusConnection
import com.sh1roko.sdjupocket.dev.sdju.LoginRequired
import com.sh1roko.sdjupocket.dev.sdju.demoAcademicRecords
import com.sh1roko.sdjupocket.dev.sdju.SemesterUnavailable
import com.sh1roko.sdjupocket.extensions.ExtensionCodec
import com.sh1roko.sdjupocket.extensions.PluginArchive
import com.sh1roko.sdjupocket.platform.runtime.ExtensionResolution
import com.sh1roko.sdjupocket.platform.runtime.ExtensionGraph
import com.sh1roko.sdjupocket.platform.runtime.ExtensionSpec
import com.sh1roko.sdjupocket.platform.runtime.ServiceInput
import com.sh1roko.sdjupocket.platform.runtime.SessionRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

private const val MAX_ITEMS = 32
private val stored = Regex("p?[0-9a-f]{64}\\.(on|off)")

internal data class Entry(
    val spec: ExtensionSpec,
    val digest: String,
    val enabled: Boolean = true,
    val signer: String? = null,
) {
    val isPage get() = spec.execution == "page@1"
    val isService get() = isPage || spec.execution == "service@1"
    // Signed updates replace a stable per-id slot. Grants and storage still use the exact package digest.
    private val slot = if (signer == null) digest else "p" + spec.id.encodeToByteArray().sha256()
    val fileName get() = slot + if (enabled) ".on" else ".off"
}

internal class Preview private constructor(val entry: Entry, private val bytes: ByteArray) {
    fun write(file: File) = file.outputStream().use {
        it.write(bytes)
        it.fd.sync()
    }

    fun writeTo(out: DataOutputStream) {
        out.writeInt(bytes.size)
        out.write(bytes)
    }

    fun computation(config: PluginConfig): Computation {
        require(entry.spec.execution == "compute@1" && !config.damaged) { "无法运行此插件" }
        return Computation(script(), settings(config).encodeToByteArray())
    }

    fun serviceInput(config: PluginConfig, capability: String, payload: String, trial: Boolean = false): Computation {
        require(entry.isService && !config.damaged)
        val kind = when {
            trial -> "trial"
            capability == OVERVIEW_CAPABILITY || capability == REMINDERS_CAPABILITY -> "subscription"
            capability.isNotEmpty() -> "call"
            entry.isPage -> "page"
            else -> "run"
        }
        val input = """{"settings":${settings(config)},"kind":"$kind","capability":${quoteJson(capability)},"payload":${quoteJson(payload)}}"""
        return Computation(script(), input.encodeToByteArray())
    }

    fun backupInput(payload: String): Computation {
        require(entry.supportsBackup)
        val input = """{"settings":{},"kind":"backup","capability":"$BACKUP_CAPABILITY","payload":${quoteJson(payload)}}"""
        return Computation(script(), input.encodeToByteArray(), extendedResult = true)
    }

    private fun script(): ByteArray {
        val archive = if (entry.signer == null) bytes else SignedPages.archive(bytes)
        return PluginArchive(archive).files(extension = true).getValue("main.js").encodeToByteArray()
    }

    private fun settings(config: PluginConfig) = entry.spec.settings.joinToString(",", "{", "}") { field ->
        val value = config.value(field)
        require(field.accepts(value))
        quoteJson(field.key) + ":" + quoteJson(value)
    }

    companion object {
        fun read(input: InputStream): Preview = readInstalled(input, null)

        // Never trust a filename or mtime. Reuse parsed metadata only for byte-identical archives.
        fun readInstalled(input: InputStream, known: Entry?): Preview {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                require(n > 0 && n <= MAX_PACKAGE_BYTES - out.size()) { "插件包读取失败或超过 256 KiB" }
                out.write(buffer, 0, n)
            }
            return parse(out.toByteArray(), known)
        }

        fun parse(bytes: ByteArray, known: Entry? = null): Preview {
            require(bytes.size in 1..MAX_PACKAGE_BYTES)
            val hash = bytes.sha256()
            if (known?.digest == hash) return Preview(known.copy(enabled = true), bytes)
            val signer = if (SignedPages.matches(bytes)) SignedPages.verify(bytes) else null
            val spec = ExtensionCodec.decode(if (signer == null) bytes else SignedPages.archive(bytes))
            require(signer == null || spec.execution == "page@1")
            return Preview(Entry(spec, hash, signer = signer), bytes)
        }
    }
}

internal class Inventory(
    val entries: List<Entry>,
    val damaged: List<String>,
    private val configurations: Map<String, PluginConfig> = emptyMap(),
    val needsStoreRecovery: Boolean = false,
    val school: SchoolState = SchoolState(),
    val previous: Map<String, Entry> = emptyMap(),
    val revision: Long = ExtensionShelf.revisions.value,
    val learning: LearningAccess = LearningAccess(),
    val trialInput: ServiceInput? = null,
    private val overviewGrants: Map<String, String> = emptyMap(),
    private val surfaceGrants: SurfaceBindings = SurfaceBindings(),
) {
    val surfaces by lazy { surfaceGrants.validFor(this) }
    val overview by lazy {
        entries.filter { entry ->
            val approved = overviewGrants[entry.digest] ?: return@filter false
            overviewScope(entry) == approved
        }
    }
    val byId = entries.associateBy { it.spec.id }
    val resolution = resolve(entries)

    fun config(entry: Entry) = configurations[entry.digest] ?: PluginConfig()

    fun configurable(entry: Entry) = entry.spec.settings.isNotEmpty() ||
        entry.spec.inputs.isNotEmpty() || entry.isService || config(entry).damaged

    fun resolve(items: List<Entry>): Map<String, ExtensionResolution> {
        val available = items.associateBy { it.spec.id }
        val selections = buildMap {
            for (entry in items) {
                config(entry).bindings.forEach { (key, refs) ->
                    put(ServiceInput(entry.spec.id, key), refs.map { source ->
                        val present = available[source.id]
                        if (present == null || source.matches(present)) source.id else ""
                    })
                }
            }
        }
        val disabled = items.filter { !it.enabled || config(it).damaged }.mapTo(mutableSetOf()) { it.spec.id }
        val specs = items.map { entry ->
            val spec = entry.spec
            // Unrelated inputs may still be awaiting installation. Keep explicit dependencies
            // and the candidate's entire graph, but isolate the root to the one reviewed input.
            if (trialInput?.consumer == spec.id) spec.copy(requires = listOf(trialInput.capability)) else spec
        }
        return ExtensionGraph.resolve(specs, disabled, groups = selections)
    }

    fun affectedBy(entry: Entry): List<Entry> {
        val after = resolve(entries - entry)
        return entries.filter { it != entry && resolution.getValue(it.spec.id).ready && !after.getValue(it.spec.id).ready }
    }

    /** Browsing a source never executes its code. */
    fun sample(owner: Entry, capability: String, provider: Entry): String? {
        if (capability.hostOnly() || capability !in owner.spec.inputs || !owner.enabled || config(owner).damaged) return null
        if (owner.isService && !provider.isService) return null
        val eligible = resolution.getValue(owner.spec.id).providers[capability].orEmpty()
        return provider.spec.samples[capability]?.takeIf { provider.spec.id in eligible }
    }

    /** Discovery alone never grants access, even when only one provider is installed. */
    fun serviceProviders(owner: Entry, capability: String): List<Entry> {
        if (!owner.isService) return emptyList()
        return config(owner).bindings[capability].orEmpty().map { ref ->
            val target = byId[ref.id] ?: return emptyList()
            if (!ref.matches(target) || sample(owner, capability, target) == null) return emptyList()
            target
        }
    }

    fun serviceProvider(owner: Entry, capability: String) = serviceProviders(owner, capability).firstOrNull()

    fun missingSource(owner: Entry): String? = if (!owner.isService) null else
        owner.spec.inputs.keys.firstOrNull { serviceProviders(owner, it).isEmpty() }

    fun update(
        entry: Entry,
        config: PluginConfig,
        needsRecovery: Boolean = needsStoreRecovery,
        trial: ServiceInput? = null,
    ) = Inventory(entries, damaged, configurations + (entry.digest to config), needsRecovery, school, previous,
        learning = learning, trialInput = trial, overviewGrants = overviewGrants, surfaceGrants = surfaceGrants)
}

/** Private files are named only by the host. Removal and activation never rewrite package contents. */
internal class ExtensionShelf(
    private val root: File,
    adapterDigest: String? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val transport: SchoolTransport = DemoSchoolTransport,
    private val learning: LearningConnection? = null,
    private val campus: CampusConnection? = null,
) {
    private val grants = LearningGrants(root)
    private val cards = OverviewGrants(root)
    private val surfaces = SurfaceStore(root)
    private val files = ConfigFiles(root)
    private val store = ServiceStore(root, campus?.records)
    private val revisionsByInput = SourceRevision(root)
    private val selection = SimulatedSelection(root)
    private val school = SchoolSessions(root, adapterDigest, clock)
    private var parsed = emptyMap<String, Entry>()
    private var backups = emptyMap<String, Entry>()

    // Snapshot and grant changes are serialized. Never keep the lock while awaiting a response.
    private fun invalidate() {
        revision.value++
        queries.toList().forEach { it.cancel() }
    }

    fun allowLearning(entry: Entry, grant: Boolean, reviewed: Long) = synchronized(lock) {
        val inventory = load()
        require(generation == reviewed && inventory.byId[entry.spec.id] == entry && entry.usesLearning) {
            "插件或账号已变化，请重新检查"
        }
        if (grant) {
            require(entry.enabled && inventory.resolution[entry.spec.id]?.ready == true)
            if (entry.learningReader) require(inventory.serviceProvider(entry, CHAOXING_RECORDS)?.let {
                it.learningAdapter && inventory.learning.allowed(it)
            } == true) { "请先选择并授权学习通适配器" }
            grants.grant(entry.digest, requireNotNull(inventory.learning.session))
        } else grants.forget(entry.digest)
        invalidate()
        load()
    }

    private fun retireChaoxingReminders() {
        try {
            ChaoxingReminderStore(root).clear()
        } catch (_: java.io.IOException) {
            // The old owner can no longer match. Reminder dispatch retries cleanup on refresh.
        }
    }

    fun signOutLearning(reviewed: Long) = synchronized(lock) {
        require(generation == reviewed) { "账号已变化，请重新检查" }
        invalidate()
        requireNotNull(learning).clear()
        retireChaoxingReminders()
        // Re-login always generates a new key, even if the process dies while removing markers.
        root.listFiles()?.filter { it.name.matches(Regex("chaoxing-[0-9a-f]{64}")) }?.forEach { it.delete() }
        load()
    }

    suspend fun syncLearning(reviewed: Long, submission: LearningSubmission?): Inventory = coroutineScope {
        val connection = requireNotNull(learning)
        val job = currentCoroutineContext().job
        synchronized(lock) {
            if (generation != reviewed) throw LearningProblem("账号或插件已变化，请重新尝试")
            if (syncJob?.isActive == true) throw LearningProblem("另一窗口正在同步学习记录")
            syncJob = job
            queries.add(job)
        }
        try {
            val publish = kotlinx.coroutines.withTimeoutOrNull(60_000L) { connection.prepare(submission) }
                ?: throw LearningProblem("连接学习通超时，请稍后再试")
            synchronized(lock) {
                job.ensureActive()
                check(generation == reviewed)
                queries.remove(job)
                publish()
                invalidate()
                if (submission != null) retireChaoxingReminders()
                load()
            }
        } finally {
            synchronized(lock) {
                queries.remove(job)
                if (syncJob === job) syncJob = null
            }
        }
    }

    fun useAccount(account: String?) = synchronized(lock) {
        val old = school.read()
        school.useAccount(account)
        invalidate()
        if (old.campus) campus?.forgetLogin(requireNotNull(old.sessionId))
        load()
    }

    suspend fun loginCampus(reviewed: Long, username: String, password: String): Inventory = coroutineScope {
        val connection = requireNotNull(campus)
        val job = currentCoroutineContext().job
        synchronized(lock) {
            check(reviewed == generation)
            queries.add(job)
        }
        try {
            val publish = connection.login(username, password)
            synchronized(lock) {
                job.ensureActive()
                check(reviewed == generation)
                val old = school.read()
                store.protectExisting()
                job.ensureActive()
                val profile = revisionsByInput.campusProfile(username)
                val folder = File(root, profile)
                check(folder.isDirectory || folder.mkdirs())
                val session = java.util.UUID.randomUUID().toString()
                publish(profile, session)
                try {
                    job.ensureActive()
                    school.useCampus(profile, session)
                } catch (failure: Exception) {
                    connection.forgetLogin(session)
                    throw failure
                }
                queries.remove(job)
                invalidate()
                if (old.campus) connection.forgetLogin(requireNotNull(old.sessionId))
                load()
            }
        } finally {
            synchronized(lock) { queries.remove(job) }
        }
    }

    // Link a web session only to the active campus identity. Never replace schedule grants.
    suspend fun connectAcademic(reviewed: Long, username: String, password: String): Inventory = coroutineScope {
        val connection = requireNotNull(campus)
        val job = currentCoroutineContext().job
        val profile = revisionsByInput.campusProfile(username)
        val session = synchronized(lock) {
            check(reviewed == generation)
            val current = school.read(strict = true)
            if (!current.campus || current.account != profile) {
                throw com.sh1roko.sdjupocket.dev.sdju.LoginProblem("请使用当前校园账号的学号")
            }
            requireNotNull(current.sessionId).also { queries.add(job) }
        }
        try {
            val publish = connection.connectAcademic(username, password)
            synchronized(lock) {
                job.ensureActive()
                val current = school.read(strict = true)
                check(reviewed == generation && current.account == profile && current.sessionId == session)
                publish(profile, session)
                queries.remove(job)
                invalidate()
                load()
            }
        } finally {
            synchronized(lock) { queries.remove(job) }
        }
    }

    fun resetSelection(reviewed: Inventory) = synchronized(lock) {
        val current = load().school
        require(reviewed.revision == generation && current.sessionId == reviewed.school.sessionId &&
            !current.campus && current.activeAt(clock())) { "账号已变化，请重新确认" }
        selection.reset(requireNotNull(current.account))
        invalidate()
        load()
    }

    fun allowQuery(
        owner: Entry,
        request: SessionRequest,
        allowed: Boolean,
        expectedSession: String?,
        reviewed: Long = generation,
    ) =
        synchronized(lock) {
            val current = load()
            require(reviewed == generation && expectedSession != null && expectedSession == current.school.sessionId) {
                "会话已变化，请重新检查学校账号"
            }
            require(current.byId[owner.spec.id] == owner && request in owner.spec.requests && request in supportedSchoolRequests) {
                "插件或请求已变化，请重新检查"
            }
            if (allowed) {
                val required = if (request.mode == "action") SchoolStatus.READY else SchoolStatus.GRANT
                require(current.resolution[owner.spec.id]?.ready == true &&
                    current.schoolStatus(owner) == required) { "请先启用插件和内置学校适配器" }
            }
            school.allow(current.school, owner, request, allowed)
            invalidate()
            load()
        }

    fun subscribe(entry: Entry, enable: Boolean, reviewed: Long) = synchronized(lock) {
        val inventory = load()
        require(reviewed == generation && inventory.byId[entry.spec.id] == entry) { "插件或来源已变化，请重新确认" }
        if (enable) {
            val scope = requireNotNull(inventory.overviewScope(entry)) { "请先完成插件和来源授权" }
            cards.grant(entry, scope)
        } else cards.forget(entry.digest)
        invalidate()
        load()
    }

    fun setSurface(entry: Entry, surface: Surface, enable: Boolean, lead: Int, reviewed: Long) = synchronized(lock) {
        val inventory = load()
        require(reviewed == generation && inventory.byId[entry.spec.id] == entry) { "插件或来源已变化，请重新确认" }
        surfaces.save(inventory.surfaces.change(inventory, entry, surface, enable, lead))
        invalidate()
        load()
    }

    fun snapshot(entry: Entry, trial: SourceTrial? = null) = synchronized(lock) {
        val current = load()
        require(current.byId[entry.spec.id] == entry)
        val inventory = if (trial == null) current else {
            require(trial.owner == entry)
            current.checkTrial(trial)
            // The consumer sees only the candidate, never other inputs or saved choices.
            current.update(entry, current.config(entry).copy(
                bindings = mapOf(trial.capability to listOf(trial.provider.ref())),
            ), trial = ServiceInput(entry.spec.id, trial.capability))
        }
        val participants = inventory.schoolParticipants(entry)
        for (participant in participants) {
            when (inventory.schoolStatus(participant)) {
                SchoolStatus.READY -> Unit
                SchoolStatus.SIGN_IN -> throw SchoolFailure(SchoolError.EXPIRED)
                else -> throw SchoolFailure(SchoolError.DENIED)
            }
        }
        val account = inventory.school.account.takeIf { inventory.usesProfile(entry) }
        val records = if (entry.learningReader || (entry.learningAdapter && inventory.learning.session != null)) {
            if (!inventory.canReadLearning(entry)) throw LearningDenied()
            learning?.current()?.takeIf { it.key == inventory.learning.session } ?: throw LearningDenied()
        } else null
        ServiceSnapshot(inventory, generation, store.begin(), account, records)
    }

    // A plugin backup only reads its own partition. It needs neither school access
    // nor a configured upstream service. Login/grant changes still invalidate it.
    fun backupSession(entry: Entry, reviewed: Long, student: String): ServiceSnapshot = synchronized(lock) {
        val inventory = load()
        check(generation == reviewed && inventory.byId[entry.spec.id] == entry)
        require(entry.enabled && entry.supportsBackup && !inventory.config(entry).damaged)
        val account = inventory.school.account.takeIf { inventory.usesProfile(entry) }
        if (account?.isCampusProfile() == true) {
            if (student.isBlank() || revisionsByInput.campusProfile(student) != account) throw AccountMismatch()
        }
        ServiceSnapshot(inventory, generation, store.begin(), account)
    }

    fun isCurrent(session: ServiceSnapshot) = synchronized(lock) {
        if (session.account != null) {
            if (session.generation != generation) throw SchoolFailure(SchoolError.DENIED)
            if (!session.inventory.school.activeAt(clock())) {
                // Persist observed expiry before dismissing an in-flight request.
                school.read()
                throw SchoolFailure(SchoolError.EXPIRED)
            }
        }
        session.generation == generation
    }

    suspend fun query(
        session: ServiceSnapshot,
        owner: Entry,
        request: SessionRequest,
        params: Map<String, String>,
        cacheOnly: Boolean = false,
        subscription: Boolean = false,
    ): String {
        val demo = request == scheduleRead || request == demoAcademicRead
        if (cacheOnly && !request.campusOnly && (!demo || transport !== DemoSchoolTransport)) {
            throw SchoolFailure(SchoolError.UNAVAILABLE)
        }
        val account = session.account ?: throw SchoolFailure(SchoolError.DENIED)
        val state = session.inventory.school
        if (request.mode != "query" || !state.granted(owner, request)) throw SchoolFailure(SchoolError.DENIED)
        if (request == selectionRead) return synchronized(lock) {
            if (!isCurrent(session) || params.isNotEmpty()) throw SchoolFailure(SchoolError.DENIED)
            selection.read(account)
        }
        if (request != enrolments && !demo && !request.campusOnly) throw SchoolFailure(SchoolError.DENIED)
        return try {
            coroutineScope {
                val job = currentCoroutineContext().job
                synchronized(lock) {
                    if (!isCurrent(session)) throw SchoolFailure(SchoolError.DENIED)
                    queries.add(job)
                }
                try {
                    currentCoroutineContext().ensureActive()
                    val response = if (request == academicRead) {
                        queryCampus(session, owner, request, account, params, job, cacheOnly)
                    } else if (request == demoAcademicRead && transport === DemoSchoolTransport) {
                        try {
                            demoAcademicRecords(account, params, state.issuedAt)
                        } catch (_: IllegalArgumentException) {
                            throw SchoolFailure(SchoolError.DENIED)
                        }
                    } else if (request == jwglRead) {
                        // One term fetch includes every week. The second call can project the
                        // actual week from the first snapshot. Plugins cannot choose network policy.
                        val local = cacheOnly || subscription && session.campusRead
                        val query = if ((subscription || local) && params["refresh"] in listOf("0", "1"))
                            params + ("refresh" to if (local) "0" else "1") else params
                        queryCampus(session, owner, request, account, query, job, local).also {
                            if (subscription && !local) session.campusRead = true
                        }
                    } else transport.query(account, request.operation, params)
                    currentCoroutineContext().ensureActive()
                    if (!isCurrent(session)) throw SchoolFailure(SchoolError.DENIED)
                    response
                } finally {
                    synchronized(lock) { queries.remove(job) }
                }
            }
        } catch (cancel: CancellationException) {
            // Parent cancellation still propagates. A revoked child must not publish a result.
            currentCoroutineContext().ensureActive()
            throw SchoolFailure(SchoolError.DENIED)
        } catch (failure: SchoolFailure) {
            if (failure.reason == SchoolError.EXPIRED) synchronized(lock) {
                if (session.generation == generation && session.inventory.school.activeAt(clock())) useAccount(null)
            }
            throw failure
        }
    }

    private suspend fun queryCampus(
        session: ServiceSnapshot,
        owner: Entry,
        request: SessionRequest,
        profile: String,
        params: Map<String, String>,
        job: Job,
        cacheOnly: Boolean,
    ): String {
        val connection = campus ?: throw SchoolFailure(SchoolError.UNAVAILABLE)
        try {
            val id = requireNotNull(session.inventory.school.sessionId)
            val publish: (() -> Unit) -> Unit = { persist ->
                synchronized(lock) {
                    job.ensureActive()
                    if (!isCurrent(session)) throw SchoolFailure(SchoolError.DENIED)
                    if (!cacheOnly && session.inventory.trialInput == null) {
                        persist()
                        session.published = owner
                        campusPublications.value++
                    }
                }
            }
            return when (request) {
                academicRead -> connection.academic(profile, id, params, cacheOnly, publish)
                jwglRead -> connection.week(profile, id, params, cacheOnly, publish)
                else -> throw SchoolFailure(SchoolError.DENIED)
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (rejected: SchoolFailure) {
            throw rejected
        } catch (_: LoginRequired) {
            throw SchoolFailure(SchoolError.REAUTH)
        } catch (_: SemesterUnavailable) {
            throw SchoolFailure(SchoolError.TERM)
        } catch (_: Exception) {
            throw SchoolFailure(SchoolError.UNAVAILABLE)
        }
    }

    private fun Inventory.checkAction(owner: Entry, request: SessionRequest) {
        if (byId[owner.spec.id] != owner || !owner.isPage || resolution[owner.spec.id]?.ready != true ||
            schoolStatus(owner) != SchoolStatus.READY || !school.granted(owner, selectionRead) ||
            "school.action" !in owner.spec.permissions || request !in owner.spec.requests ||
            (request != selectionAdd && request != selectionDrop)
        ) throw SchoolFailure(SchoolError.DENIED)
    }

    fun propose(
        session: ServiceSnapshot,
        owner: Entry,
        request: SessionRequest,
        params: Map<String, String>,
    ) = synchronized(lock) {
        if (!isCurrent(session) || params.keys != setOf("id")) throw SchoolFailure(SchoolError.DENIED)
        session.inventory.checkAction(owner, request)
        val state = session.inventory.school
        val account = requireNotNull(session.account)
        val course = selection.course(params.getValue("id"))
        SchoolProposal(owner, generation, requireNotNull(state.sessionId), account, request, course,
            !state.granted(owner, request), selection.problem(account, request, course), clock())
    }

    // No plugin callback runs between host confirmation and the simulated endpoint.
    fun confirm(proposal: SchoolProposal): Inventory = synchronized(lock) {
        proposal.consume(clock())
        val current = load()
        val state = current.school
        current.checkAction(proposal.owner, proposal.request)
        require(proposal.revision == generation && state.sessionId == proposal.sessionId &&
            state.account == proposal.account && state.granted(proposal.owner, proposal.request)) {
            "插件、账号或授权已变化，请重新选择课程"
        }
        selection.apply(proposal) {
            val now = clock()
            require(proposal.fresh(now) && state.activeAt(now)) { "确认已过期，请重新选择课程" }
        }
        invalidate()
        load()
    }

    fun sourceRevision(session: ServiceSnapshot, owner: Entry, key: String) = synchronized(lock) {
        require(isCurrent(session))
        revisionsByInput.forInput(session.inventory, owner, key)
    }

    fun serviceInput(
        session: ServiceSnapshot, entry: Entry, capability: String, payload: String,
        trial: Boolean = false, backup: Boolean = false,
    ) =
        synchronized(lock) {
            check(isCurrent(session))
            require(entry.enabled && session.inventory.byId[entry.spec.id] == entry)
            val file = File(root, entry.fileName)
            val preview = if (entry.signer != null) PageSlot.read(file, entry, backups[entry.spec.id]).current
                else file.inputStream().use { Preview.readInstalled(it, entry) }
            require(preview.entry == entry)
            if (backup) preview.backupInput(payload)
            else preview.serviceInput(session.inventory.config(entry), capability, payload, trial)
        }

    fun commit(session: ServiceSnapshot, active: () -> Boolean) = synchronized(lock) {
        check(isCurrent(session) && active())
        session.tx.commit { active() && isCurrent(session) }
    }

    fun resetDamagedData() = synchronized(lock) {
        store.resetDamaged()
        invalidate()
        load()
    }

    fun clearData(entry: Entry) = synchronized(lock) {
        val inventory = load()
        require(entry.isService && inventory.byId[entry.spec.id] == entry)
        val previous = inventory.previous[entry.spec.id]
        store.clearVersions(setOfNotNull(entry.digest, previous?.digest))
        invalidate()
        load()
    }

    // Only migrate the exact examples packaged in earlier Dev builds. Never replace another same-id import.
    // Bindings and action consent belong to a version, only validated preferences may cross over.
    fun migrateScheduleExamples(asset: (String) -> Preview) = synchronized(lock) {
        val examples = listOf(
            "page.schedule" to "d7496dbc66882374d71eca90a7c76a07d388c7a5f1bd159d195715e01bc666d6",
            "page.schedule" to "90c90d1c6f8d4937937f39da8c3f0df4eb3464b0c49c9d0a9c5938550e74ff4f",
            "schedule.service" to "160f49d2949882c94f66d47b83f536a3369b0bff3e5038c4e98e1022c4f86ce5",
            "schedule.local" to "5935c5e44277f117194a60b44d3ad1536bde106d61490d5e5304befc29fdc788",
            "schedule.jwgl" to "05917bc54957eb9aabb04e871da5cbf51c9ece9039489d1049efe642e2c217b4",
            "schedule.service" to "fdf976b3d1904bb5337437e5c7479dcba74116da54255ce683675d913f6a1401",
            "page.schedule" to "e504731dac68ee25d392fbb9f0f26826cec2928e94ad738d2fbc9d3bab53bb0e",
            "schedule.service" to "deddc2d1dbaffa01eb09c8b17460c7690a81d752cd381c7948d628226884b13e",
            "page.schedule" to "b718da30aeac3b179968e3a0e925f8213cb1fd2f0678ef0127febf99230f9688",
            "schedule.local" to "7efbb8a8fd81a056f18ddc14d3d7fbef8376e05f1421db9f5fb900f820e53709",
            "schedule.service" to "2eabd33f42d833bfb05d5e7ae37d4864780cc183a68371cfae60fb366039adbd",
            "page.schedule" to "62a8f3b43f21e1c1ecc235f1250880a393d4d15ad25baeee998658f704ea1e28",
            "schedule.local" to "0b489dfd6b0b4527925a2d8f285b71ead22301c1462664d07a6397cb5707e239",
            "schedule.service" to "a2533f5d27c736dd14fdd586406cba495e92add900041c774552f23046d5c2f5",
            "page.schedule" to "be0a7dc482cf5b405860d793a4e75a64d525d03b2bee341437858d190a3ea843",
        )
        for ((id, digest) in examples) {
            val file = listOf("on", "off").map { File(root, "$digest.$it") }.singleOrNull { it.isFile } ?: continue
            val old = file.inputStream().use(Preview::read).entry
            if (old.digest != digest || old.spec.id != id) continue
            val replacement = asset(id)
            val next = replacement.entry.copy(enabled = file.extension == "on")
            require(next.spec.id == id && next.signer == null && next.digest != digest)
            val target = File(root, next.fileName)
            val entries = load().entries
            if (entries.any { it.spec.id == id && it.digest != old.digest && it.digest != next.digest }) continue
            if (!target.exists()) {
                if (File(root, next.copy(enabled = !next.enabled).fileName).exists()) continue
                val config = files.read(old, strict = true)
                // A changed default applies only to untouched settings. Preserve valid user overrides.
                if (config.damaged || config.overrides.any { (key, value) ->
                    next.spec.settings.none { it.key == key && it.accepts(value) }
                }) continue
                invalidate()
                retire(next.digest, entries)
                files.write(next, config.copy(bindings = emptyMap()))
                val pending = File(root, "upgrade.pending")
                try {
                    replacement.write(pending)
                    Files.move(pending.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
                } finally {
                    pending.delete()
                }
            } else if (target.inputStream().use(Preview::read).entry != replacement.entry) continue
            // Copy only local rules between exact bundled revisions. The transaction is retryable
            // after interrupted publication. Never copy grants, queued events, or old week caches.
            if (id == "schedule.service") store.transferRules(digest, next.digest)
            // If interrupted after publishing the replacement, finish revocation on next launch.
            invalidate()
            files.revokeSource(digest, entries)
            Files.delete(file.toPath())
            files.clear(digest)
        }
    }

    // Dev 41 shipped one unsigned preview. Only this exact local package may be retired.
    // Publish first so an interrupted upgrade can finish cleanup without re-enabling a disabled plugin.
    fun migrateChaoxing(bundled: () -> Preview) = synchronized(lock) {
        val digest = "aa0a75ce64e69f10bb0c2aa5b7a46b4d701e2db0ec9c1e96fb98b889bb27f9c1"
        val old = listOf("off", "on").map { File(root, "$digest.$it") }.singleOrNull { it.isFile }
            ?: return@synchronized
        if (old.length() !in 1..1_048_576L || old.readBytes().sha256() != digest) return@synchronized
        val replacement = bundled()
        val next = replacement.entry.copy(enabled = old.extension == "on")
        require(next.spec.id == "adapter.chaoxing" && next.learningAdapter && next.signer == null)
        val existing = load().byId[next.spec.id]
        if (existing == null) {
            val pending = File(root, "upgrade.pending")
            val target = File(root, next.fileName)
            require(!target.exists())
            try {
                replacement.write(pending)
                Files.move(pending.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } finally {
                pending.delete()
            }
        } else if (existing.digest != next.digest) return@synchronized
        Files.deleteIfExists(File(root, "study-$digest").toPath())
        Files.deleteIfExists(old.toPath())
        invalidate()
    }

    fun load(): Inventory = synchronized(lock) {
        check(root.isDirectory || root.mkdirs())
        val contents = checkNotNull(root.listFiles())
        val broken = mutableListOf<String>()
        val entries = mutableListOf<Entry>()
        val previous = mutableMapOf<String, Entry>()
        for (file in contents.filter { stored.matches(it.name) }.sortedBy { it.name }) {
            val active = parsed[file.name]
            var old: Entry? = null
            val entry = try {
                val preview = if (file.name.startsWith('p')) {
                    val slot = PageSlot.read(file, active, backups[active?.spec?.id])
                    old = slot.previous?.entry
                    slot.current
                } else file.inputStream().use { Preview.readInstalled(it, active) }
                preview.entry.copy(enabled = file.extension == "on")
            } catch (_: IllegalArgumentException) {
                null
            } catch (_: java.io.IOException) {
                null
            }
            if (entry == null || entry.fileName != file.name || entries.any { it.spec.id == entry.spec.id }) {
                broken += file.name
            } else {
                entries += entry
                old?.let { previous[entry.spec.id] = it }
            }
        }
        parsed = entries.associateBy { it.fileName }
        backups = previous
        var damagedStore = false
        // A stable slot name does not encode its package digests. Track both to reclaim orphaned
        // data even if the rollback copy becomes corrupt. Never prune on uncertain I/O.
        val markers = contents.filter { retirement.matches(it.name) }
        if (broken.none { it.startsWith('p') }) for ((digest, records) in markers.groupBy { it.name.substringAfter('-') }) {
            val activeNow = entries.any { it.digest == digest }
            val keep = previous.values.firstOrNull { it.digest == digest }
            val orphaned = !activeNow && keep == null
            val pending = records.firstOrNull { it.name.startsWith("retire-") }
            if (!orphaned && pending == null) continue
            try {
                if (!activeNow) retire(digest, entries, keep)
                if (orphaned) records.forEach { it.delete() } else pending?.delete()
            } catch (_: ServiceStore.Damaged) {
                damagedStore = true
            } catch (_: java.io.IOException) {
                // Permissions are digest-bound. Retry cleanup on the next load before any reuse.
            }
        }
        val markersByOwner = cards.read(contents)
        val storedSurfaces = surfaces.read()
        Inventory(entries.sortedBy { it.spec.id }, broken, entries.associate { it.digest to files.read(it) },
            needsStoreRecovery = damagedStore, school = school.read(), previous = previous,
            learning = grants.read(learning?.current(), entries, learning?.damaged() == true),
            overviewGrants = markersByOwner, surfaceGrants = storedSurfaces,
        ).also {
            if (markersByOwner.isNotEmpty()) cards.reconcile(markersByOwner, it.overview)
            if (storedSurfaces != it.surfaces) surfaces.save(it.surfaces)
        }
    }

    // Clear grants in both directions. A rollback restores preferences and records, never a session
    // grant, provider binding or queued event. Retry after process death using a digest-only marker.
    private fun retire(digest: String, entries: List<Entry>, keep: Entry? = null) {
        cards.forget(digest)
        grants.forget(digest)
        school.forget(digest, strict = true)
        files.revokeSource(digest, entries)
        if (keep != null) {
            val config = files.read(keep, strict = true)
            if (config.bindings.isNotEmpty()) files.write(keep, config.copy(bindings = emptyMap()))
        } else files.clear(digest)
        store.clearVersions(setOf(digest), eventsOnly = keep != null)
    }

    private fun prepareNew(entry: Entry, inventory: Inventory) {
        retire(entry.digest, inventory.entries)
        val marker = File(root, "record-" + entry.digest)
        if (!marker.exists()) check(marker.createNewFile())
    }

    private fun markRetired(entry: Entry) {
        val marker = File(root, "retire-" + entry.digest)
        if (!marker.exists()) check(marker.createNewFile())
    }

    fun update(expected: Entry, candidate: Preview, reviewed: Long = generation): Inventory = synchronized(lock) {
        require(reviewed == generation) { "插件或授权已变化，请重新确认" }
        val inventory = load()
        val old = inventory.byId[expected.spec.id]
        require(old == expected) { "已安装版本发生变化，请重新导入" }
        expected.updateBlocker(candidate.entry)?.let { throw IllegalArgumentException(it) }
        val file = File(root, expected.fileName)
        val slot = PageSlot.read(file)
        require(slot.current.entry == expected.copy(enabled = true))
        PageSlot(candidate, slot.current).publish(root, file) {
            // Never inherit permissions or data from an earlier, uninstalled copy of these bytes.
            prepareNew(candidate.entry, inventory)
            slot.previous?.let { markRetired(it.entry) }
            markRetired(expected)
        }
        invalidate()
        load()
    }

    fun rollback(expected: Entry, previous: Entry, reviewed: Long = generation): Inventory = synchronized(lock) {
        require(reviewed == generation) { "插件或授权已变化，请重新确认" }
        val inventory = load()
        require(inventory.byId[expected.spec.id] == expected && inventory.previous[expected.spec.id] == previous) {
            "回退版本已变化，请重新打开详情"
        }
        val file = File(root, expected.fileName)
        val slot = PageSlot.read(file)
        val old = requireNotNull(slot.previous) { "上一版本已损坏，保留当前版本" }
        require(slot.current.entry == expected.copy(enabled = true) && old.entry == previous)
        PageSlot(old).publish(root, file) {
            retire(previous.digest, inventory.entries, previous)
            markRetired(expected)
        }
        invalidate()
        load()
    }

    /** A preview, stale selection or old-format archive never becomes an execution request. */
    fun prepare(entry: Entry): Computation = synchronized(lock) {
        require(entry.enabled && entry.spec.execution == "compute@1") { "请先启用可计算的插件" }
        val installed = File(root, entry.fileName).inputStream().use(Preview::read)
        require(installed.entry == entry) { "插件内容已变化，请重新检查" }
        installed.computation(files.read(entry))
    }

    fun install(preview: Preview) = synchronized(lock) {
        val before = load()
        require(preview.entry.spec.id !in before.byId) { "安装状态已变化，请重新导入并核对版本" }
        require(before.entries.size + before.damaged.size < MAX_ITEMS) { "最多保存 $MAX_ITEMS 个插件，请先移除部分插件" }
        val destination = File(root, preview.entry.fileName)
        require(!destination.exists()) { "同名文件损坏，请先清理" }
        if (preview.entry.signer != null) {
            require(!File(root, preview.entry.copy(enabled = false).fileName).exists()) { "存在冲突的插件文件" }
            PageSlot(preview).publish(root, destination) { prepareNew(preview.entry, before) }
            invalidate()
            return@synchronized load()
        }
        invalidate()
        // A previously damaged consumer may have missed cleanup when this binary was removed.
        // Reinstallation, even of the same bytes, must never restore an execution grant.
        if (preview.entry.isService) retire(preview.entry.digest, before.entries)
        else files.clear(preview.entry.digest)
        val temp = File(root, "import.pending")
        try {
            preview.write(temp)
            Files.move(temp.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } finally {
            temp.delete()
        }
        load()
    }

    fun toggle(entry: Entry) = synchronized(lock) {
        require(load().byId[entry.spec.id] == entry) { "插件已变化，请重新打开" }
        val updated = entry.copy(enabled = !entry.enabled)
        val destination = File(root, updated.fileName)
        require(!destination.exists()) { "状态有冲突，请检查损坏的插件" }
        if (entry.enabled) {
            grants.forget(entry.digest)
            school.forget(entry.digest)
            invalidate()
        }
        Files.move(File(root, entry.fileName).toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
        invalidate()
        load()
    }

    fun remove(name: String, expected: Entry? = null, reviewed: Long = generation) = synchronized(lock) {
        require(reviewed == generation) { "插件或授权已变化，请重新确认" }
        require(stored.matches(name))
        val digest = name.substringBefore('.')
        val inventory = load()
        val removed = inventory.entries.firstOrNull { it.fileName == name }
        if (expected != null || name.startsWith('p')) {
            require(removed == expected) { "插件已变化，请重新核对要卸载的版本" }
        }
        if (name.startsWith('p')) {
            if (removed != null) {
                markRetired(removed)
                inventory.previous[removed.spec.id]?.let(::markRetired)
            }
            Files.delete(File(root, name).toPath())
            invalidate()
            return@synchronized load()
        }
        invalidate()
        val lastCopy = !File(root, digest + if (name.endsWith(".on")) ".off" else ".on").exists()
        if (lastCopy) {
            grants.forget(digest)
            school.forget(digest)
        }
        if (lastCopy && (removed == null || removed.isService)) {
            // Installing the same unverified archive later must not resurrect an execution grant.
            files.revokeSource(digest, inventory.entries)
            store.clearPlugin(digest)
        }
        Files.delete(File(root, name).toPath())
        // A damaged duplicate with the other activation suffix may share a live configuration.
        if (!File(root, "$digest.on").exists() && !File(root, "$digest.off").exists()) {
            files.clear(digest)
        }
        load()
    }

    fun setValue(entry: Entry, key: String, value: String) = edit(entry) { _, current ->
        val field = entry.spec.settings.single { it.key == key }
        current.withValue(field, value)
    }

    fun reset(entry: Entry) = edit(entry, reset = true) { _, current ->
        if (current.damaged) PluginConfig() else current.copy(overrides = emptyMap())
    }

    fun acceptTrial(receipt: TrialReceipt, append: Boolean, actions: Boolean = false) = edit(receipt.trial.owner) { inventory, config ->
        val trial = receipt.trial
        inventory.checkTrial(trial)
        val key = trial.capability
        require(!actions || trial.owner.canSendActionsTo(trial.provider))
        val ref = trial.provider.ref().copy(actions = actions)
        val refs = if (append) {
            require(trial.owner.spec.sourceModes[key] == "multiple")
            require(!inventory.conflictingSchoolSources(trial.owner, key, trial.provider)) {
                "真实教务与示例课表学期不同，请替换原来源"
            }
            val previous = config.bindings[key].orEmpty()
            require(previous.size < SOURCE_LIMIT && previous.none { it.id == trial.provider.spec.id })
            previous + ref
        } else listOf(ref)
        val updated = config.bind(key, refs)
        val projected = inventory.update(trial.owner, updated)
        require(projected.serviceProviders(trial.owner, key).size == refs.size) { "请先处理已失效的来源" }
        updated
    }

    fun allowActions(owner: Entry, key: String, provider: Entry, grant: Boolean, reviewed: Long) =
        edit(owner) { inventory, config ->
            require(inventory.revision == reviewed && inventory.byId[provider.spec.id] == provider &&
                key in owner.spec.sourceModes && owner.canSendActionsTo(provider))
            val active = config.bindings.getValue(key)
            require(active.any { it.matches(provider) })
            config.bind(key, active.map { if (it.matches(provider)) it.copy(actions = grant) else it })
        }

    /** A reorder or a revocation can never introduce a new grant. */
    fun reviseSources(owner: Entry, key: String, refs: List<SourceRef>, reviewed: Long) =
        edit(owner) { inventory, config ->
            require(inventory.revision == reviewed && key in owner.spec.sourceModes) { "配置已变化，请重新选择" }
            val active = config.bindings[key].orEmpty()
            require(refs.distinct().size == refs.size && active.containsAll(refs))
            config.bind(key, refs.toList())
        }

    fun select(owner: Entry, capability: String, provider: Entry?, reviewed: Long = generation) = edit(owner) { inventory, current ->
        require(inventory.revision == reviewed) { "配置已变化，请重新选择" }
        require(capability in owner.spec.inputs) { "此服务没有注册该来源" }
        require(capability !in owner.spec.sourceModes) { "请先试读候选来源" }
        if (provider == null) return@edit current.bind(capability, emptyList())
        // Re-read the actual installed provider under the same lock as the write.
        val actual = inventory.byId[provider.spec.id]
        require(actual != null && actual.digest == provider.digest &&
            inventory.sample(owner, capability, actual) != null) { "来源试读失败，已保留原选择" }
        current.bind(capability, listOf(SourceRef(actual.spec.id, actual.digest)))
    }

    private fun edit(
        entry: Entry,
        reset: Boolean = false,
        change: (Inventory, PluginConfig) -> PluginConfig,
    ): Inventory = synchronized(lock) {
        val before = load()
        require(before.byId[entry.spec.id] == entry) { "插件已变化，请重新打开" }
        val current = before.config(entry)
        require(reset || !current.damaged) { "插件设置已损坏，请先重置" }
        val updated = change(before, current)
        val changed = entry.isService && current.bindings != updated.bindings
        // Purge orphaned events BEFORE any new grant. This also handles a process death
        // between publishing a revocation and cleaning up its now inaccessible events.
        val granting = changed && updated.bindings.any { (key, refs) -> current.bindings[key] != refs }
        if (granting) store.pruneSources(entry.digest, current.sources)
        if (changed && entry.learningReader) grants.forget(entry.digest)
        files.write(entry, updated)
        invalidate()
        if (changed || entry.isService && current.damaged) {
            try {
                store.pruneSources(entry.digest, updated.sources, invalidate = true)
            } catch (_: ServiceStore.Damaged) {
                // Revocation must not require erasing other plugins' records first.
                return@synchronized before.update(entry, updated, needsRecovery = true)
            } catch (_: java.io.IOException) {
                // The binding is already committed. Retry cleanup before any later grant.
            }
        }
        if (changed && (entry.learningReader || before.overview.isNotEmpty() || !before.surfaces.empty)) load()
        else before.update(entry, updated)
    }

    companion object {
        private val retirement = Regex("(?:retire|record)-[0-9a-f]{64}")
        private val lock = Any()
        internal fun <T> withShelfLock(block: () -> T): T = synchronized(lock, block)
        private val revision = MutableStateFlow(0L)
        private val generation get() = revision.value
        private val queries = mutableSetOf<Job>()
        private var syncJob: Job? = null
        val revisions = revision.asStateFlow()
        private val campusPublications = MutableStateFlow(0L)
        val campusChanges = campusPublications.asStateFlow()
    }
}
