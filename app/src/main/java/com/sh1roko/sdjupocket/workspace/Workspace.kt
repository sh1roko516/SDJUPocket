package com.sh1roko.sdjupocket.workspace

import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.data.local.OverviewLayout
import com.sh1roko.sdjupocket.data.local.OverviewOptions
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import java.util.UUID

// The complete catalog supplies stable IDs even when a module is temporarily unavailable.
// Rendering and navigation must still go through the current activation snapshot.
private val catalog = ModuleSnapshot()
private val defaultTabs = catalog.tabs.map { it.id }
private val cardTypes = OverviewItem.entries.associateBy(catalog::cardId)
private val contribution = Regex("""[a-z][a-z0-9]*(?:\.[a-z][a-z0-9]*)+/[a-z][a-z0-9]*(?:[.-][a-z0-9]+)*""")
private val uuid = Regex("[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}")

private fun validId(id: String) = id.length <= 96 && contribution.matches(id)
private val pluginCard = Regex("""[a-z][a-z0-9]*(?:\.[a-z][a-z0-9]*)+/[a-z][a-z0-9_-]{0,47}""")
private fun validCard(id: String) = validId(id) || (id.substringBefore('/').length <= 96 &&
    !id.startsWith("host.") && !id.startsWith("official.") && pluginCard.matches(id))
private fun newId() = UUID.randomUUID().toString()
private fun migrationId(key: String) = UUID.nameUUIDFromBytes("sdjupocket/workspace/v1/$key".toByteArray()).toString()

internal data class WorkspaceCard(
    val instance: String,
    val type: String,
    val visible: Boolean = true,
    val options: OverviewOptions = OverviewOptions(),
    val offset: Int = 0,
    val configVersion: Int = VERSION,
) {
    val supported: Boolean get() = configVersion == VERSION
    val item: OverviewItem? get() = cardTypes[type]

    fun available(modules: ModuleSnapshot, installed: Set<String>): Boolean =
        supported && (modules.resolveCard(type) != null || type in installed)

    fun validate() {
        require(uuid.matches(instance) && validCard(type))
        val kind = item
        require(configVersion > 0 && (kind == null || configVersion == VERSION))
        require(offset == 0 || (kind == OverviewItem.Schedule && offset == 1))
        require(OverviewItem.entries.none { it != kind && options.customized(it) })
    }

    companion object {
        const val VERSION = 1

        fun create(item: OverviewItem, offset: Int = 0) =
            WorkspaceCard(newId(), catalog.cardId(item), offset = offset).also { it.validate() }
    }
}

internal data class Workspace(
    val id: String,
    val name: String,
    val revision: Long = 1,
    val tabs: List<String> = defaultTabs,
    val cards: List<WorkspaceCard> = emptyList(),
    val actions: List<String> = emptyList(),
    val start: String = HOME,
) {
    fun usesPlugins(): Boolean = cards.any { it.visible && it.supported && it.item == null } ||
        actions.any { it.substringAfter('/').startsWith("page.") }

    fun availableTabs(modules: ModuleSnapshot): List<String> = tabs.filter(modules::allowsTab)

    fun safeStart(modules: ModuleSnapshot): String =
        start.takeIf { it in tabs && modules.allowsTab(it) } ?: HOME

    fun missing(
        modules: ModuleSnapshot,
        installed: Set<String> = emptySet(),
        pages: Set<String> = emptySet(),
    ): List<String> = buildSet {
        addAll(tabs.filterNot(modules::allowsTab))
        cards.filterNot { it.available(modules, installed) }.forEach { add(it.type) }
        addAll(actions.filter { modules.resolveAction(it) == null && it !in pages })
    }.toList()

    fun duplicate(name: String): Workspace = copy(
        id = newId(), name = name, revision = 1,
        cards = cards.map { it.copy(instance = newId()) },
    )

    fun validate(modules: ModuleSnapshot? = null) {
        require(uuid.matches(id) && revision in 1 until Long.MAX_VALUE)
        require(name.isNotBlank() && name.length <= MAX_NAME_LENGTH && name == name.trim())
        require(name.none { it.isISOControl() || it in '\u2028'..'\u202e' || it in '\u2066'..'\u2069' })
        require(name.toByteArray().toString(Charsets.UTF_8) == name)
        require(tabs.size in 2..MAX_TABS && tabs.size == tabs.toSet().size)
        require(HOME in tabs && MORE in tabs && tabs.all { it == HOME || it == MORE || validId(it) })
        require(start in tabs && modules?.allowsTab(start) != false)
        require(actions.size <= MAX_ACTIONS && actions.size == actions.toSet().size && actions.all(::validId))
        require(cards.size <= MAX_CARDS && cards.distinctBy { it.instance }.size == cards.size)
        cards.forEach { it.validate() }
    }

    companion object {
        const val HOME = "host.home"
        const val MORE = "host.more"
        const val MAX_NAME_LENGTH = 40
        const val MAX_CARDS = 64
        const val MAX_ACTIONS = 16
        const val MAX_TABS = 5
    }
}

internal data class WorkspaceState(
    val activeId: String,
    val workspaces: List<Workspace>,
) {
    val active: Workspace get() = workspaces.single { it.id == activeId }

    fun validate() {
        require(workspaces.size in 1..MAX_WORKSPACES)
        require(workspaces.any { it.id == activeId })
        val ids = mutableSetOf<String>()
        for (workspace in workspaces) {
            workspace.validate()
            require(ids.add(workspace.id))
            require(workspace.cards.all { ids.add(it.instance) })
        }
    }

    /** Keep local order and local ties, except for a fresh installation's untouched factory layout. */
    fun merge(incoming: WorkspaceState): WorkspaceState {
        validate()
        incoming.validate()
        // An older customized overview migrates with the same ID and initial revision as the factory layout.
        if (this == migrate()) return incoming
        val merged = workspaces.associateByTo(linkedMapOf()) { it.id }
        var selected = activeId
        for (candidate in incoming.workspaces) {
            val previous = merged[candidate.id]
            if (previous == null || previous.revision < candidate.revision) {
                merged[candidate.id] = candidate
                if (candidate.id == incoming.activeId) selected = candidate.id
            }
        }
        return WorkspaceState(selected, merged.values.toList()).also { it.validate() }
    }

    companion object {
        const val MAX_WORKSPACES = 32

        fun migrate(layout: OverviewLayout = OverviewLayout()): WorkspaceState {
            val cards = layout.order.map { item ->
                // Preserve masked settings such as digital seconds under a Chinese clock.
                val own = (OverviewItem.entries - item).fold(layout.options, OverviewOptions::reset)
                WorkspaceCard(migrationId(item.id), catalog.cardId(item), item !in layout.hidden, own)
            }
            val home = Workspace(migrationId("default"), "默认方案", cards = cards)
            return WorkspaceState(home.id, listOf(home))
        }
    }
}
