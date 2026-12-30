package com.sh1roko.sdjupocket.dev

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.Parcel
import android.os.Process
import android.os.RemoteException
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Each interpreter gets one unguessable callback. No Binder thread waits for a provider. */
internal object ComputeRunner {
    private val workers = listOf(ComputeService::class.java, ProviderService::class.java, NestedProviderService::class.java)
    private val lanes = workers.map { Mutex() }
    private data class Message(val code: Int, val bytes: ByteArray)

    suspend fun run(
        context: Context,
        input: Computation,
        // Instrumentation also exercises the fallback on newer Android versions.
        legacyBinding: Boolean = false,
        depth: Int = 0,
        exchange: (suspend (ByteArray) -> ByteArray)? = null,
    ): ComputeResult = lanes[depth].withLock {
        withContext(Dispatchers.Main.immediate) {
            val resultLimit = if (exchange != null && (depth > 0 || input.extendedResult))
                ComputeResult.SERVICE_REPLY else ComputeResult.MAX_REPLY
            val messages = Channel<Message>(1)
            var worker: IBinder? = null
            val useLegacy = legacyBinding || Build.VERSION.SDK_INT < 29
            var workerDeath: CompletableDeferred<Unit>? = null
            val callback = object : Binder() {
                override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                    if (code != COMPLETE && !(code == REQUEST && exchange != null)) {
                        return super.onTransact(code, data, reply, flags)
                    }
                    data.enforceInterface(PROTOCOL)
                    val uid = getCallingUid()
                    if (uid == Process.myUid() || (Build.VERSION.SDK_INT >= 34 && !Process.isIsolatedUid(uid))) {
                        return false
                    }
                    val limit = if (code == COMPLETE) resultLimit else MESSAGE_LIMIT
                    if (data.dataAvail() !in 5..limit + 7) return false
                    val bytes = data.createByteArray() ?: return false
                    return bytes.size in 1..limit && data.dataAvail() == 0 &&
                        messages.trySend(Message(code, bytes)).isSuccess
                }
            }
            val connection = object : ServiceConnection {
                private fun unavailable() { messages.close() }
                override fun onServiceDisconnected(name: ComponentName) = unavailable()
                override fun onBindingDied(name: ComponentName) = unavailable()
                override fun onNullBinding(name: ComponentName) = unavailable()
                override fun onServiceConnected(name: ComponentName, service: IBinder) {
                    if (!isActive || worker != null) return
                    worker = service
                    val data = Parcel.obtain()
                    try {
                        if (useLegacy) {
                            val death = CompletableDeferred<Unit>()
                            service.linkToDeath({ death.complete(Unit) }, 0)
                            workerDeath = death
                        }
                        data.writeInterfaceToken(PROTOCOL)
                        data.writeStrongBinder(callback)
                        data.writeByteArray(input.source)
                        data.writeByteArray(input.preferences)
                        val op = if (exchange == null) EXECUTE else INVOKE
                        if (!service.transact(op, data, null, IBinder.FLAG_ONEWAY)) unavailable()
                    } catch (_: RemoteException) {
                        unavailable()
                    } finally {
                        data.recycle()
                    }
                }
            }
            val app = context.applicationContext
            val intent = Intent(app, workers[depth])
            try {
                val bound = if (Build.VERSION.SDK_INT >= 29 && !legacyBinding) {
                    val instance = "job" + UUID.randomUUID().toString().replace("-", "")
                    app.bindIsolatedService(intent, Context.BIND_AUTO_CREATE, instance, app.mainExecutor, connection)
                } else {
                    app.bindService(intent, connection, Context.BIND_AUTO_CREATE)
                }
                if (!bound) ComputeResult.Failure.UNAVAILABLE
                else withTimeoutOrNull(if (exchange == null) 4_000L else SERVICE_TIMEOUT_MS) {
                    repeat(33) { index ->
                        val message = messages.receiveCatching().getOrNull()
                            ?: return@withTimeoutOrNull ComputeResult.Failure.UNAVAILABLE
                        if (message.code == COMPLETE) return@withTimeoutOrNull ComputeResult.decode(message.bytes, resultLimit)
                        if (exchange == null || index >= 32) return@withTimeoutOrNull ComputeResult.Failure.LIMIT
                        val response = withContext(Dispatchers.IO) { exchange(message.bytes) }
                        if (response.size !in 1..RESPONSE_LIMIT) return@withTimeoutOrNull ComputeResult.Failure.CONTRACT
                        val data = Parcel.obtain()
                        try {
                            data.writeInterfaceToken(PROTOCOL)
                            data.writeByteArray(response)
                            if (worker?.transact(RESPONSE, data, null, IBinder.FLAG_ONEWAY) != true) {
                                return@withTimeoutOrNull ComputeResult.Failure.UNAVAILABLE
                            }
                        } finally {
                            data.recycle()
                        }
                    }
                    ComputeResult.Failure.LIMIT
                } ?: ComputeResult.Failure.TIMEOUT
            } catch (_: RemoteException) {
                ComputeResult.Failure.UNAVAILABLE
            } catch (_: SecurityException) {
                ComputeResult.Failure.UNAVAILABLE
            } catch (_: IllegalArgumentException) {
                ComputeResult.Failure.UNAVAILABLE
            } finally {
                messages.cancel()
                try {
                    app.unbindService(connection)
                } catch (_: IllegalArgumentException) {
                    // A rejected bind may not have registered the connection.
                }
                // Android 8–9 cannot address a fresh instance by name. Avoid rebinding to a
                // one-shot worker while its onUnbind is still queued, including on cancellation.
                workerDeath?.let { death ->
                    withContext(NonCancellable) {
                        withTimeoutOrNull(750L) { death.await() }
                    }
                }
            }
        }
    }
}
