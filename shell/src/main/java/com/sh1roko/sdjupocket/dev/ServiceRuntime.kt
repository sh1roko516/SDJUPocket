package com.sh1roko.sdjupocket.dev

import com.sh1roko.sdjupocket.extensions.PluginJson
import com.sh1roko.sdjupocket.extensions.PluginObject
import com.sh1roko.sdjupocket.extensions.pluginUtf8
import com.sh1roko.sdjupocket.platform.runtime.NativePage
import com.sh1roko.sdjupocket.platform.runtime.NativePageCodec
import com.sh1roko.sdjupocket.platform.runtime.PageEvent
import com.sh1roko.sdjupocket.platform.runtime.PageNode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal class LearningDenied : Exception()

internal data class ServiceSnapshot(
    val inventory: Inventory,
    val generation: Long,
    val tx: ServiceStore.Transaction,
    val account: String?,
    val learning: LearningFeed? = null,
) {
    var campusRead = false
    var published: Entry? = null
}

internal fun quoteJson(value: String) = buildString {
    append('"')
    for (ch in value) when (ch) {
        '"', '\\' -> append('\\').append(ch)
        in '\u0000'..'\u001f' -> append("\\u").append(ch.code.toString(16).padStart(4, '0'))
        else -> append(ch)
    }
    append('"')
}

internal fun interface ServiceInterpreter {
    suspend fun invoke(input: Computation, depth: Int, exchange: suspend (ByteArray) -> ByteArray): ComputeResult
}

private fun SchoolFailure.result() = when (reason) {
    SchoolError.DENIED -> ComputeResult.Failure.SCHOOL_DENIED
    SchoolError.EXPIRED -> ComputeResult.Failure.SCHOOL_EXPIRED
    SchoolError.REAUTH -> ComputeResult.Failure.SCHOOL_REAUTH
    SchoolError.TERM -> ComputeResult.Failure.SCHOOL_TERM
    SchoolError.UNAVAILABLE -> ComputeResult.Failure.SCHOOL_UNAVAILABLE
    SchoolError.SELECTION_DAMAGED -> ComputeResult.Failure.SELECTION_DAMAGED
}

private val parameterName = Regex("[a-z][a-z0-9_-]{0,31}")
private val subscriptionReads = setOf("get", "sources", "sourceRevision", "call")
private val cacheReads = subscriptionReads + setOf("activation", "query", "chaoxing")
private val providerReads = cacheReads + setOf("set", "remove")
private class CacheMiss : Exception()
private val previewOperations = setOf(
    "render", "patch", "get", "set", "remove", "query", "activation", "sources", "sourceRevision", "call",
)

/** Each event goes back to the same archive and the exact account/authorization snapshot. */
internal class PageInteraction(val previous: ComputeResult.Page, val event: PageEvent) {
    fun payload(): String = pageInput(previous.content.state, event.target, event.value)
}

/** Host-only events are separate from plugin controls. Bind even timers to the reviewed session. */
internal class ChaoxingResume(frame: ComputeResult.Page, inventory: Inventory, refreshed: Boolean) {
    val digest = frame.ownerDigest
    val session = inventory.learning.session
    val generation = inventory.revision
    val payload = pageInput(frame.content.state, if (refreshed) "@refresh" else "@tick")
}

private fun pageInput(state: String = "", target: String = "", value: String = "") =
    """{"state":${quoteJson(state)},"target":${quoteJson(target)},"value":${quoteJson(value)}}"""

private val ServiceSnapshot.schoolSession get() = inventory.school.sessionId.takeIf { account != null }

