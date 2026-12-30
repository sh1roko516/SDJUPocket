package com.sh1roko.sdjupocket.dev

import com.sh1roko.sdjupocket.extensions.PluginJson
import com.sh1roko.sdjupocket.extensions.PluginObject
import com.sh1roko.sdjupocket.extensions.pluginUtf8
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal data class ServiceSnapshot(
    val inventory: Inventory,
    val generation: Long,
    val tx: ServiceStore.Transaction,
)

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

/** One user action owns the transaction, the grant snapshot and all nested interpreter lifetimes. */
internal class ServiceRuntime(private val shelf: ExtensionShelf, private val engine: ServiceInterpreter) {
    suspend fun run(entry: Entry): ComputeResult = withContext(Dispatchers.IO) {
        try {
            withTimeoutOrNull(10_000L) {
                val snapshot = shelf.snapshot()
                val session = Session(snapshot)
                val output = session.invoke(entry, listOf(entry))
                currentCoroutineContext().ensureActive()
                session.failure?.let { return@withTimeoutOrNull it }
                if (output is ComputeResult.Text) {
                    val context = currentCoroutineContext()
                    shelf.commit(snapshot) { context.isActive }
                }
                output
            } ?: ComputeResult.Failure.TIMEOUT
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: ServiceStore.Damaged) {
            ComputeResult.Failure.DAMAGED
        } catch (_: Exception) {
            ComputeResult.Failure.STORAGE
        }
    }

    private inner class Session(private val snapshot: ServiceSnapshot) {
        private val inventory = snapshot.inventory
        private val tx = snapshot.tx
        private var calls = 0
        var failure: ComputeResult.Failure? = null
            private set

        suspend fun invoke(
            entry: Entry,
            path: List<Entry>,
            capability: String = "",
            payload: String = "",
        ): ComputeResult {
            if (++calls > 8 || path.size > 3) return ComputeResult.Failure.LIMIT
            if (!entry.isService || inventory.byId[entry.spec.id] != entry ||
                inventory.resolution[entry.spec.id]?.ready != true ||
                inventory.missingSource(entry) != null
            ) return ComputeResult.Failure.SOURCE
            val input = shelf.serviceInput(snapshot, entry, capability, payload)
            return engine.invoke(input, path.lastIndex) bridge@{ raw ->
                currentCoroutineContext().ensureActive()
                if (failure != null) return@bridge errorReply("aborted")
                if (!shelf.isCurrent(snapshot)) return@bridge stale()
                try {
                    require(raw.size in 1..MESSAGE_LIMIT)
                    val request = PluginJson(raw.pluginUtf8(), maxStringLength = 2048).parse()
                    val value = dispatch(request, entry, path, capability)
                    currentCoroutineContext().ensureActive()
                    if (!shelf.isCurrent(snapshot)) return@bridge stale()
                    if (failure != null) errorReply("service_failed")
                    else {
                        val encoded = value?.let(::quoteJson) ?: "null"
                        """{"ok":true,"value":$encoded}""".encodeToByteArray().also {
                            require(it.size <= MESSAGE_LIMIT)
                        }
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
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
            val operation = request.string("op")
            val own = entry.digest
            val grants = entry.spec.permissions
            when (operation) {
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
                "call" -> {
                    request.only("op", "capability", "payload")
                    val name = request.string("capability")
                    val target = requireNotNull(inventory.serviceProvider(entry, name))
                    require(target !in path)
                    val response = invoke(target, path + target, name, request.value("payload"))
                    when (response) {
                        is ComputeResult.Text -> return response.value
                        is ComputeResult.Failure -> if (failure == null) failure = response
                    }
                }
                "emit" -> {
                    request.only("op", "topic", "value")
                    require(path.size >= 2)
                    val parent = path[path.lastIndex - 1]
                    require("local.events" in grants && "local.events" in parent.spec.permissions)
                    tx.emit(own, parent.digest, incoming, request.string("topic"), request.value("value"))
                }
                "poll" -> {
                    request.only("op", "capability", "topic")
                    val name = request.string("capability")
                    val target = requireNotNull(inventory.serviceProvider(entry, name))
                    require("local.events" in grants && "local.events" in target.spec.permissions)
                    return tx.poll(target.digest, own, name, request.string("topic"))
                }
                else -> throw IllegalArgumentException()
            }
            return null
        }
    }
}
