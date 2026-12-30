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
import java.util.concurrent.atomic.AtomicBoolean

@Keep
internal object QuickJs {
    init { System.loadLibrary("pocket_compute") }
    external fun compute(script: ByteArray, settingsJson: ByteArray): ByteArray
}

internal const val PROTOCOL = "com.sh1roko.sdjupocket.compute.v1"
internal const val EXECUTE = IBinder.FIRST_CALL_TRANSACTION
internal const val COMPLETE = EXECUTE + 1

/** One bound instance accepts one request. Neither JS objects nor arbitrary Bundles cross Binder. */
class ComputeService : Service() {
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
            if (code != EXECUTE) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(PROTOCOL)
            if (!isolated || Binder.getCallingUid() == Process.myUid() || !started.compareAndSet(false, true)) {
                return false
            }
            // A hard stop also covers native code paths which do not poll the JS interrupt hook.
            main.postDelayed(::terminateWorker, 2_000L)
            val callback = data.readStrongBinder() ?: return false
            val source = data.createByteArray() ?: return false
            val preferences = data.createByteArray() ?: return false
            if (data.dataAvail() != 0 || source.size !in 1..131072 || preferences.size !in 2..16384) return false
            Thread(null, {
                val result = try {
                    QuickJs.compute(source, preferences)
                } catch (_: LinkageError) {
                    byteArrayOf(5)
                }
                val message = Parcel.obtain()
                try {
                    message.writeInterfaceToken(PROTOCOL)
                    message.writeByteArray(if (result.size in 1..ComputeResult.MAX_REPLY) result else byteArrayOf(4))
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