/** One user action owns the transaction, the grant snapshot and all nested interpreter lifetimes. */
internal class ServiceRuntime(private val shelf: ExtensionShelf, private val engine: ServiceInterpreter) {
    /** A preview is an explicit one-shot read. All plugin writes are prohibited, even if
     * a nested provider catches a failed operation. The trial never commits a store transaction. */
    suspend fun trial(request: SourceTrial): TrialReceipt = withContext(Dispatchers.IO) {
        require(!request.capability.hostOnly()) { "请从插件设置管理该功能" }
        withTimeoutOrNull(SERVICE_TIMEOUT_MS) {
            val snapshot = shelf.snapshot(request.owner, request)
            val session = Session(snapshot, null, null, request)
            val reply = session.invoke(request.owner, listOf(request.owner), request.capability)
            currentCoroutineContext().ensureActive()
            when (val failure = session.failure) {
                ComputeResult.Failure.SCHOOL_REAUTH, ComputeResult.Failure.SCHOOL_TERM,
                ComputeResult.Failure.SCHOOL_UNAVAILABLE -> throw SchoolTrialFailure(failure)
                else -> Unit
            }
            require(session.failure == null && session.called && reply is ComputeResult.Text &&
                shelf.isCurrent(snapshot)) { "试读未通过" }
            val text = reply.value
            require(text.isNotBlank() && text == text.trim() && text.length <= 120 &&
                text.none { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() })
            TrialReceipt(request, text)
        } ?: throw IllegalArgumentException("试读超时")
    }

    /** A subscriber cannot replay gestures, open a school action or commit provider state. */
    suspend fun <T> read(
        subscription: ServiceSubscription<T>, refresh: Boolean = false, now: Long? = null,
    ): Reading<T> = subscriptionLane.withLock {
        if (refresh && subscription !is ServiceSubscription.Overview) {
            return@withLock Reading.Failed(ComputeResult.Failure.CONTRACT)
        }
        // Binder already serializes root workers. Waiting for another card must not use this one's budget.
        readOnce(subscription, refresh, now ?: System.currentTimeMillis())
    }

    private val subscriptionLane = Mutex()

    private suspend fun <T> readOnce(
        subscription: ServiceSubscription<T>, refresh: Boolean, now: Long,
    ): Reading<T> = withContext(Dispatchers.IO) {
        try {
            withTimeoutOrNull(SERVICE_TIMEOUT_MS) {
                val entry = subscription.owner
                val snapshot = shelf.snapshot(entry)
                if (!subscription.approved(snapshot.inventory)) {
                    return@withTimeoutOrNull Reading.Failed(ComputeResult.Failure.STALE)
                }
                val reminders = subscription is ServiceSubscription.Reminders
                // A 24-hour interval can span two weeks in addition to the term metadata.
                val session = Session(snapshot, null, null, subscription = true, preview = !refresh, now = now,
                    windows = if (reminders) 3 else 2)
                val payload = if (reminders) """{"now":$now}""" else """{"now":$now,"refresh":$refresh}"""
                val result = try {
                    session.invoke(entry, listOf(entry), subscription.capability, payload)
                } finally {
                    snapshot.published?.let { snapshot.inventory.sourcePublished(it, entry) }
                }
                currentCoroutineContext().ensureActive()
                session.failure?.let { return@withTimeoutOrNull Reading.Failed(it) }
                if (result !is ComputeResult.Text) {
                    return@withTimeoutOrNull Reading.Failed(result as? ComputeResult.Failure ?: ComputeResult.Failure.CONTRACT)
                }
                val value = try {
                    subscription.decode(result.value, now)
                } catch (_: IllegalArgumentException) {
                    return@withTimeoutOrNull Reading.Failed(ComputeResult.Failure.CONTRACT)
                }
                snapshot.tx.finishRead()
                currentCoroutineContext().ensureActive()
                if (!shelf.isCurrent(snapshot)) Reading.Failed(ComputeResult.Failure.STALE)
                else Reading.Ready(value)
            } ?: Reading.Failed(ComputeResult.Failure.TIMEOUT)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: LearningDenied) {
            Reading.Failed(ComputeResult.Failure.LEARNING_DENIED)
        } catch (failure: SchoolFailure) {
            Reading.Failed(failure.result())
        } catch (_: ServiceStore.Damaged) {
            Reading.Failed(ComputeResult.Failure.DAMAGED)
        } catch (_: Exception) {
            Reading.Failed(ComputeResult.Failure.STORAGE)
        }
    }

