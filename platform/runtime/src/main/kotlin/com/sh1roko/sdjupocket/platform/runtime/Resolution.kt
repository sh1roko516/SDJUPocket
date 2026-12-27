package com.sh1roko.sdjupocket.platform.runtime

import com.sh1roko.sdjupocket.platform.api.Descriptor
import com.sh1roko.sdjupocket.platform.api.Need
import com.sh1roko.sdjupocket.platform.api.Offer
import com.sh1roko.sdjupocket.platform.api.PocketModule

enum class Problem {
    INVALID, DUPLICATE, TYPE_CONFLICT, DISABLED, MISSING, INCOMPATIBLE, SCOPE, AMBIGUOUS, CYCLE, BLOCKED,
}

data class Candidate(val provider: String, val offer: Offer<*>)

/** Path follows consumer to provider. Optional problems indicate a degraded, usable module. */
data class Diagnostic(
    val module: String,
    val problem: Problem,
    val need: Need<*>? = null,
    val optional: Boolean = false,
    val path: List<String> = emptyList(),
    val candidates: List<Candidate> = emptyList(),
)

internal data class Definition(val descriptor: Descriptor, val factory: PocketModule)
internal data class Binding(val provider: String, val offer: Offer<*>, val optional: Boolean)
internal data class Plan(
    val order: List<String>,
    val bindings: Map<String, Map<Need<*>, Binding>>,
    val diagnostics: List<Diagnostic>,
)

private val identifier = Regex("[a-z][a-z0-9]*(\\.[a-z][a-z0-9]*)+")
private fun String.validId() = length <= 96 && identifier.matches(this)

private fun Descriptor.valid(): Boolean {
    val offered = provides.map { it.key.id }
    val requested = (requires + optional).map { it.key.id }
    return id.validId() && offered.all { it.validId() } && requested.all { it.validId() } &&
        offered.distinct().size == offered.size && requested.distinct().size == requested.size
}

internal class Registry(modules: Collection<PocketModule>) {
    private val invalid = mutableListOf<Diagnostic>()
    val definitions: Map<String, Definition>

    init {
        val groups = modules.map { factory ->
            val d = factory.descriptor
            Definition(d.copy(
                provides = d.provides.toList(), requires = d.requires.toList(),
                optional = d.optional.toList(), permissions = d.permissions.toSet(),
            ), factory)
        }.groupBy { it.descriptor.id }.toSortedMap()
        val unique = mutableMapOf<String, Definition>()
        for ((id, group) in groups) {
            when {
                group.size > 1 -> invalid += Diagnostic(id, Problem.DUPLICATE)
                !group.single().descriptor.valid() -> invalid += Diagnostic(id, Problem.INVALID)
                else -> unique[id] = group.single()
            }
        }
        val conflicts = unique.values.flatMap { it.descriptor.provides }
            .groupBy { it.key.id }.filterValues { offers -> offers.map { it.key.type }.distinct().size > 1 }
        definitions = unique.filter { (id, definition) ->
            val conflict = definition.descriptor.provides.any { it.key.id in conflicts }
            if (conflict) invalid += Diagnostic(id, Problem.TYPE_CONFLICT)
            !conflict
        }
    }

    fun resolve(disabled: Set<String>): Plan {
        val problems = invalid.toMutableList()
        val active = definitions.filterKeys { it !in disabled }
        disabled.sorted().forEach { problems += Diagnostic(it, Problem.DISABLED) }
        val index = active.flatMap { (id, definition) ->
            definition.descriptor.provides.map { Binding(id, it, optional = false) }
        }.groupBy { it.offer.key.id }
        val graph = active.keys.associateWith { linkedMapOf<Need<*>, Binding>() }
        val blocked = mutableSetOf<String>()

        fun connect(id: String, need: Need<*>, optional: Boolean) {
            val candidates = index[need.key.id].orEmpty().filter { it.provider != id }
            val compatible = candidates.filter { it.offer.key == need.key && it.offer.version in need.range }
            val allowed = compatible.filter {
                active.getValue(it.provider).descriptor.scope <= active.getValue(id).descriptor.scope
            }
            val problem = when {
                candidates.isEmpty() -> Problem.MISSING
                compatible.isEmpty() -> Problem.INCOMPATIBLE
                allowed.isEmpty() -> Problem.SCOPE
                allowed.size > 1 -> Problem.AMBIGUOUS
                optional && allowed.single().provider in blocked -> Problem.BLOCKED
                else -> null
            }
            if (problem != null) {
                val providers = if (allowed.isEmpty()) candidates else allowed
                problems += Diagnostic(
                    id, problem, need, optional,
                    path = if (providers.size == 1) listOf(id, providers.single().provider) else emptyList(),
                    candidates = providers.map { Candidate(it.provider, it.offer) },
                )
                if (!optional) blocked += id
                return
            }
            val binding = allowed.single().copy(optional = optional)
            if (optional) {
                val back = graph.path(binding.provider, id)
                if (back != null) {
                    problems += Diagnostic(id, Problem.CYCLE, need, true, listOf(id) + back)
                    return
                }
            }
            graph.getValue(id)[need] = binding
        }

        for ((id, definition) in active) {
            definition.descriptor.requires.sortedBy { it.key.id }.forEach { connect(id, it, false) }
        }
        // For small built-in graphs, a return path identifies each actual cycle member
        // and supplies a concrete diagnostic, without labelling upstream consumers as cyclic.
        for ((id, edges) in graph) {
            for ((need, edge) in edges) {
                val back = graph.path(edge.provider, id) ?: continue
                problems += Diagnostic(id, Problem.CYCLE, need, path = listOf(id) + back)
                blocked += id
                break
            }
        }
        do {
            val size = blocked.size
            for ((id, edges) in graph) {
                if (id in blocked) continue
                val cause = edges.entries.firstOrNull { it.value.provider in blocked } ?: continue
                problems += Diagnostic(id, Problem.BLOCKED, cause.key, path = listOf(id, cause.value.provider))
                blocked += id
            }
        } while (size != blocked.size)

        val usable = graph.filterKeys { it !in blocked }
        for (id in usable.keys) {
            active.getValue(id).descriptor.optional.sortedBy { it.key.id }.forEach { connect(id, it, true) }
        }
        val order = linkedSetOf<String>()
        while (order.size < usable.size) {
            val layer = usable.keys.filter { id ->
                id !in order && usable.getValue(id).values.all { it.provider in order }
            }
            check(layer.isNotEmpty())
            order.addAll(layer)
        }
        return Plan(order.toList(), usable, problems)
    }
}

private fun Map<String, Map<Need<*>, Binding>>.path(from: String, target: String): List<String>? {
    val pending = ArrayDeque<String>()
    val previous = mutableMapOf<String, String>()
    pending.add(from)
    while (pending.isNotEmpty()) {
        val current = pending.removeFirst()
        if (current == target) return generateSequence(current) { previous[it] }.toList().asReversed()
        for (edge in getValue(current).values) {
            if (edge.provider != from && previous.putIfAbsent(edge.provider, current) == null) {
                pending.add(edge.provider)
            }
        }
    }
    return null
}
