package com.sh1roko.sdjupocket.dev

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
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

private const val MAX_BYTES = 256 * 1024
private const val MAX_ITEMS = 32
private val stored = Regex("[0-9a-f]{64}\\.(on|off)")

internal data class Entry(val spec: ExtensionSpec, val digest: String, val enabled: Boolean = true) {
    val isPage get() = spec.execution == "page@1"
    val isService get() = isPage || spec.execution == "service@1"
    val fileName get() = digest + if (enabled) ".on" else ".off"
}

internal class Preview private constructor(val entry: Entry, private val bytes: ByteArray) {
    fun write(file: File) = file.outputStream().use {
        it.write(bytes)
        it.fd.sync()
    }

    fun computation(config: PluginConfig): Computation {
        require(entry.spec.execution == "compute@1" && !config.damaged) { "无法运行此插件" }
        return Computation(script(), settings(config).encodeToByteArray())
    }

    fun serviceInput(config: PluginConfig, capability: String, payload: String): Computation {
        require(entry.isService && !config.damaged)
        val kind = when {
            capability.isNotEmpty() -> "call"
            entry.isPage -> "page"
            else -> "run"
        }
        val input = """{"settings":${settings(config)},"kind":"$kind","capability":${quoteJson(capability)},"payload":${quoteJson(payload)}}"""
        return Computation(script(), input.encodeToByteArray())
    }

    private fun script() = PluginArchive(bytes).files(extension = true).getValue("main.js").encodeToByteArray()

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
                require(n > 0 && n <= MAX_BYTES - out.size()) { "插件包读取失败或超过 256 KiB" }
                out.write(buffer, 0, n)
            }
            val bytes = out.toByteArray()
            val hash = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
            val spec = known?.takeIf { it.digest == hash }?.spec ?: ExtensionCodec.decode(bytes)
            return Preview(Entry(spec, hash), bytes)
        }
    }
}

internal class Inventory(
    val entries: List<Entry>,
    val damaged: List<String>,
    private val configurations: Map<String, PluginConfig> = emptyMap(),
    val needsStoreRecovery: Boolean = false,
    val school: SchoolState = SchoolState(),
) {
    val byId = entries.associateBy { it.spec.id }
    val resolution = resolve(entries)

    fun config(entry: Entry) = configurations[entry.digest] ?: PluginConfig()

    fun configurable(entry: Entry) = entry.spec.settings.isNotEmpty() ||
        entry.spec.inputs.isNotEmpty() || entry.isService || config(entry).damaged

    fun resolve(items: List<Entry>): Map<String, ExtensionResolution> {
        val available = items.associateBy { it.spec.id }
        val selections = buildMap {
            for (entry in items) {
                config(entry).sources.forEach { (key, source) ->
                    val present = available[source.id]
                    // A changed archive using the same id must be explicitly selected again.
                    put(ServiceInput(entry.spec.id, key), if (present == null || source.matches(present)) source.id else "")
                }
            }
        }
        val disabled = items.filter { !it.enabled || config(it).damaged }.mapTo(mutableSetOf()) { it.spec.id }
        return ExtensionGraph.resolve(items.map { it.spec }, disabled, selections)
    }

    fun affectedBy(entry: Entry): List<Entry> {
        val after = resolve(entries - entry)
        return entries.filter { it != entry && resolution.getValue(it.spec.id).ready && !after.getValue(it.spec.id).ready }
    }

    /** Browsing a source never executes its code. */
    fun sample(owner: Entry, capability: String, provider: Entry): String? {
        if (capability !in owner.spec.inputs || !owner.enabled || config(owner).damaged) return null
        if (owner.isService && !provider.isService) return null
        val eligible = resolution.getValue(owner.spec.id).providers[capability].orEmpty()
        return provider.spec.samples[capability]?.takeIf { provider.spec.id in eligible }
    }

    /** Discovery alone never grants access, even when only one provider is installed. */
    fun serviceProvider(owner: Entry, capability: String): Entry? {
        if (!owner.isService) return null
        val ref = config(owner).sources[capability] ?: return null
        val target = byId[ref.id] ?: return null
        return target.takeIf { ref.matches(it) && sample(owner, capability, it) != null }
    }

    fun missingSource(owner: Entry): String? = if (!owner.isService) null else
        owner.spec.inputs.keys.firstOrNull { serviceProvider(owner, it) == null }

    fun update(entry: Entry, config: PluginConfig, needsRecovery: Boolean = needsStoreRecovery) =
        Inventory(entries, damaged, configurations + (entry.digest to config), needsRecovery, school)
}

