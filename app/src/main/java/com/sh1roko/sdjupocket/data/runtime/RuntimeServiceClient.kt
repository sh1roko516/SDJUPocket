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
import android.os.RemoteException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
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
        // The worker replies and then stops itself; treat the observed process exit as the
        // authoritative success signal so a late or lost oneway reply cannot fail a valid
        // import. The service delays its own exit just enough to flush the reply.
        try {
            request(RuntimeService.SHUTDOWN)
        } finally {
            close()
        }
        var died = awaitBinderDeath(binder, 2_000)
        if (!died) {
            killOwnedRuntimeProcesses()
            died = awaitBinderDeath(binder, 2_000)
        }
        android.util.Log.i("ElecRuntime", "stage=shutdown-finished died=" + died)
        died
    }

    private suspend fun awaitBinderDeath(binder: IBinder, timeoutMs: Long): Boolean =
        withTimeoutOrNull(timeoutMs) {
            // isBinderAlive() is not authoritative: a proxy can keep reporting alive after the
            // remote process died unless a death recipient is registered.
            suspendCancellableCoroutine<Boolean> { continuation ->
                val recipient = IBinder.DeathRecipient {
                    if (continuation.isActive) continuation.resume(true)
                }
                try {
                    binder.linkToDeath(recipient, 0)
                } catch (_: RemoteException) {
                    if (continuation.isActive) continuation.resume(true)
                    return@suspendCancellableCoroutine
                }
                continuation.invokeOnCancellation {
                    runCatching { binder.unlinkToDeath(recipient, 0) }
                }
            }
        } ?: false

    /**
     * Best-effort kill of a runtime worker left behind by a lost shutdown ack. Only processes
     * with this app's own UID and the runtime's spoofed process name are eligible, so a user
     * installed WeAppDev app can never match.
     */
    private fun killOwnedRuntimeProcesses() {
        val myUid = android.os.Process.myUid()
        val myPid = android.os.Process.myPid()
        var count = 0
        File("/proc").listFiles()?.forEach { entry ->
            val pid = entry.name.toIntOrNull() ?: return@forEach
            if (pid == myPid) return@forEach
            val cmd = runCatching { File(entry, "cmdline").readText().trim('\u0000') }.getOrNull()
            if (cmd != RuntimeApkIdentity.PACKAGE_NAME) return@forEach
            val uid = runCatching {
                File(entry, "status").useLines { lines ->
                    lines.firstOrNull { it.startsWith("Uid:") }
                        ?.removePrefix("Uid:")?.trim()?.split(Regex("\\s+"))?.firstOrNull()?.toIntOrNull()
                }
            }.getOrNull()
            if (uid != myUid) return@forEach
            runCatching { android.os.Process.killProcess(pid) }
            count++
        }
        if (count > 0) android.util.Log.i("ElecRuntime", "stage=shutdown-fallback-killed count=" + count)
    }

    fun close() {
        connection?.let { runCatching { context.unbindService(it) } }
        connection = null
        service = null
    }
}
