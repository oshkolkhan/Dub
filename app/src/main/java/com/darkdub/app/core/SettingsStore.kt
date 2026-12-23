package com.darkdub.app.core

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class SettingsStore private constructor(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("darkdub_settings", Context.MODE_PRIVATE)
    private val secureKeys = SecureKeyStore(context)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<Settings> = _state.asStateFlow()
    val value: Settings get() = _state.value

    private fun read(): Settings {
        val defaults = Settings()
        val remember = prefs.getBoolean("rememberApiKey", defaults.rememberApiKey)
        val legacyKey = prefs.getString("apiKey", null)
        val apiKey: String = if (remember) {
            if (!legacyKey.isNullOrEmpty()) {
                secureKeys.writeApiKey(legacyKey)
                prefs.edit().remove("apiKey").apply()
                legacyKey
            } else {
                if (legacyKey != null) prefs.edit().remove("apiKey").apply()
                secureKeys.readApiKey()
            }
        } else {
            secureKeys.writeApiKey("")
            if (legacyKey != null) prefs.edit().remove("apiKey").apply()
            ""
        }
        val uiLangRaw = prefs.getString("uiLang", null)
        val uiLang = if (!uiLangRaw.isNullOrBlank()) Loc.normalizeUiLang(uiLangRaw) else Loc.defaultUiLang()
        return Settings(
            apiKey = apiKey,
            rememberApiKey = remember,
            onboardingCompleted = prefs.getBoolean("onboardingCompleted", defaults.onboardingCompleted),
            uiLang = uiLang,
            targetLang = prefs.getString("targetLang", defaults.targetLang) ?: defaults.targetLang,
            translateModel = LiveModels.resolve(prefs.getString("translateModel", defaults.translateModel)),
            echoTargetLanguage = prefs.getBoolean("echoTargetLanguage", defaults.echoTargetLanguage),
            customModels = emptyList(),
            autoModelUpdate = false,
            livePlayback = prefs.getBoolean("livePlayback", defaults.livePlayback),
            originalMuted = prefs.getBoolean("originalMuted", defaults.originalMuted),
            originalVolume = prefs.getFloat("originalVolume", defaults.originalVolume),
            dubVolume = prefs.getFloat("dubVolume", defaults.dubVolume),
            volumeKeysDub = true,
            saveAudio = prefs.getBoolean("saveAudio", defaults.saveAudio),
            audioSource = prefs.getString("audioSource", defaults.audioSource) ?: defaults.audioSource,
            saveSubtitle = false,
            subtitleFormat = "srt",
            bilingualSubtitle = false,
            subtitleOffsetMs = 0,
            useOriginalFilename = false,
            readyVoiceCue = prefs.getBoolean("readyVoiceCue", defaults.readyVoiceCue),
            fixedVoiceEnabled = prefs.getBoolean("fixedVoiceEnabled", defaults.fixedVoiceEnabled),
            fixedVoiceName = NarratorVoices.resolveId(prefs.getString("fixedVoiceName", defaults.fixedVoiceName)),
            dubSyncMs = 0,
            originalLevel = prefs.getFloat("originalLevel", defaults.originalLevel),
            showBubble = prefs.getBoolean("showBubble", defaults.showBubble),
            keepBubble = true,
            bubbleTimer = true,
            bubbleFade = true,
            bubbleCollapse = true,
            bubbleSnap = true,
            bubbleSmart = true,
            bubbleScale = prefs.getFloat("bubbleScale", defaults.bubbleScale),
            bubbleOpacity = prefs.getFloat("bubbleOpacity", defaults.bubbleOpacity),
            tokenMonitor = false,
            dailyTokenLimit = 0
        )
    }

    fun refresh(): Settings {
        val current = _state.value
        var next = read()
        if (!next.rememberApiKey && current.apiKey.isNotEmpty()) {
            next = next.copy(apiKey = current.apiKey)
        }
        _state.value = next
        return next
    }

    fun update(transform: (Settings) -> Settings) {
        val transformed = transform(_state.value)
        val next = transformed.copy(
            uiLang = Loc.normalizeUiLang(transformed.uiLang),
            translateModel = LiveModels.resolve(transformed.translateModel),
            fixedVoiceName = NarratorVoices.resolveId(transformed.fixedVoiceName)
        )
        if (next.rememberApiKey) {
            if (next.apiKey != _state.value.apiKey || !_state.value.rememberApiKey) {
                secureKeys.writeApiKey(next.apiKey)
            }
        } else {
            secureKeys.writeApiKey("")
        }
        val customModels = next.customModels.mapNotNull { LiveModels.normalize(it) }.distinct()
        prefs.edit()
            .remove("apiKey")
            .putBoolean("rememberApiKey", next.rememberApiKey)
            .putBoolean("onboardingCompleted", next.onboardingCompleted)
            .putString("uiLang", next.uiLang)
            .putString("targetLang", next.targetLang)
            .putString("translateModel", LiveModels.resolve(next.translateModel))
            .putBoolean("echoTargetLanguage", next.echoTargetLanguage)
            .putString("customModels", customModels.joinToString("\n"))
            .putBoolean("autoModelUpdate", next.autoModelUpdate)
            .putBoolean("livePlayback", next.livePlayback)
            .putBoolean("originalMuted", next.originalMuted)
            .putFloat("originalVolume", next.originalVolume)
            .putFloat("dubVolume", next.dubVolume)
            .putBoolean("volumeKeysDub", next.volumeKeysDub)
            .putBoolean("saveAudio", next.saveAudio)
            .putString("audioSource", next.audioSource)
            .putBoolean("saveSubtitle", false)
            .putBoolean("readyVoiceCue", next.readyVoiceCue)
            .putBoolean("fixedVoiceEnabled", next.fixedVoiceEnabled)
            .putString("fixedVoiceName", next.fixedVoiceName)
            .remove("workerUrl")
            .putFloat("originalLevel", next.originalLevel)
            .putBoolean("showBubble", next.showBubble)
            .putFloat("bubbleScale", next.bubbleScale)
            .putFloat("bubbleOpacity", next.bubbleOpacity)
            .putBoolean("tokenMonitor", false)
            .putInt("dailyTokenLimit", 0)
            .apply()
        _state.value = next
    }

    companion object {
        @Volatile private var instance: SettingsStore? = null
        fun get(context: Context): SettingsStore =
            instance ?: synchronized(this) {
                instance ?: SettingsStore(context.applicationContext).also { instance = it }
            }
    }
}
