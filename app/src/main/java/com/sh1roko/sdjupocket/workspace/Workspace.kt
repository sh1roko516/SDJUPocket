package com.sh1roko.sdjupocket.workspace

import com.sh1roko.sdjupocket.data.local.OverviewItem
import com.sh1roko.sdjupocket.data.local.OverviewLayout
import com.sh1roko.sdjupocket.data.local.OverviewOptions
import com.sh1roko.sdjupocket.extensions.SavedCardPreferences
import com.sh1roko.sdjupocket.extensions.SettingsOrigin
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleSnapshot
import java.util.UUID

// The complete catalog supplies stable IDs even when a module is temporarily unavailable.
// Rendering and navigation must still go through the current activation snapshot.
private val catalog = ModuleSnapshot()
private val defaultTabs = catalog.tabs.map { it.id }
private val cardTypes = OverviewItem.entries.associateBy(catalog::cardId)
private val nonActionIds by lazy {
    Builtin.entries.flatMap { it.pages + it.cards + it.settings + it.services + it.tasks }.mapTo(mutableSetOf()) { it.id }
}
private val contribution = Regex("""[a-z][a-z0-9]*(?:\.[a-z][a-z0-9]*)+/[a-z][a-z0-9]*(?:[.-][a-z0-9]+)*""")
private val uuid = Regex("[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}")

private fun validId(id: String) = id.length <= 96 && contribution.matches(id)
private fun pluginNamespace(id: String) = !id.startsWith("host.") && !id.startsWith("official.")
private val pluginCard = Regex("""[a-z][a-z0-9]*(?:\.[a-z][a-z0-9]*)+/[a-z][a-z0-9_-]{0,47}""")
private fun validPluginCard(id: String) = id.substringBefore('/').length <= 96 &&
    pluginNamespace(id) && pluginCard.matches(id)
private fun validCard(id: String) = validId(id) || validPluginCard(id)
private val pluginPage = Regex("""page\.[a-z][a-z0-9]*(?:-[a-z0-9]+)*""")
private fun validPluginPage(id: String): Boolean {
    if (!validId(id) || !pluginNamespace(id)) return false
    val local = id.substringAfter('/')
    return local.length <= "page.".length + 48 && pluginPage.matches(local)
}
private fun newId() = UUID.randomUUID().toString()
private fun migrationId(key: String) = UUID.nameUUIDFromBytes("sdjupocket/workspace/v1/$key".toByteArray()).toString()

/** A page can reuse a card, but never shares a preference slot with a different page or overview. */
internal data class PageCardKey(val page: String, val card: String) {
    fun validate() {
        require(validPluginCard(card) && validPluginPage(page))
        require(page.substringBefore('/') == card.substringBefore('/'))
    }
}

/** A private choice of page and publisher. Installation and grants remain local to the device. */
internal data class PagePreference(val page: String, val origin: SettingsOrigin) {
    fun validate() {
        require(validPluginPage(page))
        origin.validate()
    }
}

/** Select a renderer for one native card. Selection never grants an extension permission. */
internal data class CardPresentation(val card: String, val origin: SettingsOrigin) {
    fun validate() {
        require(validPluginCard(card))
        origin.validate()
    }
}

/** Layout belongs to the host and the individual instance, independent of its provider's config. */
internal enum class CardWidth(val wire: String?) {
    Auto(null), Full("full"), Half("half"), Left("left"), Right("right"),
}

internal data class WorkspaceCard(
    val instance: String,
    val type: String,
    val visible: Boolean = true,
    val options: OverviewOptions = OverviewOptions(),
    val offset: Int = 0,
    val configVersion: Int = VERSION,
    val preferences: SavedCardPreferences? = null,
    val width: CardWidth = CardWidth.Auto,
    val presentation: CardPresentation? = null,
) {
    val supported: Boolean get() = configVersion == VERSION
    val item: OverviewItem? get() = cardTypes[type]

    fun available(modules: ModuleSnapshot, installed: Set<String>): Boolean =
        supported && (modules.resolveCard(type) != null || type in installed)

    fun validate() {
        require(uuid.matches(instance) && validCard(type))
        val kind = item
        require(configVersion > 0 && (kind == null || configVersion == VERSION))
        if (preferences != null) {
            require(kind == null && supported && validPluginCard(type))
            preferences.validate()
        }
        if (presentation != null) {
            require(kind != null && supported)
            presentation.validate()
        }
        require(offset == 0 || (kind == OverviewItem.Schedule && offset == 1))
        require(OverviewItem.entries.none { it != kind && options.customized(it) })
    }

    companion object {
        const val VERSION = 1

        fun create(item: OverviewItem, offset: Int = 0) =
            WorkspaceCard(newId(), catalog.cardId(item), offset = offset).also { it.validate() }
    }
}

private fun validWorkspaceLabel(name: String, limit: Int) =
    name.isNotBlank() && name.length <= limit && name == name.trim() &&
        name.none { it.isISOControl() || it in '\u2028'..'\u202e' || it in '\u2066'..'\u2069' } &&
        name.toByteArray().toString(Charsets.UTF_8) == name

/** A single action or an ordered, non-nesting folder. Targets are references, never executable input. */
internal data class NavShortcut(val folder: String? = null, val targets: List<String>) {
    fun validate() {
        if (folder == null) require(targets.size == 1) else require(validName(folder))
        require(targets.size in 1..MAX_TARGETS && targets.distinct().size == targets.size)
        for (target in targets) {
            require(validId(target))
            // Unknown actions survive missing modules, but IDs of known pages and cards are not actions.
            if (target != PAYMENT) {
                require(target !in nonActionIds)
                if (target.substringAfter('/').startsWith("page.")) require(validPluginPage(target))
            }
        }
    }

