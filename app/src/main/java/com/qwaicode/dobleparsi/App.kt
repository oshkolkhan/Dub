package com.qwaicode.dobleparsi

import android.app.Application
import com.qwaicode.dobleparsi.core.SettingsStore
import com.qwaicode.dobleparsi.core.UsageStore

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        SettingsStore.get(this)
        UsageStore.get(this)
    }
}
