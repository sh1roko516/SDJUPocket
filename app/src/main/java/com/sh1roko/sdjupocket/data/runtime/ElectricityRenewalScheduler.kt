package com.sh1roko.sdjupocket.data.runtime

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkRequest
import android.util.Log
import com.sh1roko.sdjupocket.di.ServiceLocator
import java.util.concurrent.atomic.AtomicLong

/**
 * Installs the periodic renewal work that keeps the imported runtime session alive.
 *
 * WeAppDev itself schedules a persisted 45-minute JobScheduler entry plus a connectivity
 * callback; those components cannot follow the imported runtime into another app, so this
 * scheduler recreates the same behaviour through the shared runtime client. The job only runs
 * while a runtime sample is imported and the electricity login belongs to the current campus
 * account.
 */
object ElectricityRenewalScheduler {
    private const val TAG = "ElecRenew"

    @Volatile
    private var networkRegistered = false

    private val lastNetworkTrigger = AtomicLong(0L)

    /** Called once from the main process; schedules work and listens for reconnects. */
    fun install(context: Context) {
        val app = context.applicationContext
        Thread({
            refresh(app)
            registerNetworkCallback(app)
        }, "electricity-renewal-install").start()
    }

    /** Re-evaluates whether renewal should run and (re)schedules or cancels the jobs. */
    fun refresh(context: Context) {
        val app = context.applicationContext
        val jobScheduler = app.getSystemService(JobScheduler::class.java) ?: return
        if (!eligible(app)) {
            jobScheduler.cancel(RenewalPolicy.PERIODIC_JOB_ID)
            jobScheduler.cancel(RenewalPolicy.ON_DEMAND_JOB_ID)
            return
        }
        // Startup may itself have been triggered by this job. Replacing it cancels the running pass.
        if (jobScheduler.getPendingJob(RenewalPolicy.PERIODIC_JOB_ID) != null) return
        val result = schedulePeriodic(app)
        Log.i(TAG, "stage=schedule periodic result=" + result)
    }

    private fun eligible(context: Context): Boolean {
        val session = ServiceLocator.sessionStore
        val tokens = ServiceLocator.elecTokenStore
        val runtimePresent = ElectricityRuntimeBootstrap.activeApk(context) != null
        return RenewalPolicy.eligible(session.isLoggedIn, runtimePresent, tokens.authorizedAccount, session.loginName)
    }

    private fun schedulePeriodic(context: Context): Int {
        val jobScheduler = context.getSystemService(JobScheduler::class.java) ?: return -1
        val component = ComponentName(context, ElectricityRenewalJobService::class.java)
        fun builder(): JobInfo.Builder = JobInfo.Builder(RenewalPolicy.PERIODIC_JOB_ID, component)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPeriodic(RenewalPolicy.PERIOD_MS, RenewalPolicy.FLEX_MS)
        return runCatching {
            jobScheduler.schedule(builder().setPersisted(true).build())
        }.getOrElse {
            // Tests or hosts without RECEIVE_BOOT_COMPLETED cannot persist; keep the job anyway.
            runCatching { jobScheduler.schedule(builder().build()) }.getOrDefault(-1)
        }
    }

    private fun registerNetworkCallback(context: Context) {
        if (networkRegistered) return
        networkRegistered = synchronizeRegistration {
            if (networkRegistered) return@synchronizeRegistration false
            val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return@synchronizeRegistration false
            val request = NetworkRequest.Builder()
                .addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            runCatching {
                connectivity.registerNetworkCallback(request, object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) = triggerRenewal(context)
                })
            }.isSuccess
        }
    }

    private fun triggerRenewal(context: Context) {
        val now = System.currentTimeMillis()
        val previous = lastNetworkTrigger.get()
        if (now - previous < RenewalPolicy.NETWORK_DEBOUNCE_MS) return
        if (!lastNetworkTrigger.compareAndSet(previous, now)) return
        if (!eligible(context)) return
        val jobScheduler = context.getSystemService(JobScheduler::class.java) ?: return
        val component = ComponentName(context, ElectricityRenewalJobService::class.java)
        if (jobScheduler.getPendingJob(RenewalPolicy.ON_DEMAND_JOB_ID) != null) return
        val job = JobInfo.Builder(RenewalPolicy.ON_DEMAND_JOB_ID, component)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .build()
        runCatching { jobScheduler.schedule(job) }
    }

    private fun synchronizeRegistration(block: () -> Boolean): Boolean = synchronized(this) { block() }
}
