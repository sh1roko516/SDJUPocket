package com.sh1roko.sdjupocket.data.runtime

import android.app.job.JobParameters
import android.app.job.JobService
import android.util.Log

/**
 * Background renewal worker for the imported runtime.
 *
 * Declared with the spoofed runtime process, so the scheduled job can initialize and drive the
 * native runtime directly (no service binding from the background). The periodic entry is
 * installed by [ElectricityRenewalScheduler]; a one-shot entry is used for connectivity
 * triggers, mirroring WeAppDev's session renewal scheduler.
 */
class ElectricityRenewalJobService : JobService() {
    @Volatile
    private var cancelled = false

    override fun onStartJob(params: JobParameters): Boolean {
        cancelled = false
        Thread({
            try {
                if (!cancelled) ElectricityRenewalRunner.run(this)
            } catch (error: Throwable) {
                Log.w(TAG, "stage=job-failed " + error.javaClass.simpleName + ": " + error.message)
            } finally {
                runCatching { jobFinished(params, false) }
            }
        }, "electricity-renewal").start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        cancelled = true
        return false
    }

    private companion object {
        const val TAG = "ElecRenew"
    }
}
