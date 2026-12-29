package com.sh1roko.sdjupocket.data.remote.elec

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.sh1roko.sdjupocket.data.session.DebugTrace
import com.sh1roko.sdjupocket.di.ServiceLocator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import com.sh1roko.sdjupocket.data.session.launchFor
import com.sh1roko.sdjupocket.modules.Builtin

/**
 * 接收 LSPosed 模块从微信 appbrand 进程发来的电费凭据（M9b）。
 *
 * 广播只是「App 进程活着时」的快路径；进程被系统回收时广播可能不被投递，
 * 所以模块同时提供 ContentProvider 推送路径（见 [ElecCredentialProvider]）。
 * 两条路径共用 [ElecCredentialVerifier] 的 HMAC/ts 校验。
 */
class ElecCredentialReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != ACTION_CREDENTIAL && action != ACTION_MODULE_READY) return
        val modules = ServiceLocator.modules
        val admission = modules.admission(Builtin.Electricity) ?: return
        val store = ServiceLocator.elecTokenStore
        val generation = store.generation()
        val pending = goAsync()
        scope.launchFor(modules, Builtin.Electricity) {
            try {
                val credential = ElecCredentialVerifier.parsePayload(
                    intent.getStringExtra(EXTRA_PAYLOAD),
                    intent.getStringExtra(EXTRA_SIG),
                ) ?: flatCredential(intent)
                if (credential == null) {
                    admission.commit {
                        synchronized(store) {
                            if (generation == store.generation()) store.lastError = "广播内容为空"
                        }
                    }
                    DebugTrace.log("ELEC broadcast empty payload action=" + action)
                    return@launchFor
                }
                val error = ElecCredentialVerifier.handle(store, credential, generation, admission) { code ->
                    runCatching { ServiceLocator.elecWxClient.exchangeCode(code) }
                }
                if (error.isNotEmpty()) DebugTrace.log("ELEC broadcast rejected")
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "handle failed: " + error.javaClass.simpleName)
            }
        }.invokeOnCompletion { pending.finish() }
    }

    /** 兼容扁平 extras：token / code / ts / sig */
    private fun flatCredential(intent: Intent): ElecCredentialVerifier.Credential? {
        val token = intent.getStringExtra(EXTRA_TOKEN).orEmpty()
        val code = intent.getStringExtra(EXTRA_CODE).orEmpty()
        val ts = intent.getLongExtra(EXTRA_TS, 0L).takeIf { it > 0L }
            ?: intent.getStringExtra(EXTRA_TS)?.toLongOrNull()
            ?: 0L
        if (token.isEmpty() && code.isEmpty() && ts <= 0L) return null
        return ElecCredentialVerifier.Credential(
            token = token,
            code = code,
            ts = ts,
            expiresAt = intent.getLongExtra(EXTRA_EXPIRES_AT, 0L),
            signature = intent.getStringExtra(EXTRA_SIG).orEmpty(),
        )
    }

    companion object {
        const val ACTION_CREDENTIAL = "com.sh1roko.sdjupocket.ACTION_ELEC_CREDENTIAL"
        const val ACTION_MODULE_READY = "com.sh1roko.sdjupocket.ACTION_ELEC_MODULE_READY"

        const val EXTRA_PAYLOAD = "payload"
        const val EXTRA_SIG = "sig"
        const val EXTRA_TOKEN = "token"
        const val EXTRA_CODE = "code"
        const val EXTRA_TS = "ts"
        const val EXTRA_EXPIRES_AT = "expiresAt"

        private const val TAG = "ElecReceiver"
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
