package com.qwaicode.dobleparsi.core

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class SettingsStore private constructor(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("aigolden_settings", Context.MODE_PRIVATE)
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
            customModels = prefs.getStringSet("customModels", emptySet())?.toList() ?: emptyList(),
            autoModelUpdate = prefs.getBoolean("autoModelUpdate", defaults.autoModelUpdate),
            livePlayback = prefs.getBoolean("livePlayback", defaults.livePlayback),
            originalMuted = prefs.getBoolean("originalMuted", defaults.originalMuted),
            originalVolume = prefs.getFloat("originalVolume", defaults.originalVolume),
            dubVolume = prefs.getFloat("dubVolume", defaults.dubVolume),
            volumeKeysDub = prefs.getBoolean("volumeKeysDub", defaults.volumeKeysDub),
            saveAudio = prefs.getBoolean("saveAudio", defaults.saveAudio),
            audioSource = prefs.getString("audioSource", defaults.audioSource) ?: defaults.audioSource,
            saveSubtitle = prefs.getBoolean("saveSubtitle", defaults.saveSubtitle),
            subtitleFormat = prefs.getString("subtitleFormat", defaults.subtitleFormat) ?: defaults.subtitleFormat,
            bilingualSubtitle = prefs.getBoolean("bilingualSubtitle", defaults.bilingualSubtitle),
            subtitleOffsetMs = prefs.getInt("subtitleOffsetMs", defaults.subtitleOffsetMs),
            useOriginalFilename = prefs.getBoolean("useOriginalFilename", defaults.useOriginalFilename),
            readyVoiceCue = prefs.getBoolean("readyVoiceCue", defaults.readyVoiceCue),
            fixedVoiceEnabled = prefs.getBoolean("fixedVoiceEnabled", defaults.fixedVoiceEnabled),
            fixedVoiceName = NarratorVoices.resolveId(prefs.getString("fixedVoiceName", defaults.fixedVoiceName)),
            dubSyncMs = prefs.getInt("dubSyncMs", defaults.dubSyncMs),
            originalLevel = prefs.getFloat("originalLevel", defaults.originalLevel),
            showBubble = prefs.getBoolean("showBubble", defaults.showBubble),
            keepBubble = prefs.getBoolean("keepBubble", defaults.keepBubble),
            bubbleTimer = prefs.getBoolean("bubbleTimer", defaults.bubbleTimer),
            bubbleFade = prefs.getBoolean("bubbleFade", defaults.bubbleFade),
            bubbleCollapse = prefs.getBoolean("bubbleCollapse", defaults.bubbleCollapse),
            bubbleSnap = prefs.getBoolean("bubbleSnap", defaults.bubbleSnap),
            bubbleSmart = prefs.getBoolean("bubbleSmart", defaults.bubbleSmart),
            bubbleScale = prefs.getFloat("bubbleScale", defaults.bubbleScale),
            tokenMonitor = prefs.getBoolean("tokenMonitor", defaults.tokenMonitor),
            dailyTokenLimit = prefs.getInt("dailyTokenLimit", defaults.dailyTokenLimit)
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
        val previous = _state.value
        val next = transform(previous).copy(
            uiLang = Loc.normalizeUiLang(transform(previous).uiLang),
            translateModel = LiveModels.resolve(transform(previous).translateModel),
            fixedVoiceName = NarratorVoices.resolveId(transform(previous).fixedVoiceName)
        )
        if (next.rememberApiKey) {
            if (next.apiKey != previous.apiKey || !previous.rememberApiKey) {
                secureKeys.writeApiKey(next.apiKey)
            }
        } else {
            secureKeys.writeApiKey("")
        }
        prefs.edit()
            .remove("apiKey")
            .putBoolean("rememberApiKey", next.rememberApiKey)
            .putBoolean("onboardingCompleted", next.onboardingCompleted)
            .putString("uiLang", next.uiLang)
            .putString("targetLang", next.targetLang)
            .putString("translateModel", next.translateModel)
            .putBoolean("echoTargetLanguage", next.echoTargetLanguage)
            .putStringSet("customModels", next.customModels.toSet())
            .putBoolean("autoModelUpdate", next.autoModelUpdate)
            .putBoolean("livePlayback", next.livePlayback)
            .putBoolean("originalMuted", next.originalMuted)
            .putFloat("originalVolume", next.originalVolume)
            .putFloat("dubVolume", next.dubVolume)
            .putBoolean("volumeKeysDub", next.volumeKeysDub)
            .putBoolean("saveAudio", next.saveAudio)
            .putString("audioSource", next.audioSource)
            .putBoolean("saveSubtitle", next.saveSubtitle)
            .putString("subtitleFormat", next.subtitleFormat)
            .putBoolean("bilingualSubtitle", next.bilingualSubtitle)
            .putInt("subtitleOffsetMs", next.subtitleOffsetMs)
            .putBoolean("useOriginalFilename", next.useOriginalFilename)
            .putBoolean("readyVoiceCue", next.readyVoiceCue)
            .putBoolean("fixedVoiceEnabled", next.fixedVoiceEnabled)
            .putString("fixedVoiceName", next.fixedVoiceName)
            .putInt("dubSyncMs", next.dubSyncMs)
            .putFloat("originalLevel", next.originalLevel)
            .putBoolean("showBubble", next.showBubble)
            .putBoolean("keepBubble", next.keepBubble)
            .putBoolean("bubbleTimer", next.bubbleTimer)
            .putBoolean("bubbleFade", next.bubbleFade)
            .putBoolean("bubbleCollapse", next.bubbleCollapse)
            .putBoolean("bubbleSnap", next.bubbleSnap)
            .putBoolean("bubbleSmart", next.bubbleSmart)
            .putFloat("bubbleScale", next.bubbleScale)
            .putBoolean("tokenMonitor", next.tokenMonitor)
            .putInt("dailyTokenLimit", next.dailyTokenLimit)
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
