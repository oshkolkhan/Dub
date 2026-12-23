package com.darkdub.app.core

data class Settings(
    val apiKey: String = "",
    val rememberApiKey: Boolean = true,
    val onboardingCompleted: Boolean = false,
    val uiLang: String = Loc.defaultUiLang(),
    val targetLang: String = "fa",
    val translateModel: String = "gemini-4-live-translate",
    val echoTargetLanguage: Boolean = false,
    val customModels: List<String> = emptyList(),
    val autoModelUpdate: Boolean = false,
    val livePlayback: Boolean = true,
    val originalMuted: Boolean = false,
    val originalVolume: Float = -1f,
    val dubVolume: Float = 1f,
    val volumeKeysDub: Boolean = true,
    val saveAudio: Boolean = true,
    val audioSource: String = "dub",
    val saveSubtitle: Boolean = false,
    val subtitleFormat: String = "srt",
    val bilingualSubtitle: Boolean = false,
    val subtitleOffsetMs: Int = 0,
    val useOriginalFilename: Boolean = false,
    val readyVoiceCue: Boolean = true,
    val fixedVoiceEnabled: Boolean = false,
    val fixedVoiceName: String = "Bodi",
    val dubSyncMs: Int = 0,
    val originalLevel: Float = 0.15f,
    val showBubble: Boolean = false,
    val keepBubble: Boolean = true,
    val bubbleTimer: Boolean = true,
    val bubbleFade: Boolean = true,
    val bubbleCollapse: Boolean = true,
    val bubbleSnap: Boolean = true,
    val bubbleSmart: Boolean = true,
    val bubbleScale: Float = 1f,
    val bubbleOpacity: Float = 1f,
    val tokenMonitor: Boolean = false,
    val dailyTokenLimit: Int = 0
) {
    /** One key per line in [apiKey]. */
    val apiKeys: List<String>
        get() = apiKey.split('\n', ',', ' ').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    val primaryKey: String get() = apiKeys.firstOrNull().orEmpty()
}
