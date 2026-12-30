package com.sh1roko.sdjupocket.dev

/** None of these handles crosses the isolated process boundary. */
internal data class SourceGap(val owner: Entry, val capability: String)

internal data class SourceTrial(
    val owner: Entry,
    val capability: String,
    val provider: Entry,
    val revision: Long,
)

internal class TrialReceipt(val trial: SourceTrial, val summary: String)

internal fun Entry.canSendActionsTo(provider: Entry) = isPage && "local.storage" in provider.spec.permissions

internal fun Entry.ref() = SourceRef(spec.id, digest)

/** Dependency discovery is distinct from user authorization. Look through intact bindings
 * even when a provider is blocked, so the user can repair the actual missing input. */
internal fun Inventory.sourceGap(root: Entry): SourceGap? {
    val visited = mutableSetOf<String>()
    fun find(item: Entry): SourceGap? {
        if (!item.isService || !item.enabled || !visited.add(item.digest)) return null
        for (key in item.spec.inputs.keys) {
            val refs = config(item).bindings[key].orEmpty()
            for (ref in refs) {
                val provider = byId[ref.id]
                if (provider != null && provider.enabled && ref.matches(provider) && !config(provider).damaged) {
                    find(provider)?.let { return it }
                }
            }
            if (serviceProviders(item, key).isEmpty()) return SourceGap(item, key)
        }
        return null
    }
    return find(root)
}

internal fun Inventory.checkTrial(trial: SourceTrial) {
    val (owner, key, provider, reviewed) = trial
    require(revision == reviewed && byId[owner.spec.id] == owner && byId[provider.spec.id] == provider &&
        key in owner.spec.sourceModes && sample(owner, key, provider) != null &&
        sourceGap(provider) == null && schoolParticipants(provider).all { schoolStatus(it) == SchoolStatus.READY }
    ) { "来源或授权已变化，请重新试读" }
}