    companion object {
        const val MAX_TARGETS = 8
        const val MAX_NAME = 8
        const val PAYMENT = "official.card/pay"

        fun validName(name: String) = validWorkspaceLabel(name, MAX_NAME) && name.codePoints().anyMatch {
            when (Character.getType(it).toByte()) {
                Character.FORMAT, Character.NON_SPACING_MARK, Character.ENCLOSING_MARK,
                Character.COMBINING_SPACING_MARK -> false
                else -> !Character.isWhitespace(it) && !Character.isSpaceChar(it)
            }
        }
        fun newId() = UUID.randomUUID().toString()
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
    val pageSettings: Map<PageCardKey, SavedCardPreferences> = emptyMap(),
    val scheduleView: PagePreference? = null,
    val navigation: Map<String, NavShortcut> = emptyMap(),
) {
    val hasPluginSettings: Boolean get() =
        scheduleView != null || pageSettings.isNotEmpty() || cards.any { it.preferences != null || it.presentation != null }
    val hasCardWidths: Boolean get() = cards.any { it.width != CardWidth.Auto }

    fun usesPlugins(): Boolean = cards.any { it.visible && it.supported && (it.item == null || it.presentation != null) } ||
        actions.any(::validPluginPage) || navigation.values.any { it.targets.any(::validPluginPage) }

    fun availableTabs(modules: ModuleSnapshot): List<String> = tabs.filter(modules::allowsTab)

    fun safeStart(modules: ModuleSnapshot): String =
        start.takeIf { it in tabs && modules.allowsTab(it) } ?: HOME

    /** School availability is temporary. Keep the chosen tab when saving edits at another school. */
    fun savedStart(modules: ModuleSnapshot): String {
        val owner = catalog.tabs.firstOrNull { it.id == start }?.owner
        return if (start in tabs && owner != null && !modules.supported(owner)) start else safeStart(modules)
    }

    fun missing(
        modules: ModuleSnapshot,
        installed: Set<String> = emptySet(),
        pages: Set<String> = emptySet(),
    ): List<String> = buildSet {
        for (id in tabs) {
            val shortcut = navigation[id]
            if (shortcut == null) {
                if (!modules.allowsTab(id)) add(id)
            } else for (target in shortcut.targets) {
                val available = if (target == NavShortcut.PAYMENT) modules.allowsTab(target)
                    else modules.resolveAction(target) != null || target in pages
                if (!available) add(target)
            }
        }
        cards.filterNot { it.available(modules, installed) }.forEach { add(it.type) }
        addAll(actions.filter { modules.resolveAction(it) == null && it !in pages })
    }.toList()

    fun duplicate(name: String): Workspace {
        val keys = navigation.keys.associateWith { newId() }
        return copy(
            id = newId(), name = name, revision = 1,
            cards = cards.map { it.copy(instance = newId()) },
            navigation = navigation.mapKeys { keys.getValue(it.key) },
            tabs = tabs.map { keys[it] ?: it },
        )
    }

    fun validate(modules: ModuleSnapshot? = null) {
        require(uuid.matches(id) && revision in 1 until Long.MAX_VALUE)
        require(validWorkspaceLabel(name, MAX_NAME_LENGTH))
        require(tabs.size in 2..MAX_TABS && tabs.size == tabs.toSet().size)
        require(HOME in tabs && MORE in tabs && tabs.all { it == HOME || it == MORE || validId(it) || it in navigation })
        require(start in tabs && start !in navigation && (modules == null || savedStart(modules) == start))
        val singles = mutableSetOf<String>()
        for ((key, shortcut) in navigation) {
            require(uuid.matches(key) && key in tabs)
            shortcut.validate()
            if (shortcut.folder == null) require(singles.add(shortcut.targets.single()))
        }
        require(NavShortcut.PAYMENT !in singles || NavShortcut.PAYMENT !in tabs)
        require(actions.size <= MAX_ACTIONS && actions.size == actions.toSet().size && actions.all(::validId))
        require(cards.size <= MAX_CARDS && cards.distinctBy { it.instance }.size == cards.size)
        cards.forEach { it.validate() }
        require(pageSettings.size <= MAX_PAGE_SETTINGS)
        pageSettings.forEach { (slot, values) ->
            slot.validate()
            values.validate()
        }
        scheduleView?.validate()
    }

    companion object {
        const val HOME = "host.home"
        const val MORE = "host.more"
        const val MAX_NAME_LENGTH = 40
        const val MAX_CARDS = 64
        const val MAX_ACTIONS = 16
        const val MAX_PAGE_SETTINGS = 16 * 4 * 8 // installed packages × pages × cards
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
            require(workspace.navigation.keys.all { ids.add(it) })
        }
    }

    val hasPluginSettings: Boolean get() = workspaces.any { it.hasPluginSettings }
    val hasNavigation: Boolean get() = workspaces.any { it.navigation.isNotEmpty() }
    val hasScheduleView: Boolean get() = workspaces.any { it.scheduleView != null }
    val hasPresentations: Boolean get() = workspaces.any { plan -> plan.cards.any { it.presentation != null } }
    val hasCardWidths: Boolean get() = workspaces.any { it.hasCardWidths }

    /** Page edits bypass the workspace draft, so they also advance its revision for restore/merge. */
    fun configurePage(slot: PageCardKey, preferences: SavedCardPreferences?): WorkspaceState {
        val original = active
        if (original.pageSettings[slot] == preferences) return this
        val updated = if (preferences == null) original.pageSettings - slot
            else original.pageSettings + (slot to preferences)
        val replacement = original.copy(revision = original.revision + 1, pageSettings = updated)
        return copy(workspaces = workspaces.map { if (it.id == activeId) replacement else it })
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
