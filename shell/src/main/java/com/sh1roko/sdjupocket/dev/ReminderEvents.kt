package com.sh1roko.sdjupocket.dev

import com.sh1roko.sdjupocket.extensions.PluginJson
import com.sh1roko.sdjupocket.extensions.PluginObject
import com.sh1roko.sdjupocket.platform.runtime.validExtensionLabel
import java.io.DataInputStream
import java.io.File
import java.nio.file.Files

private val eventId = Regex("[a-zA-Z0-9_.:-]{1,72}")
private const val DAY_MS = 86_400_000L
private const val MAX_TIME = 253_402_300_799_999L
private const val MAX_SENT = 64

internal data class ReminderEvent(val id: String, val at: Long, val title: String, val detail: String?) {
    val key get() = "$id/$at".encodeToByteArray().sha256()
}

/** Check untrusted plugin output independently of the SDK. */
internal fun parseReminders(raw: String, now: Long): List<ReminderEvent> {
    require(now in 1..MAX_TIME && raw.length <= 4096 && raw.encodeToByteArray().size <= 4096)
    val root = PluginJson(raw, maxStringLength = 72).parse(allowLong = true)
    root.only("events")
    val input = root.list("events")
    require(input.size <= 10)
    val seen = mutableSetOf<String>()
    return input.map {
        require(it is PluginObject)
        it.only("id", "at", "title", "detail")
        val id = it.string("id")
        require(eventId.matches(id) && seen.add(id))
        val at = it.long("at")
        require(at > now && at <= now + DAY_MS && at <= MAX_TIME)
        val title = it.string("title")
        val detail = if ("detail" in it) it.string("detail") else null
        require(validExtensionLabel(title, 64) && (detail == null || validExtensionLabel(detail, 72)))
        ReminderEvent(id, at, title, detail)
    }.sortedBy { it.at }
}

internal data class ReminderPlan(
    val due: List<ReminderEvent>,
    val next: Long?,
    val sent: Map<String, Long>,
)

/** A late wake-up may still notify before class. Never send a catch-up after the start.
 * Limit the number of distinct claims per subscription, including plugins that vary IDs. */
internal fun planReminders(
    events: List<ReminderEvent>, lead: Int, now: Long, sent: Map<String, Long>,
): ReminderPlan {
    require(lead in leadOptions)
    val active = sent.filterValues { it > now && it <= now + DAY_MS }.toMutableMap()
    val due = mutableListOf<ReminderEvent>()
    var next: Long? = null
    for (event in events) {
        if (event.at <= now || event.at > now + DAY_MS || event.key in active) continue
        val start = event.at - lead * 60_000L
        if (start > now) {
            next = minOf(next ?: start, start)
        } else if (active.size < MAX_SENT) {
            due.add(event)
            active[event.key] = event.at
        }
    }
    return ReminderPlan(due, next, active)
}

/** Written only under the shelf lock. No plugin strings or account identifiers on disk. */
internal class ReminderReceipts(private val root: File) {
    private val name = Regex("sent-[0-9a-f-]{36}")
    private fun file(grant: SurfaceGrant) =
        File(root, "sent-" + grant.ticket).also { require(name.matches(it.name)) }

    fun prune(bindings: SurfaceBindings) {
        val keep = bindings.reminders.values.map { file(it).name }.toSet()
        root.listFiles()?.filter { name.matches(it.name) && it.name !in keep }?.forEach { it.delete() }
    }

    fun read(grant: SurfaceGrant): Map<String, Long> = try {
        decode(file(grant))
    } catch (_: IllegalArgumentException) {
        emptyMap()
    } catch (_: java.io.EOFException) {
        emptyMap()
    } catch (_: java.io.UTFDataFormatException) {
        emptyMap()
    }

    private fun decode(file: File): Map<String, Long> {
        if (!file.exists()) return emptyMap()
        require(file.length() in 1..(1 + MAX_SENT * 74))
        return DataInputStream(file.inputStream().buffered()).use { input ->
            val count = input.readUnsignedByte().also { require(it <= MAX_SENT) }
            buildMap {
                repeat(count) {
                    val key = input.readUTF().also { require(it.matches(Regex("[0-9a-f]{64}"))) }
                    put(key, input.readLong())
                }
                require(size == count && input.read() == -1)
            }
        }
    }

    fun save(grant: SurfaceGrant, records: Map<String, Long>) {
        require(records.size <= MAX_SENT)
        if (records.isEmpty()) Files.deleteIfExists(file(grant).toPath())
        else atomicWrite(file(grant)) { out ->
            out.writeByte(records.size)
            records.forEach { (key, at) -> out.writeUTF(key); out.writeLong(at) }
        }
    }
}
