package com.sh1roko.sdjupocket

import android.app.Application
import android.app.ActivityManager
import android.os.Build
import android.os.Process
import com.sh1roko.sdjupocket.data.runtime.ElectricityRenewalScheduler
import com.sh1roko.sdjupocket.di.ServiceLocator

internal fun isHostProcess(process: String?, applicationId: String) = process == applicationId

class PocketMotorApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val processName = if (Build.VERSION.SDK_INT >= 28) getProcessName() else {
            val manager = getSystemService(ACTIVITY_SERVICE) as ActivityManager
            manager.runningAppProcesses?.firstOrNull { it.pid == Process.myPid() }?.processName
        }
        val name = processName ?: runCatching {
            java.io.File("/proc/self/cmdline").readText().substringBefore(0.toChar())
        }.getOrNull()
        if (isHostProcess(name, packageName)) {
            ServiceLocator.init(this)
            com.sh1roko.sdjupocket.widget.WidgetUpdates.observe(this)
            com.sh1roko.sdjupocket.automation.ReminderWake.observe(this)
            // Keeps the imported runtime session warm while the app is not in use.
            ElectricityRenewalScheduler.install(this)
        }
    }
}
