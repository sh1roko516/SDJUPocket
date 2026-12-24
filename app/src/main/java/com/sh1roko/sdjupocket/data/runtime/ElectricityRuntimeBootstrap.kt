package com.sh1roko.sdjupocket.data.runtime

import android.content.Context
import android.system.Os
import android.system.OsConstants
import android.util.Log
import github.ryf5584.wxruntime.core.RustCore
import github.ryf5584.wxruntime.core.WadGate
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.locks.ReentrantLock
import java.util.zip.ZipFile
import kotlin.concurrent.withLock

/**
 * Loads an imported sample into this process exactly once.
 *
 * The foreground [RuntimeService] and the background renewal worker both run in the dedicated
 * spoofed runtime process and share this state; [coreLock] keeps their native calls from
 * overlapping.
 */
internal object ElectricityRuntimeBootstrap {
    private const val TAG = "ElecRuntime"
    private const val GATE_ENTRY = "lib/arm64-v8a/libwad_gate.so"
    private const val CORE_ENTRY = "assets/wxadpkg/wx7c8d593b2c3a7703/core-100.log"
    private const val GUARD_ENTRY = "assets/wxadpkg/wx7c8d593b2c3a7703/guard-100.log"

    /** Serializes RustCore calls between the service worker and the renewal worker. */
    val coreLock = ReentrantLock()

    private val initLock = Any()

    @Volatile
    private var initializedPath: String? = null

    /** True only for an imported 2.4.0+ sample, whose Rust bridge has channel APIs. */
    @Volatile
    private var channelLoginSupported = false

    fun hasLoginChannels(): Boolean = channelLoginSupported

    fun directory(context: Context): File =
        File(context.noBackupFilesDir, "electricity-runtime-session").apply { mkdirs() }

    /** The sample selected by the last successful import, or null when none is active. */
    fun activeApk(context: Context): File? {
        val root = File(context.noBackupFilesDir, "electricity-runtime-import")
        val name = File(root, "active").takeIf { it.isFile }?.readText().orEmpty()
        if (!name.startsWith("runtime-") || name.contains('/') || name.contains('\\')) return null
        return RuntimeApkLayout.migrateLegacy(File(root, name)).takeIf { it.isFile }
    }

