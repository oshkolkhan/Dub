package com.darkdub.app

import android.app.Application
import com.darkdub.app.core.SettingsStore
import com.darkdub.app.core.UsageStore

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        SettingsStore.get(this)
        UsageStore.get(this)
    }
}
