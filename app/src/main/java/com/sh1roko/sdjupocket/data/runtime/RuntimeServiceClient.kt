package com.sh1roko.sdjupocket.data.runtime

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** Keeps the service bound while this client is in use. Call close when finished. */
class RuntimeServiceClient(context: Context) {
    private val context = context.applicationContext
    private var service: Messenger? = null
    private var connection: ServiceConnection? = null

    suspend fun connect(): Boolean = withContext(Dispatchers.Main) {
        if (service != null) return@withContext true
        withTimeoutOrNull(10_000) {
            suspendCancellableCoroutine { continuation ->
                val next = object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                        service = Messenger(binder)
                        if (continuation.isActive) continuation.resume(true)
                    }
                    override fun onServiceDisconnected(name: ComponentName) { service = null }
                    override fun onBindingDied(name: ComponentName) { service = null }
                    override fun onNullBinding(name: ComponentName) {
                        if (continuation.isActive) continuation.resume(false)
                    }
                }
                connection = next
                if (!context.bindService(Intent(context, RuntimeService::class.java), next, Context.BIND_AUTO_CREATE)) {
                    connection = null
                    continuation.resume(false)
                }
                continuation.invokeOnCancellation { close() }
            }
        } ?: false
    }

    suspend fun request(command: Int, data: Bundle = Bundle()): String? = withContext(Dispatchers.Main) {
        if (!connect()) return@withContext null
        // A local IPC deadline is a failed operation. Only caller cancellation should
        // cancel the view-model job and skip its normal error handling.
        withTimeoutOrNull(45_000) {
            suspendCancellableCoroutine { continuation ->
                val response = Messenger(Handler(Looper.getMainLooper()) { message ->
                    if (continuation.isActive) {
                        continuation.resume(if (message.data.getBoolean("ok")) message.data.getString("result") else null)
                    }
                    true
                })
                val message = Message.obtain(null, command).apply { this.data = data; replyTo = response }
                try { service?.send(message) ?: continuation.resume(null) }
                catch (_: Exception) { continuation.resume(null) }
            }
        }
    }

    /** SHUTDOWN replies before the worker exits. Don't bind a new login to that dying worker. */
    suspend fun shutdownAfterCheck(): Boolean = withContext(Dispatchers.Main) {
        val binder = service?.binder ?: return@withContext false
        val stopped = try {
            request(RuntimeService.SHUTDOWN) == "stopped"
        } finally {
            close()
        }
        stopped && withTimeoutOrNull(2_000) {
            while (binder.isBinderAlive) delay(25)
            true
        } == true
    }

    fun close() {
        connection?.let { runCatching { context.unbindService(it) } }
        connection = null
        service = null
    }
}
