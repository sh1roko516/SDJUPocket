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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** A short-lived capability to return only one bounded UTF-8 message to the waiting call. */
internal object ComputeRunner {
    private val lane = Mutex()

    suspend fun run(
        context: Context,
        input: Computation,
        // Instrumentation also exercises the fallback on newer Android versions.
        legacyBinding: Boolean = false,
    ): ComputeResult = lane.withLock {
        withContext(Dispatchers.Main.immediate) {
            val result = CompletableDeferred<ComputeResult>()
            val useLegacy = legacyBinding || Build.VERSION.SDK_INT < 29
            var workerDeath: CompletableDeferred<Unit>? = null
            val callback = object : Binder() {
                override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                    if (code != COMPLETE) return super.onTransact(code, data, reply, flags)
                    data.enforceInterface(PROTOCOL)
                    val uid = getCallingUid()
                    if (uid == Process.myUid() || (Build.VERSION.SDK_INT >= 34 && !Process.isIsolatedUid(uid))) {
                        return false
                    }
                    if (result.isCompleted || data.dataAvail() !in 5..ComputeResult.MAX_REPLY + 7) return false
                    val bytes = data.createByteArray() ?: return false
                    return data.dataAvail() == 0 && result.complete(ComputeResult.decode(bytes))
                }
            }
            val connection = object : ServiceConnection {
                private fun unavailable() { result.complete(ComputeResult.Failure.UNAVAILABLE) }
                override fun onServiceDisconnected(name: ComponentName) = unavailable()
                override fun onBindingDied(name: ComponentName) = unavailable()
                override fun onNullBinding(name: ComponentName) = unavailable()
                override fun onServiceConnected(name: ComponentName, service: IBinder) {
                    if (result.isCompleted) return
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
                        if (!service.transact(EXECUTE, data, null, IBinder.FLAG_ONEWAY)) unavailable()
                    } catch (_: RemoteException) {
                        unavailable()
                    } finally {
                        data.recycle()
                    }
                }
            }
            val app = context.applicationContext
            val intent = Intent(app, ComputeService::class.java)
            try {
                val bound = if (Build.VERSION.SDK_INT >= 29 && !legacyBinding) {
                    val instance = "job" + UUID.randomUUID().toString().replace("-", "")
                    app.bindIsolatedService(intent, Context.BIND_AUTO_CREATE, instance, app.mainExecutor, connection)
                } else {
                    app.bindService(intent, connection, Context.BIND_AUTO_CREATE)
                }
                if (!bound) ComputeResult.Failure.UNAVAILABLE
                else withTimeoutOrNull(4_000L) { result.await() } ?: ComputeResult.Failure.TIMEOUT
            } catch (_: SecurityException) {
                ComputeResult.Failure.UNAVAILABLE
            } catch (_: IllegalArgumentException) {
                ComputeResult.Failure.UNAVAILABLE
            } finally {
                result.cancel()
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
