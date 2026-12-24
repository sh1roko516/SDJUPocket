package com.sh1roko.sdjupocket.data.runtime

import android.content.Context
import com.sh1roko.sdjupocket.di.ServiceLocator
import kotlinx.coroutines.runBlocking

/** Called only on the JobService worker thread. The native service does not own app credentials. */
internal object ElectricityRenewalRunner {
    fun run(context: Context, stopped: () -> Boolean) {
        val session = ServiceLocator.sessionStore
        val generation = session.generation
        val account = session.loginName
        if (stopped() || !RenewalPolicy.eligible(
                session.isLoggedIn, ElectricityRuntimeBootstrap.activeApk(context) != null,
                ServiceLocator.elecTokenStore.authorizedAccount, account,
            )
        ) return
        runBlocking {
            ServiceLocator.electricityRepository.renewToken(account, generation, background = true, stopped = stopped)
        }
    }
}
