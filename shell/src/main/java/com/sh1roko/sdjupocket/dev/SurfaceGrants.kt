package com.sh1roko.sdjupocket.dev

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

internal const val REMINDERS_CAPABILITY = "local.reminders@1"
internal val Entry.supportsReminders get() = isService && REMINDERS_CAPABILITY in spec.samples
internal val leadOptions = listOf(5, 10, 15, 30)
internal const val MAX_REMINDER_SOURCES = 4

internal enum class Surface { WIDGET, REMINDERS }

// Random navigation handles are rotated on every new consent. No course, user or plugin
// payload belongs in an Intent or in the grant file.
internal data class SurfaceGrant(
    val owner: String, val scope: String, val lead: Int, val ticket: String = UUID.randomUUID().toString(),
)

internal data class SurfaceBindings(
    val widget: SurfaceGrant? = null,
    val reminders: Map<String, SurfaceGrant> = emptyMap(),
) {
    val empty get() = widget == null && reminders.isEmpty()
    fun grant(surface: Surface, digest: String) = when (surface) {
        Surface.WIDGET -> widget?.takeIf { it.owner == digest }
        Surface.REMINDERS -> reminders[digest]
    }

    fun validFor(inventory: Inventory): SurfaceBindings {
        if (empty) return this
        fun valid(grant: SurfaceGrant, surface: Surface): Boolean {
            val entry = inventory.entries.firstOrNull { it.digest == grant.owner } ?: return false
            return inventory.surfaceScope(entry, surface) == grant.scope
        }
        return SurfaceBindings(widget?.takeIf { valid(it, Surface.WIDGET) },
            reminders.filterValues { valid(it, Surface.REMINDERS) })
    }

    fun change(inventory: Inventory, entry: Entry, surface: Surface, enable: Boolean, lead: Int): SurfaceBindings {
        val digest = entry.digest
        val previous = grant(surface, digest)
        if (!enable && previous == null) return this
        val next = if (enable) {
            val scope = requireNotNull(inventory.surfaceScope(entry, surface)) { "请先完成插件和来源授权" }
            val minutes = if (surface == Surface.WIDGET) 0 else lead.also { require(it in leadOptions) }
            previous?.takeIf { it.scope == scope }?.copy(lead = minutes) ?: SurfaceGrant(digest, scope, minutes)
        } else null
        return when (surface) {
            Surface.WIDGET -> copy(widget = next)
            Surface.REMINDERS -> {
                val updated = if (next == null) reminders - digest else reminders + (digest to next)
                require(updated.size <= MAX_REMINDER_SOURCES) { "最多开启 4 个插件的提醒，请先关闭一个" }
                copy(reminders = updated)
            }
        }
    }
}

internal fun Inventory.surfaceScope(entry: Entry, surface: Surface): String? {
    if (surface == Surface.WIDGET && !entry.supportsOverview ||
        surface == Surface.REMINDERS && !entry.supportsReminders) return null
    return subscriptionScope(entry, surface.name)
}

internal fun atomicWrite(file: File, block: (DataOutputStream) -> Unit) {
    val pending = File(file.parentFile, file.name + ".pending")
    try {
        pending.outputStream().use { stream ->
            block(DataOutputStream(stream))
            stream.fd.sync()
        }
        Files.move(pending.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally {
        pending.delete()
    }
}

/** Reads and writes run under the shelf lock. A damaged record never grants access. */
internal class SurfaceStore(root: File) {
    private val file = File(root, "surfaces-v1")
    private val digest = Regex("[a-f0-9]{64}")

    fun read(): SurfaceBindings {
        if (!file.isFile) return SurfaceBindings()
        return try {
            require(file.length() in 1..2048)
            DataInputStream(file.inputStream().buffered()).use { input ->
                fun grant(widget: Boolean): SurfaceGrant {
                    val owner = input.readUTF().also { require(digest.matches(it)) }
                    val scope = input.readUTF().also { require(digest.matches(it)) }
                    val minutes = input.readInt().also { require(if (widget) it == 0 else it in leadOptions) }
                    val ticket = input.readUTF().also { require(UUID.fromString(it).toString() == it) }
                    return SurfaceGrant(owner, scope, minutes, ticket)
                }
                val widget = when (input.readUnsignedByte()) {
                    0 -> null
                    1 -> grant(true)
                    else -> throw IllegalArgumentException()
                }
                val count = input.readUnsignedByte().also { require(it <= MAX_REMINDER_SOURCES) }
                val reminders = List(count) { grant(false) }.associateBy { it.owner }
                require(reminders.size == count && input.read() == -1)
                SurfaceBindings(widget, reminders)
            }
        } catch (_: IOException) {
            SurfaceBindings()
        } catch (_: IllegalArgumentException) {
            SurfaceBindings()
        }
    }

    fun save(bindings: SurfaceBindings) {
        if (bindings.empty) {
            Files.deleteIfExists(file.toPath())
            return
        }
        atomicWrite(file) { output ->
            fun write(grant: SurfaceGrant) {
                output.writeUTF(grant.owner)
                output.writeUTF(grant.scope)
                output.writeInt(grant.lead)
                output.writeUTF(grant.ticket)
            }
            output.writeBoolean(bindings.widget != null)
            bindings.widget?.let(::write)
            output.writeByte(bindings.reminders.size)
            bindings.reminders.values.forEach(::write)
        }
    }
}
