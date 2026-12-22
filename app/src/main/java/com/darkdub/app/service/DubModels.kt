package com.darkdub.app.service

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class DubMode { APP_AUDIO, MICROPHONE }

enum class Phase { IDLE, CONNECTING, LIVE, FINISHING }

data class DubUiState(
    val phase: Phase = Phase.IDLE,
    val mode: DubMode = DubMode.APP_AUDIO,
    val speaking: Boolean = false,
    val readyToPlay: Boolean = false,
    val elapsedMs: Long = 0L,
    val inputLevel: Float = 0f,
    val personalOutput: Boolean = false,
    val sessionName: String = "",
    val errorCode: String? = null,
    val errorDetail: String? = null,
    val savedFiles: List<String> = emptyList()
)

object SessionState {
    private val _state = MutableStateFlow(DubUiState())
    val state: StateFlow<DubUiState> = _state.asStateFlow()
    val value: DubUiState get() = _state.value

    fun update(transform: (DubUiState) -> DubUiState) {
        _state.value = transform(_state.value)
    }

    fun isRunning(): Boolean = _state.value.phase != Phase.IDLE

    fun reset() {
        _state.value = DubUiState()
    }
}
