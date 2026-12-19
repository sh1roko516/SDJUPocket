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
    // JobService callbacks run on the main thread. Coalesce overlapping periodic and network jobs.
    @Volatile private var active: JobParameters? = null
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    override fun onStartJob(params: JobParameters): Boolean {
        if (active != null) {
            Log.i(TAG, "stage=job-skipped reason=already-running")
            return false
        }
        active = params
        Thread({
            try {
                if (active === params) ElectricityRenewalRunner.run(this) { active !== params }
            } catch (error: Throwable) {
                Log.w(TAG, "stage=job-failed " + error.javaClass.simpleName)
            } finally {
                main.post {
                    if (active === params) {
                        active = null
                        jobFinished(params, false)
                    }
                }
            }
        }, "electricity-renewal").start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        // A stop callback can carry a new parcel for the same job. Only the worker
        // and its completion callback retain the original instance as a run token.
        if (active?.jobId == params.jobId) active = null
        return false
    }

    private companion object {
        const val TAG = "ElecRenew"
    }
}
