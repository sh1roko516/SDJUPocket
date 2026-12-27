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
import com.sh1roko.sdjupocket.modules.Builtin
import com.sh1roko.sdjupocket.modules.ModuleStore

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

    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var lastNetworkTrigger = 0L

    /** Called once from the main process; schedules work and listens for reconnects. */
    fun install(context: Context) {
        val app = context.applicationContext
        Thread({ refresh(app) }, "electricity-renewal-install").start()
    }

    /** Re-evaluates whether renewal should run and (re)schedules or cancels the jobs. */
    @Synchronized
    fun refresh(context: Context) {
        val app = context.applicationContext
        val jobScheduler = app.getSystemService(JobScheduler::class.java) ?: return
        if (!eligible(app)) {
            networkCallback?.let { callback ->
                networkCallback = null
                lastNetworkTrigger = 0L
                runCatching { app.getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(callback) }
            }
            jobScheduler.cancel(RenewalPolicy.PERIODIC_JOB_ID)
            jobScheduler.cancel(RenewalPolicy.ON_DEMAND_JOB_ID)
            return
        }
        registerNetworkCallback(app)
        // Startup may itself have been triggered by this job. Replacing it cancels the running pass.
        if (jobScheduler.getPendingJob(RenewalPolicy.PERIODIC_JOB_ID) != null) return
        val result = schedulePeriodic(app)
        Log.i(TAG, "stage=schedule periodic result=" + result)
    }

    private fun eligible(context: Context): Boolean {
        if (!ModuleStore.get(context).current.enabled(Builtin.Electricity)) return false
        val session = ServiceLocator.sessionStore
        if (!session.isLoggedIn || ElectricityRuntimeBootstrap.activeApk(context) == null) return false
        val tokens = ServiceLocator.elecTokenStore
        return RenewalPolicy.eligible(session.isLoggedIn, true, tokens.authorizedAccount, session.loginName)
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
        if (networkCallback != null) return
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return
        val request = NetworkRequest.Builder()
            .addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = triggerRenewal(context, this)
        }
        if (runCatching { connectivity.registerNetworkCallback(request, callback) }.isSuccess) networkCallback = callback
    }

    @Synchronized
    private fun triggerRenewal(context: Context, source: ConnectivityManager.NetworkCallback) {
        if (networkCallback !== source) return
        val now = System.currentTimeMillis()
        if (now - lastNetworkTrigger < RenewalPolicy.NETWORK_DEBOUNCE_MS || !eligible(context)) return
        lastNetworkTrigger = now
        val jobScheduler = context.getSystemService(JobScheduler::class.java) ?: return
        val component = ComponentName(context, ElectricityRenewalJobService::class.java)
        if (jobScheduler.getPendingJob(RenewalPolicy.ON_DEMAND_JOB_ID) != null) return
        val job = JobInfo.Builder(RenewalPolicy.ON_DEMAND_JOB_ID, component)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .build()
        runCatching { jobScheduler.schedule(job) }
    }

}
