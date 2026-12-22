package com.qwaicode.dobleparsi.service

import com.qwaicode.dobleparsi.R

enum class DubMode { SCREEN, MICROPHONE }

enum class Phase { IDLE, CONNECTING, LIVE, FINISHING }

data class DubUiState(
    val phase: Phase = Phase.IDLE,
    val mode: DubMode? = null,
    val elapsedMs: Long = 0L,
    val level: Float = 0f,
    val speaking: Boolean = false,
    val inputText: String = "",
    val outputText: String = "",
    val lastCaption: String = "",
    val errorRes: Int? = null,
    val errorMessage: String? = null,
    val mediaTitle: String? = null,
    val audioRoute: String = "speaker",
    val savedFileName: String? = null
) {
    val isActive: Boolean get() = phase == Phase.CONNECTING || phase == Phase.LIVE || phase == Phase.FINISHING
}

data class SessionState(
    val mode: DubMode? = null,
    val startedAtMs: Long = 0L,
    val saveAudio: Boolean = true,
    val saveSubtitle: Boolean = false
)

data class FinishedSession(
    val audioFileName: String? = null,
    val subtitleFileName: String? = null,
    val hasSavedAudio: Boolean = false
)
