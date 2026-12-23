package com.darkdub.app.service

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.PowerManager
import android.os.SystemClock
import com.darkdub.app.R
import com.darkdub.app.audio.AudioRoute
import com.darkdub.app.audio.DubPlayer
import com.darkdub.app.audio.FloatRingBuffer
import com.darkdub.app.audio.Int16StreamReader
import com.darkdub.app.audio.MicCapture
import com.darkdub.app.audio.OriginalVolume
import com.darkdub.app.audio.Pcm
import com.darkdub.app.audio.PlaybackCapture
import com.darkdub.app.audio.ReadyCue
import com.darkdub.app.audio.SincResampler
import com.darkdub.app.audio.VolumeKeyBridge
import com.darkdub.app.audio.VolumeProblem
import com.darkdub.app.core.Languages
import com.darkdub.app.core.LiveModels
import com.darkdub.app.core.Loc
import com.darkdub.app.core.Output
import com.darkdub.app.core.Settings
import com.darkdub.app.core.SettingsStore
import com.darkdub.app.core.UsageSample
import com.darkdub.app.core.UsageStore
import com.darkdub.app.net.GeminiLiveClient
import com.darkdub.app.overlay.BubbleArm
import com.darkdub.app.overlay.BubbleView
import kotlin.math.max
import kotlin.math.sqrt

