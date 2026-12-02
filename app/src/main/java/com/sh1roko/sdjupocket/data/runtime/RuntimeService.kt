package com.sh1roko.sdjupocket.data.runtime

import android.app.Service
import android.content.Intent
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Message
import android.os.Messenger
import android.system.Os
import android.system.OsConstants
import github.ryf5584.wxruntime.core.RustCore
import github.ryf5584.wxruntime.core.WadGate
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.util.zip.ZipFile

/** This process contains native crashes. It shares the application's UID and permissions. */
class RuntimeService : Service() {
    private lateinit var worker: HandlerThread
    private lateinit var messenger: Messenger
    private var initialized = false
    private var initializedPath: String? = null
    private val runtimeDirectory by lazy { File(noBackupFilesDir, "electricity-runtime-session").apply { mkdirs() } }

    override fun onCreate() {
        super.onCreate()
        worker = HandlerThread("electricity-runtime").apply { start() }
        messenger = Messenger(Handler(worker.looper) { request ->
            val reply = Message.obtain(null, request.what)
            try {
                val data = request.data
                reply.data.putString("result", when (request.what) {
                    INITIALIZE -> initialize(File(data.getString("path") ?: ""))
                    START -> RustCore.ii01i0iOloili01OoO0oi1OO()
                    POLL -> poll(data.getString("session") ?: "")
                    REQUEST_CODE -> requestCode()
                    CLEAR -> {
                        check(runtimeDirectory.deleteRecursively())
                        "cleared"
                    }
                    SHUTDOWN -> "stopped"
                    else -> ""
                })
                reply.data.putBoolean("ok", true)
            } catch (_: Throwable) {
                reply.data.putBoolean("ok", false)
            }
            try { request.replyTo?.send(reply) } catch (_: Exception) { }
            if ((request.what == CLEAR || request.what == SHUTDOWN) && reply.data.getBoolean("ok")) {
                android.os.Process.killProcess(android.os.Process.myPid())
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
        val allowed = File(noBackupFilesDir, "electricity-runtime-import").canonicalPath + File.separator
        require(apk.canonicalPath.startsWith(allowed) && apk.name == "base.apk" && apk.isFile)
        val mapping = FileInputStream(apk).use {
            Os.mmap(0x100000000L, 4096, OsConstants.PROT_READ, OsConstants.MAP_PRIVATE or 0x100000, it.fd, 0)
        }
        val firstBase = File("/proc/self/maps").useLines { lines -> lines.firstOrNull { it.endsWith("/base.apk") } }
        require(firstBase?.endsWith(apk.canonicalPath) == true) { "runtime mapping unavailable" }
        check(mapping != 0L)
        ZipFile(apk).use { zip ->
            fun entry(name: String, max: Int): ByteArray {
                val entry = zip.getEntry(name) ?: error("missing entry")
                require(entry.size in 0..max.toLong())
                return zip.getInputStream(entry).use { input ->
                    val bytes = input.readBytes()
                    require(bytes.size <= max)
                    bytes
                }
            }
            val gate = entry("lib/arm64-v8a/libwad_gate.so", 2_000_000)
            val core = entry("assets/wxadpkg/wx7c8d593b2c3a7703/core-100.log", 20_000_000)
            val guard = entry("assets/wxadpkg/wx7c8d593b2c3a7703/guard-100.log", 2_000_000)
            val gateFile = File(runtimeDirectory, "libwad_gate.so")
            if (gateFile.exists()) check(gateFile.delete())
            gateFile.outputStream().use { output ->
                check(gateFile.setReadOnly())
                output.write(gate)
            }
            System.load(gateFile.absolutePath)
            // Outputs from a previous process were made read-only for Android's
            // dynamic-code loading rules. Remove them before gS recreates them.
            listOf("wad_core.so", "wad_guard.so").forEach { name ->
                val prior = File(runtimeDirectory, name)
                if (prior.exists()) check(prior.delete())
            }
            val unlocked = JSONObject(WadGate.gS(core, guard, runtimeDirectory.absolutePath, 100))
            check(unlocked.optBoolean("ok"))
            val guardFile = File(unlocked.getString("guard"))
            val coreFile = File(unlocked.getString("core"))
            check(guardFile.canonicalPath.startsWith(runtimeDirectory.canonicalPath + File.separator))
            check(coreFile.canonicalPath.startsWith(runtimeDirectory.canonicalPath + File.separator))
            check(guardFile.setReadOnly() && coreFile.setReadOnly())
            System.load(guardFile.absolutePath)
            System.load(coreFile.absolutePath)
        }
        val init = JSONObject(RustCore.loi11Ooool00oolli1lOiOlO(runtimeDirectory.absolutePath))
        check(init.optBoolean("ok", true))
        RustCore.ilO1l1olOioO10l1iOl1ilOl()
        initialized = true
        initializedPath = apk.canonicalPath
        return "ready"
    }

    private fun poll(session: String): String {
        val result = JSONObject(RustCore.oioio0ool10ol0O00ii0i1Ol(session))
        if (result.optString("status") in setOf("authorized", "confirmed")) {
            val finish = JSONObject(RustCore.i0oo0i11ilO1o0O1il10i0iO(runtimeDirectory.absolutePath))
            check(finish.optBoolean("ok", true))
            return requestCode()
        }
        return result.toString()
    }

    private fun requestCode(): String {
        val code = RustCore.o1iOl0i1OlO0l1iOoi10Ool1(JSONObject().put("appid", "wxc32a5fd3f25dafaa").toString())
        val parsed = JSONObject(code)
        check(parsed.optInt("ret", Int.MIN_VALUE) == 0 && parsed.optString("code").isNotBlank())
        return code
    }

    override fun onDestroy() {
        worker.quitSafely()
        super.onDestroy()
        android.os.Process.killProcess(android.os.Process.myPid())
    }

    companion object {
        const val INITIALIZE = 1
        const val START = 2
        const val POLL = 3
        const val CLEAR = 4
        const val SHUTDOWN = 5
        const val REQUEST_CODE = 6
    }
}