    /**
     * Maps [apk] for the gate, decrypts and loads the native libraries and initializes the
     * core. Returns the private session directory holding the runtime state.
     */
    fun initialize(context: Context, apk: File): File {
        return synchronized(initLock) {
        val target = apk.canonicalPath
        initializedPath?.let { initialized ->
            require(initialized == target) { "runtime already initialized for another sample" }
            return directory(context)
        }
        val runtimeDirectory = directory(context)
        val allowed = File(context.noBackupFilesDir, "electricity-runtime-import").canonicalPath + File.separator
        require(
            target.startsWith(allowed) && apk.name == "base.apk" &&
                apk.parentFile?.name == RuntimeApkIdentity.HOST_DIRECTORY && apk.isFile,
        )
        // The gate locates its APK through /proc/self/maps and reads the same file again.
        // Map the whole sample read-only so the maps line describes the real file, and keep
        // the mapping for the lifetime of the process.
        val size = apk.length()
        require(size > 0)
        Log.i(TAG, "stage=sample-map path=" + apk.name + " size=" + size)
        val mapping = FileInputStream(apk).use {
            Os.mmap(0x100000000L, size, OsConstants.PROT_READ, OsConstants.MAP_PRIVATE or 0x100000, it.fd, 0)
        }
        val firstBase = File("/proc/self/maps").useLines { lines -> lines.firstOrNull { it.endsWith("/base.apk") } }
        require(firstBase?.endsWith(target) == true) { "runtime mapping unavailable" }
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
            val gate = entry(GATE_ENTRY, 2_000_000)
            val core = entry(CORE_ENTRY, 20_000_000)
            val guard = entry(GUARD_ENTRY, 2_000_000)
            val gateFile = File(runtimeDirectory, "libwad_gate.so")
            if (gateFile.exists()) check(gateFile.delete())
            gateFile.outputStream().use { output ->
                check(gateFile.setReadOnly())
                output.write(gate)
            }
            System.load(gateFile.absolutePath)
            Log.i(TAG, "stage=gate-loaded")
            // Outputs from a previous process were made read-only for Android's
            // dynamic-code loading rules. The gate names them by pid, so remove every
            // prior output of this directory before gS recreates its own.
            runtimeDirectory.listFiles()
                ?.filter { it.isFile && (it.name.startsWith("wad_core") || it.name.startsWith("wad_guard")) }
                ?.forEach { check(it.delete()) { "runtime output cleanup failed" } }
            val unlocked = JSONObject(WadGate.gS(core, guard, runtimeDirectory.absolutePath, 100))
            if (!unlocked.optBoolean("ok")) {
                Log.w(TAG, "stage=vault-rejected")
            }
            check(unlocked.optBoolean("ok"))
            Log.i(TAG, "stage=vault-unlocked")
            val guardFile = File(unlocked.getString("guard"))
            val coreFile = File(unlocked.getString("core"))
            check(guardFile.canonicalPath.startsWith(runtimeDirectory.canonicalPath + File.separator))
            check(coreFile.canonicalPath.startsWith(runtimeDirectory.canonicalPath + File.separator))
            check(guardFile.setReadOnly() && coreFile.setReadOnly())
            System.load(guardFile.absolutePath)
            System.load(coreFile.absolutePath)
        }
        Log.i(TAG, "stage=libraries-loaded")
        val staging = apk.parentFile?.parentFile
        val identity = staging?.let(RuntimeApkLayout::readIdentity)
        val hasChannels = identity?.hasLoginChannels == true
        if (hasChannels) {
            // WeAppDev 2.4.0 stores accounts and channel/renewal state in this SQLite file.
            // Keep it in the runtime's session directory (the same location the 2.0.2 runtime
            // used); the runtime itself owns schema migration when the file is opened.
            val accountsDb = File(runtimeDirectory, "weappdev_accounts.db")
            val migration = runCatching {
                JSONObject(RustCore.o0i1l0O1i0lO1o0l1iO0l1Oo(runtimeDirectory.absolutePath, accountsDb.absolutePath))
            }.getOrNull()
            Log.i(TAG, "stage=accounts-migration ok=" + (migration?.optBoolean("ok", false) ?: false) +
                " status=" + (migration?.optString("status") ?: "error"))
            val rawInit = RustCore.o1O0l1iO0l1Oo0i1l0O1i0lO(runtimeDirectory.absolutePath, accountsDb.absolutePath)
            val init = JSONObject(rawInit)
            check(init.optBoolean("ok", false))
        } else {
            val rawInit = RustCore.loi11Ooool00oolli1lOiOlO(runtimeDirectory.absolutePath)
            val init = JSONObject(rawInit)
            check(init.optBoolean("ok", true))
        }
        RustCore.ilO1l1olOioO10l1iOl1ilOl()
        initializedPath = target
        channelLoginSupported = hasChannels
        Log.i(TAG, "stage=core-ready channels=" + hasChannels)
        runtimeDirectory
        }
    }

    /**
     * Asks the core for a fresh mini-program login code. On 2.4.0, if the current
     * session cannot produce one, first ask the native relogin path to restore the
     * account. That path falls back across the enabled login channels using the channel
     * policy and renewal settings stored in the runtime database.
     */
    fun requestLoginCode(runtimeDirectory: File, recover: Boolean = true): String {
        val request = JSONObject().put("appid", RuntimeService.APPID).toString()
        val first = RustCore.o1iOl0i1OlO0l1iOoi10Ool1(request) ?: ""
        if (!recover || !channelLoginSupported || loginCode(first) != null) return first
        Log.i(TAG, "stage=relogin reason=no-login-code")
        val relogged = runCatching { reloginCurrent(runtimeDirectory) }
            .onFailure { Log.w(TAG, "stage=relogin-failed " + it.javaClass.simpleName) }
            .getOrDefault(false)
        if (!relogged) return first
        Log.i(TAG, "stage=relogin-ready")
        return RustCore.o1iOl0i1OlO0l1iOoi10Ool1(request) ?: ""
    }

    fun loginCode(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            val json = JSONObject(raw)
            if (json.optInt("ret", Int.MIN_VALUE) != 0) return null
            json.optString("code").takeIf { it.isNotBlank() && it != "null" }
        }.getOrNull()
    }

    private fun reloginCurrent(runtimeDirectory: File): Boolean {
        val accountsRaw = RustCore.o0Oloo0ii01o111100O0OOoO(runtimeDirectory.absolutePath) ?: ""
        val accounts = runCatching { JSONObject(accountsRaw) }.getOrNull() ?: return false
        val current = accounts.optString("current").trim().ifEmpty {
            val list = accounts.optJSONArray("accounts") ?: return false
            (0 until list.length()).firstNotNullOfOrNull { index ->
                val account = list.optJSONObject(index) ?: return@firstNotNullOfOrNull null
                account.optString("id").takeIf { it.isNotBlank() && account.optBoolean("current", false) }
            }.orEmpty()
        }
        if (current.isEmpty()) return false
        val result = JSONObject(RustCore.o0O1i0lOo1il0O1i0o1ilO(runtimeDirectory.absolutePath, current))
        val ok = result.optBoolean("ok", false)
        Log.i(TAG, "stage=relogin ok=" + ok + " status=" + result.optString("status") +
            " kind=" + result.optString("failure_kind"))
        return ok
    }

    /** WeAppDev's session sweep: keeps the restored WMPF login session alive. */
    fun renewSession(runtimeDirectory: File): Boolean {
        val raw = RustCore.ii00iioliO0lllllO1Oli1lo(runtimeDirectory.absolutePath)
        val ok = runCatching {
            val json = JSONObject(raw)
            !json.has("ok") || json.optBoolean("ok")
        }.getOrDefault(false)
        Log.i(TAG, "stage=session-renew ok=" + ok + " length=" + raw.length)
        return ok
    }
}