    suspend fun run(
        entry: Entry, interaction: PageInteraction? = null, resume: ChaoxingResume? = null,
        prepared: PreparedTurn? = null,
    ): ComputeResult = execute(entry, interaction, resume, prepared)

    /** Stage a pager event only. No network, proposal, event queue, action grant or disk commit. */
    suspend fun prepareTurn(entry: Entry, interaction: PageInteraction): PreparedTurn? {
        val source = interaction.previous.content.timetable() ?: return null
        val delta = source.step(interaction.event) ?: return null
        var staged: ServiceSnapshot? = null
        val result = execute(entry, interaction, null, null) { staged = it } as? ComputeResult.Page ?: return null
        val target = result.content.timetable() ?: return null
        if (source.pager.id != target.pager.id || source.grid.id != target.grid.id ||
            source.pager.count != target.pager.count || source.pager.index + delta != target.pager.index
        ) return null
        return PreparedTurn(interaction, target, result, staged ?: return null)
    }

    private suspend fun execute(
        entry: Entry, interaction: PageInteraction?, resume: ChaoxingResume?, prepared: PreparedTurn?,
        stage: ((ServiceSnapshot) -> Unit)? = null,
    ): ComputeResult = withContext(Dispatchers.IO) {
        try {
            withTimeoutOrNull(SERVICE_TIMEOUT_MS) {
                if (prepared != null && interaction != null && resume == null && prepared.matches(entry, interaction)) {
                    val context = currentCoroutineContext()
                    try {
                        // Check generation, session expiry and store revision under the same locks as a normal turn.
                        shelf.commit(prepared.snapshot) { context.isActive }
                        return@withTimeoutOrNull prepared.page
                    } catch (_: IllegalStateException) {
                        // A concurrent commit invalidates the staged snapshot. Re-evaluate with fresh data.
                        context.ensureActive()
                    }
                }
                val snapshot = shelf.snapshot(entry)
                if (resume != null && (interaction != null || !entry.learningReader ||
                    resume.digest != entry.digest || resume.generation != snapshot.generation ||
                    resume.session == null || resume.session != snapshot.learning?.key)
                ) return@withTimeoutOrNull ComputeResult.Failure.STALE
                val previous = interaction?.previous
                if (interaction != null) {
                    if (!entry.isPage || previous == null || previous.ownerDigest != entry.digest ||
                        previous.generation != snapshot.generation || previous.schoolSession != snapshot.schoolSession ||
                        previous.proposal != null || !previous.content.accepts(interaction.event)
                    ) return@withTimeoutOrNull ComputeResult.Failure.STALE
                }
                val control = interaction?.let { gesture ->
                    gesture.previous.content.sections.asSequence().flatMap { it.nodes.asSequence() }
                        .firstOrNull { it.id == gesture.event.target }
                }
                val session = Session(snapshot, previous?.content, control,
                    backEvent = interaction?.event?.target == "@back", preview = stage != null)
                val payload = if (entry.isPage) interaction?.payload() ?: resume?.payload ?: pageInput() else ""
                val output = session.invoke(entry, listOf(entry), payload = payload)
                currentCoroutineContext().ensureActive()
                session.failure?.let { return@withTimeoutOrNull it }
                if (output !is ComputeResult.Text) return@withTimeoutOrNull output
                // No storage write or event is published for an invalid frame or a late exception.
                val result = if (entry.isPage) {
                    val frame = session.frame
                    if (frame == null || output.value != "rendered") return@withTimeoutOrNull ComputeResult.Failure.PAGE
                    ComputeResult.Page(frame, entry.digest, snapshot.generation, snapshot.schoolSession, session.proposal)
                } else output
                val context = currentCoroutineContext()
                if (stage == null) shelf.commit(snapshot) { context.isActive }
                else if (shelf.isCurrent(snapshot)) stage(snapshot)
                else return@withTimeoutOrNull ComputeResult.Failure.STALE
                result
            } ?: ComputeResult.Failure.TIMEOUT
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: LearningDenied) {
            ComputeResult.Failure.LEARNING_DENIED
        } catch (failure: SchoolFailure) {
            failure.result()
        } catch (_: ServiceStore.Damaged) {
            ComputeResult.Failure.DAMAGED
        } catch (_: Exception) {
            ComputeResult.Failure.STORAGE
        }
    }

