package com.sh1roko.sdjupocket.platform.runtime

import com.sh1roko.sdjupocket.platform.api.Version

/** Validated manifest data only. Neither an id nor a permission declaration establishes trust. */
data class ExtensionSpec(
    val id: String,
    val name: String,
    val version: String,
    val provides: List<String>,
    val requires: List<String>,
    val dependencies: Map<String, String>,
    val permissions: List<String>,
    val settings: List<ExtensionSetting> = emptyList(),
    val inputs: Map<String, String> = emptyMap(),
    val samples: Map<String, String> = emptyMap(),
    /** Requested entry contract only. Preview formats never participate in execution. */
    val execution: String? = null,
    val requests: List<SessionRequest> = emptyList(),
    /** An explicit mode opts into executable, one-time trials. Legacy inputs remain single-source. */
    val sourceModes: Map<String, String> = emptyMap(),
)

/** A request is a declaration, never a session handle, endpoint or authorization. */
data class SessionRequest(
    val provider: String,
    val session: String,
    val operation: String,
    val mode: String = "query",
)

/** A choice belongs to one consumer and one versioned capability, never to the whole app. */
data class ServiceInput(val consumer: String, val capability: String)

/** Readiness concerns dependencies only. A service still needs a binding and a grant before use. */
data class ExtensionResolution(
    val ready: Boolean,
    val issues: List<String>,
    val providers: Map<String, List<String>>,
)

object ExtensionGraph {
    fun resolve(
        installed: List<ExtensionSpec>,
        disabled: Set<String> = emptySet(),
        selections: Map<ServiceInput, String> = emptyMap(),
        groups: Map<ServiceInput, List<String>> = emptyMap(),
    ): Map<String, ExtensionResolution> {
        val byId = installed.associateBy { it.id }
        require(byId.size == installed.size) { "插件标识重复" }
        val offers = installed.flatMap { spec -> spec.provides.map { it to spec.id } }
            .groupBy({ it.first }, { it.second })
        val versions = installed.associate { it.id to version(it.version) }
        val blockers = byId.mapValues { (id, spec) ->
            spec.dependencies.mapValues { (dependency, minimum) ->
                val actual = versions[dependency]
                when {
                    dependency == id -> "插件不能依赖自身"
                    actual == null -> "缺少插件 $dependency"
                    actual < version(minimum) -> "$dependency 需要 $minimum 或更高版本"
                    dependency in disabled -> "$dependency 已停用"
                    else -> spec.requests.firstOrNull {
                        it.provider == dependency && it.session !in byId.getValue(dependency).provides
                    }?.let { "$dependency 未提供会话 ${it.session}" }
                }
            }
        }

        fun selected(spec: ExtensionSpec, key: String): List<String> {
            if (key !in spec.inputs || key !in spec.requires) return emptyList()
            val input = ServiceInput(spec.id, key)
            return groups[input] ?: listOfNotNull(selections[input])
        }

        // Every explicitly selected provider must be ready. A disabled secondary source must
        // not silently turn a merged result into a partial result.
        val waiting = mutableMapOf<String, MutableList<String>>()
        val counts = mutableMapOf<String, Int>()
        for ((id, spec) in byId) {
            if (id in disabled || blockers.getValue(id).values.any { it != null }) continue
            var count = 0
            for (need in spec.dependencies.keys + spec.requires) {
                val providers = selected(spec, need)
                if (providers.isEmpty()) {
                    count++
                    waiting.getOrPut(need) { mutableListOf() }.add(id)
                } else for (provider in providers) {
                    count++
                    if (provider in offers[need].orEmpty()) waiting.getOrPut(provider) { mutableListOf() }.add(id)
                }
            }
            counts[id] = count
        }
        fun reachable(exclude: String? = null): Set<String> {
            val remaining = counts.toMutableMap()
            if (exclude != null) remaining.remove(exclude)
            val queue = ArrayDeque(remaining.filterValues { it == 0 }.keys)
            val ready = mutableSetOf<String>()
            val available = mutableSetOf<String>()
            fun publish(key: String) {
                if (!available.add(key)) return
                for (consumer in waiting[key].orEmpty()) {
                    val count = remaining[consumer] ?: continue
                    remaining[consumer] = count - 1
                    if (count == 1) queue.add(consumer)
                }
            }
            while (queue.isNotEmpty()) {
                val id = queue.removeFirst()
                ready.add(id)
                publish(id)
                byId.getValue(id).provides.forEach(::publish)
            }
            return ready
        }

        val ready = reachable()
        return byId.mapValues { (id, spec) ->
            // Even when a fallback breaks a cycle, never offer a provider that can only
            // start through this consumer. Candidate order is for display, not selection.
            val independent = if (id in ready && spec.requires.isNotEmpty()) reachable(id) else ready
            val providers = spec.requires.associateWith { key ->
                offers[key].orEmpty().filter { it in independent }
            }
            val issues = mutableListOf<String>()
            if (id in disabled) {
                issues.add("已停用")
            } else {
                for ((dependency, problem) in blockers.getValue(id)) {
                    if (dependency !in ready || problem != null) {
                        issues.add(problem ?: "$dependency 依赖未满足或存在循环")
                    }
                }
                for ((key, candidates) in providers) {
                    val provider = selected(spec, key).firstOrNull { it !in candidates }
                    if (provider != null) {
                        val title = spec.inputs.getValue(key)
                        issues += when {
                            provider.isEmpty() -> "$title 的来源身份已变化，请重新选择"
                            provider !in byId -> "$title 的来源已移除，请重新选择"
                            provider in disabled -> "$title 的来源已停用"
                            provider !in offers[key].orEmpty() -> "$title 的来源不再提供 $key"
                            else -> "$title 的来源依赖未满足或存在循环"
                        }
                        continue
                    }
                    if (candidates.isNotEmpty()) continue
                    val others = offers[key].orEmpty().filter { it != id }
                    issues += when {
                        others.isEmpty() -> "缺少能力 $key 的提供者"
                        others.all { it in disabled } -> "$key 的提供者已停用"
                        else -> "$key 的提供者依赖未满足或存在循环"
                    }
                }
            }
            ExtensionResolution(id in ready, issues, providers)
        }
    }

    private fun version(text: String): Version {
        val parts = text.split('.')
        require(parts.size == 3) { "插件版本号应为三段非负整数" }
        return Version(parts[0].toInt(), parts[1].toInt(), parts[2].toInt())
    }
}