class DubSessionController(
    private val context: Context,
    private val handler: Handler,
    private val mainHandler: Handler,
    private val notifications: DubNotifications,
    private val bubbles: BubbleController,
    private val onRequestStopService: () -> Unit
) {
    @Volatile var settings: Settings = SettingsStore.get(context).value
        private set
    private val usage: UsageStore = UsageStore.get(context)
    private val recorder = SessionRecorder(context)

    private var activeModel: String = "gemini-4-live-translate"
    private var activeMode: DubMode = DubMode.APP_AUDIO
    private val dubReader = Int16StreamReader()
    private val dubFifo = FloatRingBuffer(524288)
    private var sendBuffer = FloatArray(6400)
    private var sendCount: Int = 0
    private var micSilence = FloatArray(0)
    private var recSilence = FloatArray(0)
    private var sessionName: String = ""
    @Volatile private var sessionRate: Int = 48000
    @Volatile private var sessionCaptureRate: Int = 48000
    private var dubRate: Int = 0

    @Volatile var sessionOwned: Boolean = false
        private set
    @Volatile var standby: Boolean = false
        private set
    @Volatile private var stopping: Boolean = false
    @Volatile private var modelOpen: Boolean = false
    @Volatile private var modelReady: Boolean = false
    @Volatile private var personalOutputConnected: Boolean = false
    @Volatile private var dubSpeaking: Boolean = false
    @Volatile private var lastDubStoppedAt: Long = 0L
    @Volatile private var lastModelAudioAt: Long = 0L
    @Volatile private var readyCueGuardUntilMs: Long = 0L
    @Volatile private var capturedFramesTotal: Long = 0L
    private var startedAt: Long = 0L
    private var ticks: Int = 0
    private var lastLevelAt: Long = 0L
    private var lastInputLevelAt: Long = 0L
    private var muteProblemShown: Boolean = false

    private var player: DubPlayer? = null
    private var client: GeminiLiveClient? = null
    private var capture: PlaybackCapture? = null
    private var micCapture: MicCapture? = null
    private var projection: MediaProjection? = null
    private var originalVolume: OriginalVolume? = null
    private var volumeKeys: VolumeKeyBridge? = null
    private var routeWatcher: android.media.AudioDeviceCallback? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var readyCue: ReadyCue? = null
    private var apiResampler: SincResampler? = null
    private var dubResampler: SincResampler? = null
    private var micRecordResampler: SincResampler? = null

    private val ticker = object : Runnable {
        override fun run() {
            val elapsed = elapsedMs()
            SessionState.update { it.copy(elapsedMs = elapsed) }
            bubbles.setElapsed(elapsed)
            ticks++
            if (ticks % ENFORCE_EVERY_TICKS == 0 &&
                activeMode == DubMode.APP_AUDIO &&
                (settings.originalMuted || settings.volumeKeysDub)
            ) {
                originalVolume?.enforce()
            }
            if (!stopping) {
                handler.postDelayed(this, TICK_MS)
            }
        }
    }

    private val watchdog = Runnable {
        onRequestStopService()
    }

    private val liveListener: GeminiLiveClient.Listener = object : GeminiLiveClient.Listener {
        override fun onReady() {
            if (!modelOpen) return
            val wasReady = modelReady
            modelReady = true
            SessionState.update { state ->
                val keepError = state.errorCode == "err.muteFailed"
                state.copy(
                    phase = if (state.phase == Phase.CONNECTING) Phase.LIVE else state.phase,
                    readyToPlay = true,
                    errorCode = if (keepError) state.errorCode else null,
                    errorDetail = if (keepError) state.errorDetail else null
                )
            }
            usage.clearQuota()
            bubbles.setMode(BubbleView.Mode.LIVE)
            notifications.update(settings.uiLang, sessionName)
            if (!wasReady && settings.readyVoiceCue) {
                val isMic = activeMode == DubMode.MICROPHONE
                if (isMic && !personalOutputConnected) {
                    readyCueGuardUntilMs = SystemClock.elapsedRealtime() + READY_CUE_GUARD_MS
                }
                val text = Loc.string(context, settings.uiLang, R.string.ready_cue_spoken)
                readyCue?.announce(settings.uiLang, text, isMic)
            }
        }

        override fun onAudio(data: ByteArray, rate: Int) {
            if (!modelOpen) return
            val activePlayer = player ?: return
            lastModelAudioAt = SystemClock.elapsedRealtime()
            if (dubRate != rate) {
                dubRate = rate
                dubResampler = SincResampler(rate, sessionRate)
                dubReader.reset()
            }
            var floats = dubReader.push(data)
            if (floats.isEmpty()) return
            dubResampler?.process(floats)?.let { floats = it }
            activePlayer.push(floats)
        }

        override fun onSourceText(text: String) {
        }

        override fun onDubText(text: String) {
        }

        override fun onError(code: String, detail: String?) {
            if (!modelOpen) return
            SessionState.update { it.copy(errorCode = code, errorDetail = detail) }
        }

        override fun onQuota(message: String?, retryDelayMs: Long) {
            usage.noteQuota(message, retryDelayMs)
        }

        override fun onUsage(sample: UsageSample) {
            usage.record(sample, activeModel)
        }

        override fun onInterrupted() {
            if (!modelOpen) return
            dubReader.reset()
            player?.reset()
        }
    }

    fun markStarted() {
        sessionOwned = true
        standby = false
        stopping = false
    }

    fun setSettings(newSettings: Settings) {
        settings = newSettings
    }

    fun currentSessionName(): String = sessionName

    fun begin(resultCode: Int, data: Intent) {
        try {
            beginSession(resultCode, data)
        } catch (e: Exception) {
            fail("err.start", e.message)
        }
    }

    fun beginMic() {
        try {
            beginMicSession()
        } catch (e: Exception) {
            fail("err.start", e.message)
        }
    }

    fun fail(code: String, detail: String?) {
        releaseSession()
        sessionOwned = false
        stopping = false
        SessionState.update { it.copy(phase = Phase.IDLE, errorCode = code, errorDetail = detail) }
        bubbles.hide()
        onRequestStopService()
    }

    fun finish() {
        if (!sessionOwned || stopping) return
        stopping = true
        handler.removeCallbacks(ticker)
        mainHandler.postDelayed(watchdog, SHUTDOWN_WATCHDOG_MS)
        SessionState.update { it.copy(phase = Phase.FINISHING) }
        bubbles.setMode(BubbleView.Mode.FINISHING)
        notifications.update(settings.uiLang, sessionName)
        var savedFiles: List<String> = emptyList()
        try {
            savedFiles = closeEverythingAndSave()
        } catch (e: Exception) {
            releaseSession()
        }
        sessionOwned = false
        dubSpeaking = false
        SessionState.update { it.copy(phase = Phase.IDLE, savedFiles = savedFiles) }
        mainHandler.removeCallbacks(watchdog)
        notifications.publishSaved(settings.uiLang, savedFiles)
        if (activeMode == DubMode.APP_AUDIO && bubbles.keepAlive(settings)) {
            enterStandby()
        } else {
            onRequestStopService()
        }
    }

    fun onDestroy() {
        mainHandler.removeCallbacks(watchdog)
        if (sessionOwned && !stopping) {
            releaseSession()
            SessionState.update { it.copy(phase = Phase.IDLE) }
        }
        readyCue?.release()
        readyCue = null
        sessionOwned = false
        bubbles.hide()
        notifications.clear()
    }

    fun releaseSession() {
        stopping = true
        dubSpeaking = false
        handler.removeCallbacks(ticker)
        modelOpen = false
        try {
            capture?.stop()
        } catch (e: Exception) {
        }
        capture = null
        try {
            micCapture?.stop()
        } catch (e: Exception) {
        }
        micCapture = null
        try {
            client?.close()
        } catch (e: Exception) {
        }
        client = null
        try {
            player?.stop()
        } catch (e: Exception) {
        }
        player = null
        volumeKeys?.stop()
        volumeKeys = null
        unwatchRoute()
        try {
            originalVolume?.release()
        } catch (e: Exception) {
        }
        originalVolume = null
        recorder.discard()
        try {
            projection?.stop()
        } catch (e: Exception) {
        }
        projection = null
        releaseWakeLock()
    }

    fun applyLiveVolumes() {
        if (activeMode == DubMode.APP_AUDIO) {
            originalVolume?.apply(settings.originalMuted, settings.originalVolume)
        }
        player?.setVolume(if (settings.livePlayback) settings.dubVolume else 0f)
    }

    private fun elapsedMs(): Long =
        if (startedAt == 0L) 0L else max(0L, SystemClock.elapsedRealtime() - startedAt)

    private fun enterStandby() {
        standby = true
        stopping = false
        startedAt = 0L
        sessionName = ""
        sendCount = 0
        lastLevelAt = 0L
        lastInputLevelAt = 0L
        dubRate = 0
        capturedFramesTotal = 0L
        dubFifo.clear()
        dubReader.reset()
        apiResampler = null
        dubResampler = null
        micRecordResampler = null
        handler.removeCallbacks(ticker)
        notifications.clear()
        settings = SettingsStore.get(context).refresh()
        bubbles.resetToIdle(settings)
    }

    private fun resetCountersForStart(mode: DubMode): Boolean {
        if (projection != null || capture != null || micCapture != null) return false
        activeMode = mode
        settings = SettingsStore.get(context).refresh()
        dubFifo.clear()
        dubReader.reset()
        dubRate = 0
        sendCount = 0
        lastLevelAt = 0L
        lastInputLevelAt = 0L
        lastModelAudioAt = 0L
        lastDubStoppedAt = 0L
        readyCueGuardUntilMs = 0L
        dubSpeaking = false
        capturedFramesTotal = 0L
        modelReady = false
        muteProblemShown = false
        ticks = 0
        return when {
            settings.apiKeys.isEmpty() -> {
                fail("err.noKey", null)
                false
            }
            !(settings.livePlayback || settings.saveAudio) -> {
                fail("err.noOutput", null)
                false
            }
            else -> true
        }
    }

    private fun beginSession(resultCode: Int, data: Intent) {
        if (!resetCountersForStart(DubMode.APP_AUDIO)) return
        val manager = context.getSystemService("media_projection") as MediaProjectionManager
        val obtained = try {
            manager.getMediaProjection(resultCode, data)
        } catch (e: Exception) {
            null
        }
        if (obtained == null) {
            fail("err.capture", null)
            return
        }
        projection = obtained
        obtained.registerCallback(
            object : MediaProjection.Callback() {
                override fun onStop() {
                    handler.post { finish() }
                }
            },
            handler
        )
        val playbackCapture = PlaybackCapture(obtained)
        if (playbackCapture.start { mono, count -> onCaptured(mono, count) }) {
            capture = playbackCapture
            val rate = playbackCapture.sampleRate
            startSharedPipeline(rate, rate, DubMode.APP_AUDIO)
        } else {
            fail("err.capture", null)
        }
    }

    private fun beginMicSession() {
        if (!resetCountersForStart(DubMode.MICROPHONE)) return
        val mic = MicCapture()
        val started = mic.start(
            onFloats = { mono, count -> onMicCaptured(mono, count) },
            onError = {
                handler.post {
                    if (sessionOwned && !stopping) {
                        fail("err.mic", null)
                    }
                }
            }
        )
        if (started) {
            micCapture = mic
            startSharedPipeline(mic.sampleRate, MIC_PLAYBACK_RATE, DubMode.MICROPHONE)
        } else {
            fail("err.mic", null)
        }
    }

    private fun startSharedPipeline(captureRate: Int, playbackRate: Int, pipelineMode: DubMode) {
        startedAt = SystemClock.elapsedRealtime()
        if (settings.readyVoiceCue && readyCue == null) {
            val cue = ReadyCue(context)
            if (pipelineMode == DubMode.APP_AUDIO) {
                cue.warmUp()
            }
            readyCue = cue
        }
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val personal = AudioRoute.personalOutput(audioManager)
        personalOutputConnected = AudioRoute.isPersonal(personal)
        val isMic = pipelineMode == DubMode.MICROPHONE
        val title = if (isMic) {
            Loc.string(context, settings.uiLang, R.string.nav_voice)
        } else {
            null
        }
        sessionName = Output.sessionName(
            title,
            null,
            Loc.string(context, settings.uiLang, R.string.app_name)
        )
        SessionState.update {
            DubUiState(
                phase = Phase.CONNECTING,
                mode = pipelineMode,
                personalOutput = personalOutputConnected,
                sessionName = sessionName
            )
        }
        acquireWakeLock()
        sessionRate = playbackRate
        sessionCaptureRate = captureRate
        apiResampler = SincResampler(captureRate, API_INPUT_RATE)
        micRecordResampler = if (captureRate == playbackRate) {
            null
        } else {
            SincResampler(captureRate, playbackRate)
        }
        val activePlayer = DubPlayer(
            sampleRate = playbackRate,
            prebufferMs = PREBUFFER_FAST_MS.toInt(),
            speakerUsage = if (isMic) 1 else 4,
            headsetUsage = if (isMic) 1 else 2,
            onActiveChanged = { speaking -> onSpeaking(speaking) },
            onPlayed = { samples, count ->
                dubFifo.write(samples, count)
                meter(samples, count)
            }
        )
        activePlayer.setVolume(if (settings.livePlayback) settings.dubVolume else 0f)
        activePlayer.start(personal)
        player = activePlayer
        if (pipelineMode == DubMode.APP_AUDIO) {
            val volumes = OriginalVolume(context) { problem -> onVolumeProblem(problem) }
            volumes.engage(personal)
            volumes.apply(settings.originalMuted, settings.originalVolume)
            originalVolume = volumes
            val keys = VolumeKeyBridge(context, handler) { previous, newValue ->
                onMusicVolumeChanged(previous, newValue)
            }
            keys.start()
            volumeKeys = keys
        }
        watchRoute(audioManager)
        recorder.prepare(settings, sessionName, playbackRate)
        val resolvedModel = LiveModels.resolve(settings.translateModel)
        activeModel = resolvedModel
        modelOpen = true
        val liveClient = GeminiLiveClient(
            apiKeys = settings.apiKeys,
            model = resolvedModel,
            targetLanguageCode = settings.targetLang,
            targetLanguageName = Languages.english(settings.targetLang),
            echoTargetLanguage = settings.echoTargetLanguage,
            fixedVoiceName = if (settings.fixedVoiceEnabled) settings.fixedVoiceName else null,
            sourceTranscription = false,
            dubTranscription = false,
            listener = liveListener
        )
        liveClient.connect()
        client = liveClient
        usage.startSession()
        if (pipelineMode == DubMode.APP_AUDIO && settings.showBubble) {
            BubbleArm.arm(context)
            bubbles.ensure(settings, true)
        }
        bubbles.setElapsed(0L)
        bubbles.setMode(BubbleView.Mode.CONNECTING)
        handler.postDelayed(ticker, TICK_MS)
        notifications.update(settings.uiLang, sessionName)
    }

    private fun onCaptured(samples: FloatArray, count: Int) {
        if (stopping) return
        capturedFramesTotal += count
        val resampled = apiResampler?.process(samples, count)
        if (resampled != null && resampled.isNotEmpty()) {
            if (sendCount + resampled.size > sendBuffer.size) {
                sendBuffer = sendBuffer.copyOf(maxOf(sendBuffer.size * 2, sendCount + resampled.size))
            }
            resampled.copyInto(sendBuffer, sendCount)
            sendCount += resampled.size
            while (sendCount >= SEND_CHUNK_FRAMES) {
                client?.sendAudio(Pcm.floatToPcm16Bytes(sendBuffer, SEND_CHUNK_FRAMES))
                System.arraycopy(sendBuffer, SEND_CHUNK_FRAMES, sendBuffer, 0, sendCount - SEND_CHUNK_FRAMES)
                sendCount -= SEND_CHUNK_FRAMES
            }
        }
        val recordResampler = micRecordResampler
        if (recordResampler != null) {
            if (settings.saveAudio) {
                if (settings.audioSource != "mix") {
                    val expected = (count.toLong() * sessionRate.toLong() /
                        max(1, sessionCaptureRate).toLong()).toInt()
                    if (expected > 0) {
                        if (recSilence.size < expected) {
                            recSilence = FloatArray(expected)
                        }
                        recorder.feedCaptured(recSilence, expected, dubFifo, settings)
                    }
                } else {
                    val converted = recordResampler.process(samples, count)
                    if (converted.isNotEmpty()) {
                        recorder.feedCaptured(converted, converted.size, dubFifo, settings)
                    }
                }
            }
        } else {
            recorder.feedCaptured(samples, count, dubFifo, settings)
        }
    }

    private fun onMicCaptured(samples: FloatArray, count: Int) {
        if (stopping) return
        val now = SystemClock.elapsedRealtime()
        val echoSafe = personalOutputConnected || !settings.livePlayback ||
            (!dubSpeaking && now - lastDubStoppedAt >= SPEAKER_ECHO_TAIL_MS)
        if (now >= readyCueGuardUntilMs && echoSafe) {
            postInputLevel(computeRms(samples, count))
            onCaptured(samples, count)
        } else {
            if (micSilence.size < count) {
                micSilence = FloatArray(count)
            }
            postInputLevel(0f)
            onCaptured(micSilence, count)
        }
    }

    private fun computeRms(samples: FloatArray, count: Int): Float {
        if (count <= 0) return 0f
        var sum = 0f
        var index = 0
        while (index < count) {
            sum += samples[index] * samples[index]
            index += 2
        }
        val rms = sqrt((sum / max(1, count / 2).toFloat()).toDouble()).toFloat()
        return (rms * 4.2f).coerceIn(0f, 1f)
    }

    private fun meter(samples: FloatArray, count: Int) {
        if (count <= 0) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastLevelAt < LEVEL_POST_MS) return
        lastLevelAt = now
        var sum = 0f
        var index = 0
        while (index < count) {
            sum += samples[index] * samples[index]
            index += 4
        }
        val rms = sqrt((sum / max(1, count / 4).toFloat()).toDouble()).toFloat()
        bubbles.setLevel((rms * 3.4f).coerceIn(0f, 1f))
    }

    private fun postInputLevel(level: Float) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastInputLevelAt < LEVEL_POST_MS) return
        lastInputLevelAt = now
        SessionState.update { it.copy(inputLevel = level) }
    }

    private fun onSpeaking(speaking: Boolean) {
        if (dubSpeaking && !speaking) {
            lastDubStoppedAt = SystemClock.elapsedRealtime()
        }
        dubSpeaking = speaking
        SessionState.update { it.copy(speaking = speaking) }
        bubbles.setSpeaking(speaking)
    }

    private fun onRouteChanged(manager: AudioManager) {
        if (stopping) return
        val personal = AudioRoute.personalOutput(manager)
        personalOutputConnected = AudioRoute.isPersonal(personal)
        SessionState.update { it.copy(personalOutput = personalOutputConnected) }
        player?.setRoute(personal)
        if (activeMode == DubMode.APP_AUDIO) {
            originalVolume?.onRouteChanged(personal)
            handler.postDelayed({
                if (!stopping) {
                    originalVolume?.apply(settings.originalMuted, settings.originalVolume)
                }
            }, 1200L)
        }
    }

    private fun onMusicVolumeChanged(previous: Int, newValue: Int) {
        if (stopping) return
        val volumes = originalVolume ?: return
        val expected = volumes.expectedMusic()
        if (expected < 0 || newValue == expected) return
        val isKey = VolumeKeyBridge.isKeyPress(previous, newValue, expected)
        if (isKey && settings.volumeKeysDub) {
            val base = if (previous < 0) expected else previous
            volumes.stepDub(if (newValue <= base) -1 else 1)
            volumes.enforce()
        } else if (!isKey && (settings.originalMuted || settings.volumeKeysDub)) {
            volumes.enforce()
        } else if (isKey && settings.originalMuted) {
            volumes.enforce()
        }
    }

    private fun onVolumeProblem(problem: VolumeProblem) {
        if (muteProblemShown) return
        muteProblemShown = true
        SessionState.update {
            it.copy(errorCode = "err.muteFailed", errorDetail = problem.name)
        }
    }

    private fun watchRoute(manager: AudioManager) {
        unwatchRoute()
        routeWatcher = try {
            AudioRoute.watch(manager, handler) { onRouteChanged(manager) }
        } catch (e: Exception) {
            null
        }
    }

    private fun unwatchRoute() {
        val watcher = routeWatcher ?: return
        routeWatcher = null
        try {
            val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            manager.unregisterAudioDeviceCallback(watcher)
        } catch (e: Exception) {
        }
    }

    private fun endModelInput() {
        val activeClient = client ?: return
        if (sendCount > 0) {
            activeClient.sendAudio(Pcm.floatToPcm16Bytes(sendBuffer, sendCount))
            sendCount = 0
        }
        activeClient.endAudio()
    }

    private fun closeEverythingAndSave(): List<String> {
        capture?.stop()
        capture = null
        micCapture?.stop()
        micCapture = null
        try {
            endModelInput()
        } catch (e: Exception) {
        }
        val activePlayer = player
        activePlayer?.drain()
        val drainStart = SystemClock.elapsedRealtime()
        val deadline = drainStart + MAX_DRAIN_MS
        val minWait = if (modelReady) TAIL_MIN_WAIT_MS else 120L
        try {
            while (activePlayer != null) {
                recorder.pumpTail(dubFifo)
                val now = SystemClock.elapsedRealtime()
                val quietLongEnough = lastModelAudioAt == 0L || now - lastModelAudioAt >= TAIL_QUIET_MS
                val waitedLongEnough = now - drainStart >= minWait
                if (now >= deadline || (quietLongEnough && activePlayer.isDrained && waitedLongEnough)) {
                    break
                }
                Thread.sleep(TAIL_POLL_MS)
            }
        } catch (e: InterruptedException) {
        }
        modelOpen = false
        try {
            client?.close()
        } catch (e: Exception) {
        }
        client = null
        try {
            activePlayer?.stop()
        } catch (e: Exception) {
        }
        player = null
        recorder.pumpTail(dubFifo)
        volumeKeys?.stop()
        volumeKeys = null
        unwatchRoute()
        try {
            originalVolume?.release()
        } catch (e: Exception) {
        }
        originalVolume = null
        if (!bubbles.keepAlive(settings)) {
            bubbles.hide()
        }
        val result = recorder.finalizeAndSave(sessionName, sessionName)
        sessionName = result.first
        SessionState.update { it.copy(sessionName = result.first) }
        try {
            projection?.stop()
        } catch (e: Exception) {
        }
        projection = null
        releaseWakeLock()
        return result.second
    }

    private fun acquireWakeLock() {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val lock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AIGolden:session")
        lock.setReferenceCounted(false)
        lock.acquire(14_400_000L)
        wakeLock = lock
    }

    private fun releaseWakeLock() {
        val lock = wakeLock ?: return
        wakeLock = null
        try {
            if (lock.isHeld) {
                lock.release()
            }
        } catch (e: Exception) {
        }
    }

    companion object {
        const val API_INPUT_RATE = 16000
        const val MIC_PLAYBACK_RATE = 48000
        const val SEND_CHUNK_FRAMES = 1600
        const val PREBUFFER_FAST_MS = 60
        const val TICK_MS = 250L
        const val LEVEL_POST_MS = 60L
        const val ENFORCE_EVERY_TICKS = 4
        const val MAX_DRAIN_MS = 8000L
        const val TAIL_POLL_MS = 40L
        const val TAIL_QUIET_MS = 1200L
        const val TAIL_MIN_WAIT_MS = 1800L
        const val SHUTDOWN_WATCHDOG_MS = 25000L
        const val READY_CUE_GUARD_MS = 500L
        const val SPEAKER_ECHO_TAIL_MS = 450L
    }
}
