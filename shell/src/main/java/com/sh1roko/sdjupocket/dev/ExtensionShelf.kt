package com.sh1roko.sdjupocket.dev

import com.sh1roko.sdjupocket.extensions.ExtensionCodec
import com.sh1roko.sdjupocket.platform.runtime.ExtensionGraph
import com.sh1roko.sdjupocket.platform.runtime.ExtensionSpec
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

internal class Inventory(val entries: List<Entry>, val damaged: List<String>) {
    val byId = entries.associateBy { it.spec.id }
    val resolution = resolve(entries)

    fun resolve(items: List<Entry>) = ExtensionGraph.resolve(
        items.map { it.spec }, items.filterNot { it.enabled }.mapTo(mutableSetOf()) { it.spec.id },
    )

    fun affectedBy(entry: Entry): List<Entry> {
        val after = resolve(entries - entry)
        return entries.filter { it != entry && resolution.getValue(it.spec.id).ready && !after.getValue(it.spec.id).ready }
    }
}

/** Private files are named only by the host. Removal and activation never rewrite package contents. */
internal class ExtensionShelf(private val root: File) {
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
        Inventory(entries.sortedBy { it.spec.id }, broken)
    }

    fun install(preview: Preview) = synchronized(lock) {
        val before = load()
        require(preview.entry.spec.id !in before.byId) { "该标识已被使用，请先移除旧包" }
        require(before.entries.size + before.damaged.size < MAX_ITEMS) { "最多保存 $MAX_ITEMS 个插件，请先移除部分插件" }
        val destination = File(root, preview.entry.fileName)
        require(!destination.exists()) { "同名文件损坏，请先清理" }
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
        load()
    }

    private companion object { val lock = Any() }
}
