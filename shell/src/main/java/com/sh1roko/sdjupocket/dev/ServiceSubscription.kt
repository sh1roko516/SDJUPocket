package com.sh1roko.sdjupocket.dev

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

internal sealed interface Reading<out T> {
    data class Ready<T>(val value: T) : Reading<T>
    data class Failed(val reason: ComputeResult.Failure) : Reading<Nothing>
}

/** The host chooses each subscriber's decoder and grant policy. No plugin-owned timers. */
internal sealed class ServiceSubscription<T>(val owner: Entry, val revision: Long, val capability: String) {
    abstract fun decode(raw: String, now: Long): T
    protected abstract fun granted(inventory: Inventory): Boolean

    fun approved(inventory: Inventory) = inventory.revision == revision &&
        inventory.byId[owner.spec.id] == owner && owner.enabled && capability in owner.spec.samples && granted(inventory)

    class Overview(owner: Entry, revision: Long) :
        ServiceSubscription<OverviewCard>(owner, revision, OVERVIEW_CAPABILITY) {
        override fun decode(raw: String, now: Long) = parseOverviewCard(raw)
        override fun granted(inventory: Inventory) = owner in inventory.overview
    }

    class Widget(owner: Entry, revision: Long) :
        ServiceSubscription<OverviewCard>(owner, revision, OVERVIEW_CAPABILITY) {
        override fun decode(raw: String, now: Long) = parseOverviewCard(raw)
        override fun granted(inventory: Inventory) = inventory.surfaces.widget?.owner == owner.digest
    }

    class Reminders(owner: Entry, revision: Long) :
        ServiceSubscription<List<ReminderEvent>>(owner, revision, REMINDERS_CAPABILITY) {
        override fun decode(raw: String, now: Long) = parseReminders(raw, now)
        override fun granted(inventory: Inventory) = owner.digest in inventory.surfaces.reminders
    }
}

// A grant change invalidates the view. A new publication re-reads local data without replaying a refresh.
internal fun subscriptionChanges(generation: Long): Flow<Long?> =
    combine(ExtensionShelf.revisions, servicePublications) { revision, data ->
        data.takeIf { revision == generation }
    }.distinctUntilChanged()

// An upstream cache publication can change sibling cards without a ServiceStore write.
// Notify only other subscribers on that source. The initiating refresh must be allowed to finish.
private val sourceUpdates = MutableSharedFlow<Set<String>>(extraBufferCapacity = 32)
internal fun Inventory.sourcePublished(source: Entry, caller: Entry) {
    val affected = overview.filter { it != caller && source in serviceChain(it) }.mapTo(mutableSetOf()) { it.digest }
    if (affected.isNotEmpty()) sourceUpdates.tryEmit(affected)
}

internal data class SubscriptionView<T>(
    val data: T? = null,
    val error: ComputeResult.Failure? = null,
    val refreshing: Boolean = false,
    val publication: Long = servicePublications.value,
)

/** The foreground surface owns a single stream per subscription. Re-entry and invalidation
 * always use local reads. A refresh tap cannot survive navigation, revocation or process death. */
internal class SubscriptionFeed<T>(
    private val subscription: ServiceSubscription<T>,
    private val read: suspend (ServiceSubscription<T>, Boolean) -> Reading<T>,
) {
    private val result = MutableStateFlow(SubscriptionView<T>())
    val state = result.asStateFlow()
    private val requests = MutableSharedFlow<Boolean>(extraBufferCapacity = 1)

    fun refresh() {
        if (!result.value.refreshing) requests.tryEmit(true)
    }

    suspend fun observe() {
        subscriptionChanges(subscription.revision).collectLatest { epoch ->
            if (epoch == null || result.value.publication != epoch) result.value = SubscriptionView()
            if (epoch == null) return@collectLatest
            coroutineScope {
                suspend fun reread() {
                    // In particular, a manual refresh started before midnight may finish after it.
                    result.first { !it.refreshing }
                    requests.emit(false)
                }
                launch {
                    sourceUpdates.collect { owners -> if (subscription.owner.digest in owners) reread() }
                }
                // Local time-sensitive projections roll over while the app is left open.
                // No background work and no remote polling.
                launch {
                    while (true) {
                        val window = 15 * 60_000L
                        delay(window - System.currentTimeMillis() % window)
                        reread()
                    }
                }
                requests.onStart { emit(false) }.collectLatest { manual ->
                    val old = result.value.data
                    result.value = SubscriptionView(old, refreshing = manual, publication = epoch)
                    val next = read(subscription, manual)
                    currentCoroutineContext().ensureActive()
                    if (servicePublications.value != epoch || subscription.revision != ExtensionShelf.revisions.value) {
                        result.value = SubscriptionView()
                    } else result.value = when (next) {
                        is Reading.Ready -> SubscriptionView(next.value, publication = epoch)
                        is Reading.Failed -> {
                            val retain = manual && next.reason in setOf(
                                ComputeResult.Failure.SCHOOL_UNAVAILABLE, ComputeResult.Failure.SCHOOL_REAUTH,
                                ComputeResult.Failure.UNAVAILABLE, ComputeResult.Failure.TIMEOUT,
                            )
                            SubscriptionView(old.takeIf { retain }, next.reason, publication = epoch)
                        }
                    }
                }
            }
        }
    }
}
