package com.sh1roko.sdjupocket.data.remote.seat

import com.sh1roko.sdjupocket.contracts.seats.SeatService
import com.sh1roko.sdjupocket.data.local.CredentialStore
import com.sh1roko.sdjupocket.data.local.SessionStore
import com.sh1roko.sdjupocket.di.AccountServices
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

/** A page handle, never registered as the reader. Revoking the page must not revoke other readers. */
internal class SeatClient(
    private val session: SessionStore,
    private val credentials: CredentialStore,
    private val modules: ModuleStore,
    private val reader: AccountServices<SeatService>.Binding,
) {
    private val generation = session.generation
    private val activation = modules.current.activation(Builtin.SeatsView)

    fun current() = reader.current() && modules.current.let {
        it.enabled(Builtin.SeatsView) && it.activation(Builtin.SeatsView) === activation
    }

    private fun checkCurrent() {
        if (!current()) throw CancellationException("座位预约页面或账号已切换")
    }

    private suspend fun <T> guarded(module: Builtin, action: suspend () -> T): T = coroutineScope {
        checkCurrent()
        val job = coroutineContext.job
        val stop = modules.watch(module) { job.cancel() }
        try {
            checkCurrent()
            coroutineContext.ensureActive()
            action().also { checkCurrent() }
        } finally {
            stop.close()
        }
    }

    suspend fun load(query: SeatQuery): SeatPage = guarded(Builtin.SeatsView) {
        reader.read { this.load(query) }
    }

    suspend fun availability(selection: Selection, period: Period?): Availability = guarded(Builtin.SeatsView) {
        reader.read { this.availability(selection, period) }
    }

    /** The caller captures admission when the user opens a school form, before dispatch. */
    suspend fun formLogin(approval: ModuleStore.Admission): String = guarded(Builtin.SeatBooking) {
        withContext(Dispatchers.IO) {
            val job = coroutineContext.job
            val logout = session.accounts.scope(generation).coroutineContext.job.invokeOnCompletion { job.cancel() }
            try {
                fun checkForm() {
                    checkCurrent()
                    approval.commit {}
                }
                checkForm()
                val url = SeatSession(session, credentials, ::checkForm).callback()
                checkForm()
                url.toString()
            } finally {
                logout.dispose()
            }
        }
    }

    companion object {
        const val ORIGIN = "https://zwyy.sdju.edu.cn"
        const val HOME = "$ORIGIN/h5/index.html"
        internal val service = "$ORIGIN/v4/login/cas".toHttpUrl()
        fun trusted(url: HttpUrl) = url.isHttps && url.host == service.host && url.port == 443 &&
            url.username.isEmpty() && url.password.isEmpty()
    }
}
