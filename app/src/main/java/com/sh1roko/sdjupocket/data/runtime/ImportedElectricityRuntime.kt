package com.sh1roko.sdjupocket.data.runtime

import android.content.Context
import android.os.Bundle
import org.json.JSONObject
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Communicates with the imported runtime in its own application process. */
class ImportedElectricityRuntime(context: Context) : ElectricityRuntime, AutoCloseable {
    private val app = context.applicationContext
    private val client = RuntimeServiceClient(app)
    @Volatile private var cancelled = false

    override suspend fun initialize(): RuntimeResult<Unit> = try {
        if (sessionClearMarker(app).exists()) clearSession()
        val directory = File(app.noBackupFilesDir, "electricity-runtime-import")
        val name = File(directory, "active").takeIf { it.isFile }?.readText().orEmpty()
        if (!name.startsWith("runtime-") || name.contains('/') || name.contains('\\')) {
            RuntimeResult.Failure(RuntimeFailure.UNAVAILABLE)
        } else {
            val apk = RuntimeApkLayout.migrateLegacy(File(directory, name))
            val result = client.request(RuntimeService.INITIALIZE, Bundle().apply { putString("path", apk.absolutePath) })
            if (result == "ready") RuntimeResult.Success(Unit) else RuntimeResult.Failure(RuntimeFailure.INITIALIZATION_FAILED)
        }
    } catch (cancelled: CancellationException) { throw cancelled }
      catch (_: Exception) { RuntimeResult.Failure(RuntimeFailure.INITIALIZATION_FAILED) }

    override suspend fun startLogin(): RuntimeResult<LoginChallenge> {
      return try {
        cancelled = false
        val raw = client.request(RuntimeService.START) ?: return RuntimeResult.Failure(RuntimeFailure.LOGIN_FAILED)
        val result = JSONObject(raw)
        val id = result.optString("session_id")
        val qr = result.optString("qr_b64")
        val seconds = result.optLong("expires_in", 0)
        if (!result.optBoolean("ok", true) || id.isBlank() || qr.isBlank() || qr.length > 1_000_000 || seconds !in 1..600) {
            RuntimeResult.Failure(RuntimeFailure.LOGIN_FAILED)
        } else RuntimeResult.Success(LoginChallenge(id, qr, System.currentTimeMillis() + seconds * 1000))
    } catch (cancelled: CancellationException) { throw cancelled }
      catch (_: Exception) { RuntimeResult.Failure(RuntimeFailure.LOGIN_FAILED) }
    }

    override suspend fun pollLogin(challengeId: String): RuntimeResult<LoginStatus> {
      return try {
        if (cancelled) return RuntimeResult.Success(LoginStatus.Cancelled)
        val raw = client.request(RuntimeService.POLL, Bundle().apply { putString("session", challengeId) })
            ?: return RuntimeResult.Failure(RuntimeFailure.LOGIN_FAILED)
        if (cancelled) return RuntimeResult.Success(LoginStatus.Cancelled)
        val result = JSONObject(raw)
        val code = result.optString("code")
        if (result.optInt("ret", Int.MIN_VALUE) == 0 && code.isNotBlank() && code != "null") {
            RuntimeResult.Success(LoginStatus.Authorized(code))
        } else when (result.optString("status")) {
            "expired" -> RuntimeResult.Success(LoginStatus.Expired)
            "canceled", "cancelled" -> RuntimeResult.Success(LoginStatus.Cancelled)
            "scanned" -> RuntimeResult.Success(LoginStatus.Scanned)
            else -> if (result.optBoolean("ok", true)) RuntimeResult.Success(LoginStatus.Waiting)
                else RuntimeResult.Failure(RuntimeFailure.LOGIN_FAILED)
        }
    } catch (cancelled: CancellationException) { throw cancelled }
      catch (_: Exception) { RuntimeResult.Failure(RuntimeFailure.LOGIN_FAILED) }
    }

    override suspend fun cancelLogin(challengeId: String) {
        cancelled = true
        invalidateSession(app)
        clearSession()
    }

    /** Used when a page is disposed while a native poll may still be running. */
    fun abandonLogin() {
        cancelled = true
        val marked = runCatching { invalidateSession(app) }.isSuccess
        if (!marked) runCatching { File(app.noBackupFilesDir, "electricity-runtime-import/active").delete() }
        cleanupScope.launch {
            try { clearSession() } catch (_: Exception) { close() }
        }
    }
    override suspend fun requestCode(): RuntimeResult<String> {
        return try {
            val response = client.request(RuntimeService.REQUEST_CODE)
                ?: return RuntimeResult.Failure(RuntimeFailure.LOGIN_FAILED)
            val json = JSONObject(response)
            val code = json.optString("code")
            if (json.optInt("ret", Int.MIN_VALUE) == 0 && code.isNotBlank() && code != "null") {
                RuntimeResult.Success(code)
            } else RuntimeResult.Failure(RuntimeFailure.LOGIN_FAILED)
        } catch (cancelled: CancellationException) { throw cancelled }
          catch (_: Exception) { RuntimeResult.Failure(RuntimeFailure.LOGIN_FAILED) }
    }
    /** Keeps the restored WeAppDev login session warm without opening a new QR login. */
    suspend fun renewSession(): Boolean = try {
        client.request(RuntimeService.RENEW_SESSION) == "renewed"
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }

    override suspend fun clearSession() {
        cancelled = true
        try {
            check(client.request(RuntimeService.CLEAR) == "cleared") { "Session cleanup failed" }
            check(!sessionClearMarker(app).exists() || sessionClearMarker(app).delete()) { "Session cleanup marker could not be removed" }
        } finally { client.close() }
    }
    override fun close() { client.close() }

    companion object {
        private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private fun sessionClearMarker(context: Context) = File(context.noBackupFilesDir, "electricity-session-needs-clear")

        /** Persist the invalidation before dropping the campus session. */
        fun invalidateSession(context: Context) {
            val marker = sessionClearMarker(context.applicationContext)
            if (!marker.exists()) check(marker.createNewFile()) { "Could not invalidate electricity session" }
        }
    }
}