    private inner class Session(
        private val snapshot: ServiceSnapshot,
        private val previous: NativePage?,
        private val control: PageNode?,
        private val trial: SourceTrial? = null,
        private val backEvent: Boolean = false,
        private val preview: Boolean = false,
        private val subscription: Boolean = false,
        private val windows: Int = 2,
        private val now: Long = System.currentTimeMillis(),
    ) {
        var called = false
            private set
        var proposal: SchoolProposal? = null
            private set
        var frame: NativePage? = null
            private set
        private val inventory = snapshot.inventory
        private val tx = snapshot.tx
        private val maxCalls = 1 + windows * (1 + SOURCE_LIMIT)
        private var calls = 0
        private var queries = 0
        private var probing = false
        private var activationSent = false
        private val addresses = mutableMapOf<String, String>()
        private fun address(entry: Entry) =
            addresses.getOrPut(entry.digest) { storageAddress(entry.digest, snapshot.account) }
        var failure: ComputeResult.Failure? = null
            private set

        suspend fun invoke(
            entry: Entry,
            path: List<Entry>,
            capability: String = "",
            payload: String = "",
        ): ComputeResult {
            if (++calls > maxCalls || path.size > 3) return ComputeResult.Failure.LIMIT
            val trialRoot = trial != null && path.size == 1
            if (!entry.isService || inventory.byId[entry.spec.id] != entry ||
                inventory.resolution[entry.spec.id]?.ready != true ||
                !trialRoot && inventory.sourceGap(entry) != null
            ) return ComputeResult.Failure.SOURCE
            val input = shelf.serviceInput(snapshot, entry, capability, payload, trialRoot)
            return engine.invoke(input, path.lastIndex) bridge@{ raw ->
                currentCoroutineContext().ensureActive()
                if (failure != null) return@bridge errorReply("aborted")
                try {
                    if (!shelf.isCurrent(snapshot)) return@bridge stale()
                    require(raw.size in 1..MESSAGE_LIMIT)
                    val request = PluginJson(raw.pluginUtf8(), maxStringLength = 2048).parse()
                    val value = dispatch(request, entry, path, capability)
                    currentCoroutineContext().ensureActive()
                    if (!shelf.isCurrent(snapshot)) return@bridge stale()
                    if (failure != null) errorReply("service_failed")
                    else {
                        val encoded = value?.let(::quoteJson) ?: "null"
                        """{"ok":true,"value":$encoded}""".encodeToByteArray().also {
                            require(it.size <= RESPONSE_LIMIT)
                        }
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: CacheMiss) {
                    errorReply("cache_miss")
                } catch (denied: SchoolFailure) {
                    failure = denied.result()
                    errorReply("school_" + denied.reason.name.lowercase())
                } catch (_: IllegalArgumentException) {
                    // A guest cannot commit partial writes by catching a rejected operation.
                    failure = ComputeResult.Failure.SERVICE
                    errorReply("rejected")
                }
            }
        }

        private fun stale(): ByteArray {
            failure = ComputeResult.Failure.SOURCE
            return errorReply("aborted")
        }

        private fun errorReply(code: String) = """{"ok":false,"error":"$code"}""".encodeToByteArray()

        private fun PluginObject.value(key: String): String = string(key).also {
            val size = try {
                it.encodeToByteArray(throwOnInvalidSequence = true).size
            } catch (_: CharacterCodingException) {
                throw IllegalArgumentException()
            }
            require(size <= 2048)
        }

        private suspend fun dispatch(
            request: PluginObject,
            entry: Entry,
            path: List<Entry>,
            incoming: String,
        ): String? {
            // A frame seals the invocation. A guest cannot alter data after proposing its UI.
            require(frame == null)
            val operation = request.string("op")
            // Host entry points must never be callable by a nested provider.
            if ("capability" in request.keys) require(!request.string("capability").hostOnly())
            if (probing && operation !in cacheReads) {
                // Older providers sometimes write cache/statistics on every read. They cannot
                // satisfy a side-effect-free lookup. Reject before dispatch, never run that write.
                val permissions = entry.spec.permissions
                if ((operation == "set" || operation == "remove") && "local.storage" in permissions ||
                    (operation == "emit" || operation == "poll") && "local.events" in permissions
                ) {
                    failure = ComputeResult.Failure.SCHOOL_UNAVAILABLE
                    return null
                }
                throw IllegalArgumentException()
            }
            if (subscription) {
                require(operation in if (path.size == 1) subscriptionReads else providerReads)
            } else if (preview) require(operation in previewOperations)
            if (trial != null) {
                if (path.size == 1) {
                    require((operation == "call" || operation == "sources") &&
                        request.string("capability") == trial.capability)
                } else {
                    // Providers may resolve their own authorized inputs and read simulation fixtures.
                    require(operation == "call" || operation == "sources" || operation == "query" || operation == "activation")
                }
            }
            val own = address(entry)
            val grants = entry.spec.permissions
            when (operation) {
                "render", "patch" -> {
                    require(entry.isPage && path.size == 1)
                    try {
                        if (backEvent) require(operation == "render")
                        frame = NativePageCodec.apply(previous, request)
                    } catch (_: IllegalArgumentException) {
                        failure = ComputeResult.Failure.PAGE
                    }
                }
                "chaoxing" -> {
                    request.only("op", "section", "offset", "order", "filter")
                    require(entry.learningAdapter && (path.size == 1 ||
                        path.size == 2 && path.first().learningReader && incoming == CHAOXING_RECORDS))
                    require(++queries <= 8)
                    val section = request.string("section")
                    val offset = request.string("offset")
                    require(section in setOf("summary", "courses", "assignments", "exams"))
                    require(offset.matches(Regex("0|[1-9][0-9]{0,2}|1000")) && (section != "summary" || offset == "0"))
                    val order = if ("order" in request) request.string("order") else null
                    val filter = if ("filter" in request) request.string("filter") else null
                    require(section == "assignments" || order == null && filter == null)
                    require(order == null || order == "course" || order == "deadline")
                    require(filter == null || filter == "all" || filter == "urgent")
                    return snapshot.learning?.read?.invoke(section, offset.toInt(), order, filter, now)
                }
                "query", "propose" -> {
                    val writing = operation == "propose"
                    request.only("op", "session", "operation", "params")
                    val session = request.string("session")
                    val operation = request.string("operation")
                    val declaration = entry.spec.requests.singleOrNull {
                        it.session == session && it.operation == operation
                    }
                    val mode = if (writing) "action" else "query"
                    if ("school.$mode" !in grants || declaration?.mode != mode ||
                        writing && (!entry.isPage || path.size != 1 || control !is PageNode.Button || proposal != null)
                    ) throw SchoolFailure(SchoolError.DENIED)
                    // A composed view can read metadata and content from three selected providers.
                    // Preserve the original budget for direct operations and proposals.
                    val limit = if (!writing && path.size == 3) windows * SOURCE_LIMIT else 4
                    if (++queries > limit) {
                        failure = ComputeResult.Failure.LIMIT
                        return null
                    }
                    val params = PluginJson(request.value("params"), maxStringLength = 128).parse()
                    require(params.keys.size <= 8)
                    val values = params.keys.associateWith { key ->
                        require(parameterName.matches(key))
                        params.value(key).also { require(it.encodeToByteArray().size <= 128) }
                    }
                    if (writing) {
                        proposal = shelf.propose(snapshot, entry, declaration, values)
                        return null
                    }
                    return shelf.query(snapshot, entry, declaration, values, cacheOnly = preview || probing, subscription = subscription)
                }
                "get", "remove", "set" -> {
                    require("local.storage" in grants)
                    val key = request.string("key")
                    if (operation == "set") {
                        request.only("op", "key", "value")
                        tx.set(own, key, request.value("value"))
                    } else {
                        request.only("op", "key")
                        if (operation == "get") return tx.get(own, key)
                        tx.remove(own, key)
                    }
                }
                "activation" -> {
                    request.only("op")
                    // Never pass a gesture through a second service or treat background work as a tap.
                    if (trial != null) return "trial"
                    if (preview || subscription || probing) return "none"
                    val caller = path.first()
                    if (activationSent || path.size != 2 || !caller.canSendActionsTo(entry) ||
                        inventory.config(caller).bindings[incoming].orEmpty().none { it.actions && it.matches(entry) }
                    ) return "none"
                    activationSent = true
                    return when (control) {
                        is PageNode.Form -> "submit"
                        is PageNode.Button, is PageNode.Toggle -> "button"
                        else -> "none"
                    }
                }
                "sourceRevision" -> {
                    request.only("op", "capability")
                    val name = request.string("capability")
                    require(name in entry.spec.sourceModes)
                    return shelf.sourceRevision(snapshot, entry, name)
                }
                "sources" -> {
                    request.only("op", "capability")
                    val name = request.string("capability")
                    require(name in entry.spec.sourceModes)
                    return inventory.serviceProviders(entry, name).joinToString(prefix = "[", postfix = "]") {
                        quoteJson(it.digest)
                    }
                }
                "call" -> {
                    request.only("op", "capability", "payload", "source", "cacheOnly")
                    val cacheOnly = "cacheOnly" in request.keys
                    if (cacheOnly) require(request.string("cacheOnly") == "1" && trial == null)
                    val argument = request.value("payload")
                    val name = request.string("capability")
                    val providers = inventory.serviceProviders(entry, name)
                    val target = requireNotNull(if ("source" in request.keys) {
                        require(name in entry.spec.sourceModes)
                        val token = request.string("source")
                        providers.singleOrNull { it.digest == token }
                    } else providers.firstOrNull())
                    require(target !in path)
                    if (target.usesLearning || name == CHAOXING_RECORDS) {
                        require(path.size == 1 && entry.learningReader && target.learningAdapter && name == CHAOXING_RECORDS)
                        if (snapshot.learning?.fetchedAt == null) {
                            // An empty reply still counts against the shared invocation budget.
                            if (++calls > maxCalls) failure = ComputeResult.Failure.LIMIT
                            return null
                        }
                    }
                    // A cache lookup and all descendants are read-only. Only a host-reported
                    // absence of local data is recoverable. Authorization errors remain fatal.
                    val outerProbe = probing
                    probing = outerProbe || cacheOnly
                    val response = try {
                        invoke(target, path + target, name, argument)
                    } finally {
                        probing = outerProbe
                    }
                    if (cacheOnly && !outerProbe && failure == ComputeResult.Failure.SCHOOL_UNAVAILABLE) {
                        currentCoroutineContext().ensureActive()
                        check(shelf.isCurrent(snapshot))
                        failure = null
                        throw CacheMiss()
                    }
                    when (response) {
                        is ComputeResult.Page -> failure = ComputeResult.Failure.PAGE
                        is ComputeResult.Text -> {
                            if (trial != null && path.size == 1) called = true
                            return response.value
                        }
                        is ComputeResult.Failure -> if (failure == null) failure = response
                    }
                }
                "emit" -> {
                    request.only("op", "topic", "value")
                    require(path.size >= 2)
                    val parent = path[path.lastIndex - 1]
                    require("local.events" in grants && "local.events" in parent.spec.permissions)
                    tx.emit(own, address(parent), incoming, request.string("topic"), request.value("value"))
                }
                "poll" -> {
                    request.only("op", "capability", "topic")
                    val name = request.string("capability")
                    val target = requireNotNull(inventory.serviceProvider(entry, name))
                    require("local.events" in grants && "local.events" in target.spec.permissions)
                    return tx.poll(address(target), own, name, request.string("topic"))
                }
                else -> throw IllegalArgumentException()
            }
            return null
        }
    }
}
