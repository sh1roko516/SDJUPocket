package com.sh1roko.sdjupocket.dev

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal const val CHAOXING_RECORDS = "chaoxing.records.read@1"
internal val Entry.learningAdapter get() = isPage && "chaoxing.account.read" in spec.permissions
internal val Entry.learningReader get() = isPage && "chaoxing.records.read" in spec.permissions
internal val Entry.usesLearning get() = learningAdapter || learningReader

internal class LearningAccess(
    val session: String? = null,
    val renewable: Boolean = false,
    val fetchedAt: Long? = null,
    val partial: Boolean = false,
    private val approvals: Set<String> = emptySet(),
    val damaged: Boolean = false,
    val paused: Boolean = false,
) {
    fun allowed(entry: Entry) = entry.enabled && session != null && entry.digest in approvals
}

internal fun Inventory.canReadLearning(entry: Entry): Boolean {
    if (!entry.usesLearning || !learning.allowed(entry)) return false
    if (entry.learningAdapter) return true
    val source = serviceProvider(entry, CHAOXING_RECORDS) ?: return false
    return source.learningAdapter && learning.allowed(source)
}

/** A grant matches one immutable archive and a random login generation, never an account name. */
internal class LearningGrants(private val root: File) {
    private fun file(digest: String): File {
        require(digest.matches(Regex("[0-9a-f]{64}")))
        return File(root, "chaoxing-$digest")
    }

    fun read(feed: LearningFeed?, items: List<Entry>, damaged: Boolean): LearningAccess {
        if (feed == null) return LearningAccess(damaged = damaged)
        val allowed = items.filter { item ->
            if (!item.usesLearning || !item.enabled) return@filter false
            val f = file(item.digest)
            f.length() in 1..64 && f.readText() == feed.key
        }.mapTo(mutableSetOf()) { it.digest }
        return LearningAccess(feed.key, feed.renewable, feed.fetchedAt, feed.partial, allowed, paused = feed.paused)
    }

    fun grant(digest: String, session: String) {
        val pending = File(root, "chaoxing.pending")
        try {
            pending.outputStream().use {
                it.write(session.encodeToByteArray())
                it.fd.sync()
            }
            Files.move(pending.toPath(), file(digest).toPath(), StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING)
        } finally {
            pending.delete()
        }
    }

    fun forget(digest: String) {
        ChaoxingReminderStore(root).forget(digest)
        Files.deleteIfExists(file(digest).toPath())
    }
}
