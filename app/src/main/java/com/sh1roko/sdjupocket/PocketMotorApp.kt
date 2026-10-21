package com.sh1roko.sdjupocket

import android.app.Application
import com.sh1roko.sdjupocket.di.ServiceLocator

class PocketMotorApp : Application() {
    override fun onCreate() {
        super.onCreate()
        ServiceLocator.init(this)
    }
}
