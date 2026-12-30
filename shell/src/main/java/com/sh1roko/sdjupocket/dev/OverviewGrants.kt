package com.sh1roko.sdjupocket.dev

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal const val OVERVIEW_CAPABILITY = "local.overview@1"
internal val Entry.supportsOverview get() = isService && OVERVIEW_CAPABILITY in spec.samples
internal fun String.hostOnly() = this == BACKUP_CAPABILITY || this == OVERVIEW_CAPABILITY || this == REMINDERS_CAPABILITY

internal fun Inventory.overviewBlocker(entry: Entry): String? = when {
    (!entry.supportsOverview && !entry.supportsReminders) || !entry.enabled || byId[entry.spec.id] != entry -> "请先安装并启用插件"
    config(entry).damaged -> "请先重置损坏的插件设置"
    sourceGap(entry) != null -> "请先选择并授权服务来源"
    resolution[entry.spec.id]?.ready != true -> "请先补齐插件依赖"
    pendingSchoolPlugin(entry) != null -> "请先登录并完成学校授权"
    entry.usesLearning && !canReadLearning(entry) -> "请先登录并授权学习记录"
    else -> null
}

// A grant follows the exact consumer, its selected read graph and the current login.
// No username, course, preference or credential is saved in the marker. Reordering providers
// changes the effective source; granting local edits does not widen subscription access.
internal fun Inventory.overviewScope(owner: Entry): String? =
    if (owner.supportsOverview) subscriptionScope(owner, OVERVIEW_CAPABILITY) else null

internal fun Inventory.subscriptionScope(owner: Entry, purpose: String): String? {
    if (overviewBlocker(owner) != null) return null
    return buildString {
        appendLine(purpose)
        if (usesProfile(owner)) appendLine("school/" + (school.sessionId ?: "guest"))
        if (owner.usesLearning) appendLine("learning/" + learning.session)
        for (entry in serviceChain(owner)) {
            appendLine(entry.digest)
            for (name in entry.spec.inputs.keys.sorted()) {
                appendLine(name)
                serviceProviders(entry, name).forEach { appendLine(it.digest) }
            }
            for (id in entry.spec.dependencies.keys.sorted()) appendLine(byId[id]?.digest)
        }
    }.encodeToByteArray().sha256()
}

/** Only accessed under ExtensionShelf's lock. Scope changes require new user consent. */
internal class OverviewGrants(private val root: File) {
    private val name = Regex("overview-[a-f0-9]{64}")
    private fun file(digest: String) = File(root, "overview-$digest").also { require(name.matches(it.name)) }

    fun read(contents: Array<File>): Map<String, String> = buildMap {
        for (file in contents) if (name.matches(file.name) && file.length() == 64L) {
            put(file.name.removePrefix("overview-"), file.readText())
        }
    }

    fun reconcile(markers: Map<String, String>, active: List<Entry>) {
        for (digest in markers.keys) if (active.none { it.digest == digest }) forget(digest)
    }

    fun forget(digest: String) {
        Files.deleteIfExists(file(digest).toPath())
    }

    fun grant(entry: Entry, scope: String) {
        val pending = File(root, "overview.pending")
        try {
            pending.outputStream().use {
                it.write(scope.encodeToByteArray())
                it.fd.sync()
            }
            Files.move(pending.toPath(), file(entry.digest).toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            pending.delete()
        }
    }
}
