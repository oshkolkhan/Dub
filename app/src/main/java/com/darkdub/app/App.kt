package com.darkdub.app

import android.app.Application
import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.darkdub.app.audio.AudioRoute
import com.darkdub.app.audio.VolumeLedger
import com.darkdub.app.core.SettingsStore
import com.darkdub.app.service.SessionState

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        val uiLang = SettingsStore.get(this).value.uiLang
        val currentTags = currentLocaleTags()
        if (currentTags.isNotEmpty() && currentTags == uiLang) {
            try {
                VolumeLedger.restorePending(this, SessionState.isRunning())
                val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                AudioRoute.watch(audioManager, Handler(Looper.getMainLooper())) {
                    try {
                        VolumeLedger.restorePending(this, SessionState.isRunning())
                    } catch (e: Exception) {
                    }
                }
            } catch (e: Exception) {
            }
            return
        }
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(uiLang))
    }

    private fun currentLocaleTags(): String =
        if (Build.VERSION.SDK_INT < 33) {
            AppCompatDelegate.getApplicationLocales().toLanguageTags()
        } else {
            AppCompatDelegate.getApplicationLocales().toLanguageTags()
        }
}
