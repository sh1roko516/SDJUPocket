package com.sh1roko.sdjupocket.dev

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

private const val DAY = 86_400_000L
private const val LAST_MILLIS = 253_402_300_799_999L
private val digest = Regex("[0-9a-f]{64}")

/** Only the host selects the notification destination. Neither account nor task IDs are stored. */
internal data class ChaoxingReminderScope(val owner: String, val reader: String, val source: String)

internal fun Inventory.chaoxingReminderScope(entry: Entry): ChaoxingReminderScope? {
    val session = learning.session?.takeIf(String::isNotBlank) ?: return null
    if (learning.paused || learning.damaged || byId[entry.spec.id] != entry ||
        !entry.learningReader || entry.learningAdapter ||
        resolution[entry.spec.id]?.ready != true || !canReadLearning(entry)) return null
    val source = serviceProvider(entry, CHAOXING_RECORDS) ?: return null
    return ChaoxingReminderScope(session.encodeToByteArray().sha256(), entry.digest, source.digest)
}

internal data class ChaoxingReminderPlan(
    val due: Map<String, Long> = emptyMap(),
    val nextAt: Long? = null,
    val visibleUntil: Long = 0,
)

/** Same open 24-hour window as the app. A wake-up always recomputes it from the local snapshot. */
internal fun chaoxingReminderPlan(feed: LearningFeed, now: Long): ChaoxingReminderPlan {
    val at = feed.fetchedAt ?: return ChaoxingReminderPlan()
    if (feed.paused || now !in 1L..LAST_MILLIS || at !in 1L..now || now - at >= DAY)
        return ChaoxingReminderPlan()
    val due = mutableMapOf<String, Long>()
    var next = at + DAY
    for (item in feed.reminders) {
        if (!digest.matches(item.key) || item.deadline <= now || item.deadline > LAST_MILLIS ||
            item.deadline - at >= 2 * DAY) continue
        val start = item.deadline - DAY + 1
        if (start > now) next = minOf(next, start)
        else due["${item.key}/${item.deadline}".encodeToByteArray().sha256()] = item.deadline
    }
    return ChaoxingReminderPlan(due, next.takeIf { it < at + DAY }, minOf(at + DAY, due.values.maxOrNull() ?: 0))
}

internal data class ChaoxingReminderState(
    val owner: String,
    val scope: ChaoxingReminderScope? = null,
    val sent: Map<String, Long> = emptyMap(),
    val checkedAt: Long = 0,
    val tap: String = "",
    val until: Long = 0,
) {
    init {
        require(scope == null || scope.owner == owner)
        require(checkedAt in 0L..LAST_MILLIS && until in 0L..LAST_MILLIS)
        require(tap.isEmpty() || (scope != null && until > checkedAt && UUID.fromString(tap).toString() == tap))
    }

    fun destination(inventory: Inventory): Entry? {
        val expected = scope ?: return null
        return inventory.entries.singleOrNull { it.digest == expected.reader }
            ?.takeIf { inventory.chaoxingReminderScope(it) == expected }
    }

    fun accepts(token: String?, now: Long) = scope != null && tap.isNotEmpty() && token == tap &&
        now >= checkedAt && now < until

    fun accepts(token: String?, now: Long, feed: LearningFeed) =
        accepts(token, now) && feed.key.encodeToByteArray().sha256() == owner &&
            chaoxingReminderPlan(feed, now).due.keys.any { it in sent }

    fun disabled() = copy(scope = null, tap = "", until = 0)

    /** One generic notice covers all newly due items. Record each stable ID and deadline once. */
    fun evaluate(feed: LearningFeed, now: Long): ChaoxingReminderCheck {
        require(scope != null && owner == feed.key.encodeToByteArray().sha256())
        if (now < checkedAt) return ChaoxingReminderCheck(copy(tap = "", until = 0), checkedAt, false)
        val plan = chaoxingReminderPlan(feed, now)
        val notify = plan.due.keys.any { it !in sent }
        // A new sync can remove the last item or shorten the validity of a visible notice.
        // Its system timeout cannot be shortened without posting it again, so retire it.
        val keep = until > now && until <= plan.visibleUntil
        val next = copy(
            sent = sent.filterValues { it > now } + plan.due,
            checkedAt = now,
            tap = when {
                notify -> UUID.randomUUID().toString()
                keep -> tap
                else -> ""
            },
            until = when {
                notify -> plan.visibleUntil
                keep -> until
                else -> 0
            },
        )
        return ChaoxingReminderCheck(next, plan.nextAt, notify)
    }
}

internal class ChaoxingReminderCheck(val state: ChaoxingReminderState, val nextAt: Long?, val post: Boolean)

/** Accessed only under the shelf lock. Revoking either grant also retires the opt-in on disk. */
internal class ChaoxingReminderStore(root: File) {
    private val file = File(root, "chaoxing-reminders-v1")
    private val pending = File(root, "chaoxing-reminders.pending")

    fun read(): ChaoxingReminderState? {
        if (!file.isFile) return null
        return try {
            require(file.length() in 1..1_000_000)
            DataInputStream(file.inputStream().buffered()).use { input ->
                fun hash() = input.readUTF().also { require(digest.matches(it)) }
                val owner = hash()
                val scope = if (input.readBoolean()) ChaoxingReminderScope(owner, hash(), hash()) else null
                val time = input.readLong()
                val tap = input.readUTF()
                val until = input.readLong()
                val count = input.readInt().also { require(it in 0..10_000) }
                val sent = buildMap {
                    repeat(count) { put(hash(), input.readLong().also { require(it in 1L..LAST_MILLIS) }) }
                }
                require(sent.size == count && input.read() == -1)
                ChaoxingReminderState(owner, scope, sent, time, tap, until)
            }
        } catch (_: java.io.EOFException) {
            null
        } catch (_: java.io.UTFDataFormatException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun save(state: ChaoxingReminderState) {
        require(state.sent.size <= 10_000)
        try {
            pending.outputStream().use { stream ->
                val out = DataOutputStream(stream.buffered())
                out.writeUTF(state.owner)
                out.writeBoolean(state.scope != null)
                state.scope?.let {
                    out.writeUTF(it.reader)
                    out.writeUTF(it.source)
                }
                out.writeLong(state.checkedAt)
                out.writeUTF(state.tap)
                out.writeLong(state.until)
                out.writeInt(state.sent.size)
                state.sent.forEach { (key, deadline) ->
                    out.writeUTF(key)
                    out.writeLong(deadline)
                }
                out.flush()
                stream.fd.sync()
            }
            Files.move(pending.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING)
        } finally {
            pending.delete()
        }
    }

    fun forget(digest: String) {
        val state = read() ?: return
        val scope = state.scope ?: return
        if (scope.reader == digest || scope.source == digest) {
            try {
                save(state.disabled())
            } catch (_: java.io.IOException) {
                clear() // Revocation must still work on a full disk.
            }
        }
    }

    fun clear() {
        Files.deleteIfExists(file.toPath())
        Files.deleteIfExists(pending.toPath())
    }
}
