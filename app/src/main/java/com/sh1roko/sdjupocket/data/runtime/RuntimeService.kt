package com.sh1roko.sdjupocket.data.runtime

import android.app.Service
import android.content.Intent
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.util.Log
import github.ryf5584.wxruntime.core.RustCore
import org.json.JSONObject
import java.io.File
import kotlin.concurrent.withLock

/** Foreground host for the imported runtime. The process name is spoofed for the gate. */
class RuntimeService : Service() {
    private lateinit var worker: HandlerThread
    private lateinit var messenger: Messenger
    private var initialized = false
    private var initializedPath: String? = null
    private lateinit var runtimeDirectory: File

    override fun onCreate() {
        super.onCreate()
        worker = HandlerThread("electricity-runtime").apply { start() }
        messenger = Messenger(Handler(worker.looper) { request ->
            val reply = Message.obtain(null, request.what)
            try {
                val data = request.data
                if (request.what != INITIALIZE && request.what != CLEAR && request.what != SHUTDOWN) {
                    check(initialized)
                }
                val result = ElectricityRuntimeBootstrap.coreLock.withLock {
                    when (request.what) {
                        INITIALIZE -> initialize(File(data.getString("path") ?: ""))
                        START -> startLogin()
                        POLL -> poll(data.getString("session") ?: "")
                        REQUEST_CODE -> requestCode()
                        RENEW_SESSION -> {
                            check(ElectricityRuntimeBootstrap.renewSession(runtimeDirectory))
                            "renewed"
                        }
                        CLEAR -> {
                            val staging = ElectricityRuntimeBootstrap.activeApk(this)?.parentFile?.parentFile
                            val session = RuntimeApkLayout.sessionDirectory(noBackupFilesDir, staging)
                            check(!session.exists() || session.deleteRecursively())
                            initialized = false
                            "cleared"
                        }
                        SHUTDOWN -> "stopped"
                        else -> ""
                    }
                }
                reply.data.putString("result", result)
                reply.data.putBoolean("ok", true)
            } catch (error: Throwable) {
                // Diagnostics stay at the phase/category level; no credentials or payloads.
                Log.w(TAG, "command=" + request.what + " failed: " + error.javaClass.simpleName)
                reply.data.putBoolean("ok", false)
            }
            try { request.replyTo?.send(reply) } catch (_: Exception) { }
            if ((request.what == CLEAR || request.what == SHUTDOWN) && reply.data.getBoolean("ok")) {
                // The reply is a oneway binder transaction. Let it reach the client before
                // the process exits; an immediate exit can drop the ack and make a valid
                // import look like a failed one.
                Handler(Looper.getMainLooper()).postDelayed({
                    android.os.Process.killProcess(android.os.Process.myPid())
                }, 300)
            }
            true
        })
    }

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    private fun initialize(apk: File): String {
        if (initialized) {
            check(initializedPath == apk.canonicalPath)
            return "ready"
        }
        runtimeDirectory = ElectricityRuntimeBootstrap.initialize(this, apk)
        initialized = true
        initializedPath = apk.canonicalPath
        return "ready"
    }

    /**
     * WeAppDev 2.4.0 needs a channel name for every QR session and advertises its enabled
     * channels first. Pick the runtime's default, then fail over through the others; the
     * older builds keep the single-channel entry point.
     */
    private fun startLogin(): String {
        if (!ElectricityRuntimeBootstrap.hasLoginChannels()) return RustCore.ii01i0iOloili01OoO0oi1OO()
        val listing = runCatching { RustCore.l0i1O0l1i0O1l0i0O1l0i0O() }.getOrNull()
        val candidates = RuntimeLoginChannels.candidates(listing)
        if (candidates.isEmpty()) {
            return JSONObject()
                .put("ok", false)
                .put("error", "no_login_channel")
                .put("message", "当前没有可用的微信登录渠道，请稍后重试")
                .toString()
        }
        for (channel in candidates) {
            val raw = try {
                RustCore.o1i0l0O1l0i0O1l0i0O1l0i(channel) ?: continue
            } catch (error: Throwable) {
                Log.w(TAG, "stage=start-login error=" + error.javaClass.simpleName)
                continue
            }
            val parsed = runCatching { JSONObject(raw) }.getOrNull()
            if (parsed != null && RuntimeReply.challenge(parsed, requireOk = true) != null) {
                Log.i(TAG, "stage=start-login ok=true")
                return JSONObject().put("session_id", parsed.getString("session_id"))
                    .put("qr_b64", parsed.getString("qr_b64"))
                    .put("expires_in", parsed.getLong("expires_in")).toString()
            }
            Log.w(TAG, "stage=start-login ok=false")
        }
        return JSONObject().put("ok", false).toString()
    }

    private fun poll(session: String): String {
        val result = JSONObject(RustCore.oioio0ool10ol0O00ii0i1Ol(session))
        if (result.optString("status") in setOf("authorized", "confirmed")) {
            check(!result.has("ok") || result.optBoolean("ok"))
            val finish = JSONObject(RustCore.i0oo0i11ilO1o0O1il10i0iO(runtimeDirectory.absolutePath))
            check(finish.optBoolean("ok", true))
            return requestCode(recover = false)
        }
        return result.toString()
    }

    private fun requestCode(recover: Boolean = true): String {
        val code = ElectricityRuntimeBootstrap.requestLoginCode(runtimeDirectory, recover)
        val parsed = JSONObject(code)
        return JSONObject().put("ret", 0).put("code", checkNotNull(RuntimeReply.loginCode(parsed))).toString()
    }

    override fun onDestroy() {
        worker.quitSafely()
        super.onDestroy()
        android.os.Process.killProcess(android.os.Process.myPid())
    }

    companion object {
        private const val TAG = "ElecRuntime"
        const val APPID = "wxc32a5fd3f25dafaa"
        const val INITIALIZE = 1
        const val START = 2
        const val POLL = 3
        const val CLEAR = 4
        const val SHUTDOWN = 5
        const val REQUEST_CODE = 6
        const val RENEW_SESSION = 7
    }
}