/** Private files are named only by the host. Removal and activation never rewrite package contents. */
internal class ExtensionShelf(
    private val root: File,
    adapterDigest: String? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val transport: SchoolTransport = DemoSchoolTransport,
) {
    private val files = ConfigFiles(root)
    private val store = ServiceStore(root)
    private val school = SchoolSessions(root, adapterDigest, clock)
    private var parsed = emptyMap<String, Entry>()

    // Snapshot and grant changes are serialized. Never keep the lock while awaiting a response.
    private fun invalidate() {
        revision.value++
        queries.toList().forEach { it.cancel() }
    }

    fun useAccount(account: String?) = synchronized(lock) {
        school.useAccount(account)
        invalidate()
        load()
    }

    fun allowQuery(owner: Entry, request: SessionRequest, allowed: Boolean, expectedSession: String?) =
        synchronized(lock) {
            val current = load()
            require(expectedSession != null && expectedSession == current.school.sessionId) {
                "会话已变化，请重新选择模拟账号"
            }
            require(current.byId[owner.spec.id] == owner && request in owner.spec.requests && request == enrolments) {
                "插件或请求已变化，请重新检查"
            }
            if (allowed) {
                require(current.resolution[owner.spec.id]?.ready == true &&
                    current.schoolStatus(owner) == SchoolStatus.GRANT) { "请先启用插件和内置学校适配器" }
            }
            school.allow(current.school, owner, allowed)
            invalidate()
            load()
        }

    fun snapshot(entry: Entry) = synchronized(lock) {
        val inventory = load()
        require(inventory.byId[entry.spec.id] == entry)
        val participants = inventory.schoolParticipants(entry)
        for (participant in participants) {
            when (inventory.schoolStatus(participant)) {
                SchoolStatus.READY -> Unit
                SchoolStatus.SIGN_IN -> throw SchoolFailure(SchoolError.EXPIRED)
                else -> throw SchoolFailure(SchoolError.DENIED)
            }
        }
        val account = inventory.school.account.takeIf { participants.isNotEmpty() }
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
    ): String {
        val account = session.account ?: throw SchoolFailure(SchoolError.DENIED)
        val state = session.inventory.school
        if (!state.granted(owner, request)) throw SchoolFailure(SchoolError.DENIED)
        return try {
            coroutineScope {
                val job = currentCoroutineContext().job
                synchronized(lock) {
                    if (!isCurrent(session)) throw SchoolFailure(SchoolError.DENIED)
                    queries.add(job)
                }
                try {
                    currentCoroutineContext().ensureActive()
                    val response = transport.query(account, request.operation, params)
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

    fun serviceInput(session: ServiceSnapshot, entry: Entry, capability: String, payload: String) =
        synchronized(lock) {
            check(isCurrent(session))
            require(entry.enabled && session.inventory.byId[entry.spec.id] == entry)
            val preview = File(root, entry.fileName).inputStream().use { Preview.readInstalled(it, entry) }
            require(preview.entry == entry)
            preview.serviceInput(session.inventory.config(entry), capability, payload)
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
        store.clearPlugin(entry.digest)
        invalidate()
        inventory
    }

    fun load(): Inventory = synchronized(lock) {
        check(root.isDirectory || root.mkdirs())
        val files = checkNotNull(root.listFiles()).filter { stored.matches(it.name) }.sortedBy { it.name }
        val broken = mutableListOf<String>()
        val entries = mutableListOf<Entry>()
        for (file in files) {
            val entry = try {
                file.inputStream().use { Preview.readInstalled(it, parsed[file.name]) }
                    .entry.copy(enabled = file.extension == "on")
            } catch (_: IllegalArgumentException) {
                null
            } catch (_: java.io.IOException) {
                null
            }
            if (entry == null || entry.fileName != file.name || entries.any { it.spec.id == entry.spec.id }) {
                broken += file.name
            } else {
                entries += entry
            }
        }
        parsed = entries.associateBy { it.fileName }
        Inventory(entries.sortedBy { it.spec.id }, broken, entries.associate { it.digest to this.files.read(it) },
            school = school.read())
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
        require(preview.entry.spec.id !in before.byId) { "该标识已被使用，请先移除旧包" }
        require(before.entries.size + before.damaged.size < MAX_ITEMS) { "最多保存 $MAX_ITEMS 个插件，请先移除部分插件" }
        val destination = File(root, preview.entry.fileName)
        require(!destination.exists()) { "同名文件损坏，请先清理" }
        school.forget(preview.entry.digest)
        if (preview.entry.isService) store.clearPlugin(preview.entry.digest)
        files.clear(preview.entry.digest)
        invalidate()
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
        val updated = entry.copy(enabled = !entry.enabled)
        val destination = File(root, updated.fileName)
        require(!destination.exists()) { "状态有冲突，请检查损坏的插件" }
        if (entry.enabled) {
            school.forget(entry.digest)
            invalidate()
        }
        Files.move(File(root, entry.fileName).toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
        invalidate()
        load()
    }

    fun remove(name: String) = synchronized(lock) {
        require(stored.matches(name))
        val digest = name.substringBefore('.')
        val inventory = load()
        val removed = inventory.entries.firstOrNull { it.fileName == name }
        invalidate()
        val lastCopy = !File(root, digest + if (name.endsWith(".on")) ".off" else ".on").exists()
        if (lastCopy) school.forget(digest)
        if (lastCopy && (removed == null || removed.isService)) {
            // Installing the same unverified archive later must not resurrect an execution grant.
            for (entry in inventory.entries.filter { it.isService && it != removed }) {
                val config = inventory.config(entry)
                val retained = config.sources.filterValues { it.digest != digest }
                if (retained.size != config.sources.size) files.write(entry, config.copy(sources = retained))
            }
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

    fun select(owner: Entry, capability: String, provider: Entry?) = edit(owner) { inventory, current ->
        require(capability in owner.spec.inputs) { "此服务没有注册该来源" }
        if (provider == null) return@edit current.copy(sources = current.sources - capability)
        // Re-read the actual installed provider under the same lock as the write.
        val actual = inventory.byId[provider.spec.id]
        require(actual != null && actual.digest == provider.digest &&
            inventory.sample(owner, capability, actual) != null) { "来源试读失败，已保留原选择" }
        current.copy(sources = current.sources + (capability to SourceRef(actual.spec.id, actual.digest)))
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
        val after = before.update(entry, updated)
        val changed = entry.isService && current.sources != updated.sources
        // Purge orphaned events BEFORE any new grant. This also handles a process death
        // between publishing a revocation and cleaning up its now inaccessible events.
        val granting = changed && updated.sources.any { (key, ref) -> current.sources[key] != ref }
        if (granting) store.pruneSources(entry.digest, current.sources)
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
        after
    }

    companion object {
        private val lock = Any()
        private val revision = MutableStateFlow(0L)
        private val generation get() = revision.value
        private val queries = mutableSetOf<Job>()
        val revisions = revision.asStateFlow()
    }
}
