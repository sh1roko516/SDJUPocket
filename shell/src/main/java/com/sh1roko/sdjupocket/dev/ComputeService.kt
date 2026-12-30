package com.sh1roko.sdjupocket.dev

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.Process
import android.os.RemoteException
import androidx.annotation.Keep
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

@Keep
internal object QuickJs {
    init { System.loadLibrary("pocket_compute") }
    external fun compute(script: ByteArray, settingsJson: ByteArray): ByteArray
    external fun invoke(script: ByteArray, input: ByteArray, bridge: ServiceBridge): ByteArray
}

internal const val PROTOCOL = "com.sh1roko.sdjupocket.compute.v1"
internal const val EXECUTE = IBinder.FIRST_CALL_TRANSACTION
internal const val COMPLETE = EXECUTE + 1
internal const val INVOKE = EXECUTE + 2
internal const val REQUEST = EXECUTE + 3
internal const val RESPONSE = EXECUTE + 4
internal const val MESSAGE_LIMIT = 16 * 1024
// A 12 KiB service reply may need quoting when carried in a bridge response.
internal const val RESPONSE_LIMIT = 32 * 1024
// The outer limit includes waiting for a nested, authenticated school request and process startup.
// The native JS execution budget is unchanged. Keep its wall deadline inside the worker watchdog.
internal const val SERVICE_TIMEOUT_MS = 27_000L

// Separate component names also support nested isolated calls before bindIsolatedService (API 29).
class ProviderService : ComputeService()
class NestedProviderService : ComputeService()

@Keep
internal class ServiceBridge(private val host: IBinder) {
    private val pending = AtomicReference<CompletableFuture<ByteArray>?>()

    fun accept(bytes: ByteArray): Boolean = pending.get()?.complete(bytes) == true

    // Only the interpreter thread waits. Both Binder calls use one-way transactions.
    fun exchange(request: ByteArray): ByteArray {
        if (request.size !in 1..MESSAGE_LIMIT) return byteArrayOf()
        val response = CompletableFuture<ByteArray>()
        if (!pending.compareAndSet(null, response)) return byteArrayOf()
        val message = Parcel.obtain()
        return try {
            message.writeInterfaceToken(PROTOCOL)
            message.writeByteArray(request)
            if (!host.transact(REQUEST, message, null, IBinder.FLAG_ONEWAY)) byteArrayOf()
            else response.get(24, TimeUnit.SECONDS)
        } catch (_: Exception) {
            byteArrayOf()
        } finally {
            pending.set(null)
            message.recycle()
        }
    }
}

/** One bound instance accepts one request. Neither JS objects nor arbitrary Bundles cross Binder. */
open class ComputeService : Service() {
    @Volatile private var bridge: ServiceBridge? = null
    private val started = AtomicBoolean()
    private val main = Handler(Looper.getMainLooper())
    private val isolated by lazy {
        if (Build.VERSION.SDK_INT >= 28) Process.isIsolated() else Process.myUid() != applicationInfo.uid
    }

    private fun terminateWorker() {
        if (isolated) Process.killProcess(Process.myPid())
    }

    private val endpoint = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == RESPONSE) {
                data.enforceInterface(PROTOCOL)
                if (data.dataAvail() !in 5..RESPONSE_LIMIT + 4) return false
                val bytes = data.createByteArray() ?: return false
                return data.dataAvail() == 0 && bridge?.accept(bytes) == true
            }
            if (code != EXECUTE && code != INVOKE) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(PROTOCOL)
            if (!isolated || Binder.getCallingUid() == Process.myUid() || !started.compareAndSet(false, true)) {
                return false
            }
            // A hard stop also covers native code paths which do not poll the JS interrupt hook.
            main.postDelayed(::terminateWorker, if (code == INVOKE) 25_000L else 2_000L)
            val callback = data.readStrongBinder() ?: return false
            val source = data.createByteArray() ?: return false
            val preferences = data.createByteArray() ?: return false
            val limit = if (code == INVOKE) 32768 else 16384
            if (data.dataAvail() != 0 || source.size !in 1..131072 || preferences.size !in 2..limit) return false
            Thread(null, {
                val result = try {
                    if (code == INVOKE) {
                        val port = ServiceBridge(callback)
                        bridge = port
                        QuickJs.invoke(source, preferences, port)
                    } else QuickJs.compute(source, preferences)
                } catch (_: LinkageError) {
                    byteArrayOf(5)
                }
                val message = Parcel.obtain()
                try {
                    message.writeInterfaceToken(PROTOCOL)
                    val cap = if (code == INVOKE) ComputeResult.SERVICE_REPLY else ComputeResult.MAX_REPLY
                    message.writeByteArray(if (result.size in 1..cap) result else byteArrayOf(4))
                    callback.transact(COMPLETE, message, null, IBinder.FLAG_ONEWAY)
                } catch (_: RemoteException) {
                    // The caller left the page.
                } finally {
                    message.recycle()
                }
            }, "plugin-compute", 2L * 1024 * 1024).start()
            return true
        }
    }

    override fun onBind(intent: Intent): IBinder? = if (isolated) endpoint else null

    override fun onUnbind(intent: Intent): Boolean {
        terminateWorker()
        return false
    }
}
