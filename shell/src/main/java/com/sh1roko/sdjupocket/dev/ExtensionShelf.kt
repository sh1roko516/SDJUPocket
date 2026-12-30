package com.sh1roko.sdjupocket.dev

import com.sh1roko.sdjupocket.extensions.ExtensionCodec
import com.sh1roko.sdjupocket.extensions.PluginArchive
import com.sh1roko.sdjupocket.platform.runtime.ExtensionResolution
import com.sh1roko.sdjupocket.platform.runtime.ExtensionGraph
import com.sh1roko.sdjupocket.platform.runtime.ExtensionSpec
import com.sh1roko.sdjupocket.platform.runtime.ServiceInput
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
    val fileName get() = digest + if (enabled) ".on" else ".off"
}

internal class Preview private constructor(val entry: Entry, private val bytes: ByteArray) {
    fun write(file: File) = file.outputStream().use {
        it.write(bytes)
        it.fd.sync()
    }

    fun computation(config: PluginConfig): Computation {
        require(entry.spec.execution == "compute@1" && !config.damaged) { "无法运行此插件" }
        // Both keys and values are validated, single-line strings without control characters.
        fun quoted(text: String) = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        val settings = entry.spec.settings.joinToString(",", "{", "}") { field ->
            val value = config.value(field)
            require(field.accepts(value))
            quoted(field.key) + ":" + quoted(value)
        }
        val script = PluginArchive(bytes).files(extension = true).getValue("main.js")
        return Computation(script.encodeToByteArray(), settings.encodeToByteArray())
    }

    companion object {
        fun read(input: InputStream): Preview {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                require(n > 0 && n <= MAX_BYTES - out.size()) { "插件包读取失败或超过 256 KiB" }
                out.write(buffer, 0, n)
            }
            val bytes = out.toByteArray()
            val spec = ExtensionCodec.decode(bytes)
            val hash = MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
            return Preview(Entry(spec, hash), bytes)
        }
    }
}

internal class Inventory(
    val entries: List<Entry>,
    val damaged: List<String>,
    private val configurations: Map<String, PluginConfig> = emptyMap(),
) {
    val byId = entries.associateBy { it.spec.id }
    val resolution = resolve(entries)

    fun config(entry: Entry) = configurations[entry.digest] ?: PluginConfig()

    fun configurable(entry: Entry) = entry.spec.settings.isNotEmpty() ||
        entry.spec.inputs.isNotEmpty() || config(entry).damaged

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

    /** The only supported read in this preview is a validated static sample supplied by a provider. */
    fun sample(owner: Entry, capability: String, provider: Entry): String? {
        if (capability !in owner.spec.inputs || !owner.enabled || config(owner).damaged) return null
        val eligible = resolution.getValue(owner.spec.id).providers[capability].orEmpty()
        return provider.spec.samples[capability]?.takeIf { provider.spec.id in eligible }
    }

    fun update(entry: Entry, config: PluginConfig) =
        Inventory(entries, damaged, configurations + (entry.digest to config))
}

/** Private files are named only by the host. Removal and activation never rewrite package contents. */
internal class ExtensionShelf(private val root: File) {
    private val files = ConfigFiles(root)

    fun load(): Inventory = synchronized(lock) {
        check(root.isDirectory || root.mkdirs())
        val files = checkNotNull(root.listFiles()).filter { stored.matches(it.name) }.sortedBy { it.name }
        val broken = mutableListOf<String>()
        val entries = mutableListOf<Entry>()
        for (file in files) {
            val entry = try {
                file.inputStream().use { Preview.read(it) }.entry.copy(enabled = file.extension == "on")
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
        Inventory(entries.sortedBy { it.spec.id }, broken, entries.associate { it.digest to this.files.read(it) })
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
        files.clear(preview.entry.digest)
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
        Files.move(File(root, entry.fileName).toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
        load()
    }

    fun remove(name: String) = synchronized(lock) {
        require(stored.matches(name))
        Files.delete(File(root, name).toPath())
        val digest = name.substringBefore('.')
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
        files.write(entry, updated)
        after
    }

    private companion object { val lock = Any() }
}
