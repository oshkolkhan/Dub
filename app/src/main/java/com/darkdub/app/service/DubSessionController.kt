package com.darkdub.app.service

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.darkdub.app.R
import com.darkdub.app.audio.AudioRoute
import com.darkdub.app.audio.DubPlayer
import com.darkdub.app.audio.FloatRingBuffer
import com.darkdub.app.audio.MicCapture
import com.darkdub.app.audio.OriginalVolume
import com.darkdub.app.audio.Pcm
import com.darkdub.app.audio.PlaybackCapture
import com.darkdub.app.audio.ReadyCue
import com.darkdub.app.audio.SincResampler
import com.darkdub.app.audio.VolumeKeyBridge
import com.darkdub.app.audio.VolumeProblem
import com.darkdub.app.captions.CaptionTrack
import com.darkdub.app.captions.Cue
import com.darkdub.app.captions.Subtitles
import com.darkdub.app.core.Languages
import com.darkdub.app.core.LiveModels
import com.darkdub.app.core.Loc
import com.darkdub.app.core.Output
import com.darkdub.app.core.Settings
import com.darkdub.app.core.SettingsStore
import com.darkdub.app.core.UsageStore
import com.darkdub.app.media.MediaTitleWatcher
import com.darkdub.app.net.ApiCheck
import com.darkdub.app.net.GeminiLiveClient
import com.darkdub.app.record.AacRecorder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

class DubSessionController(private val context: Context) {
    private val appContext = context.applicationContext
    private val store = SettingsStore.get(appContext)
    private val usage = UsageStore.get(appContext)
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _state = MutableStateFlow(DubUiState())
    val state: StateFlow<DubUiState> = _state.asStateFlow()

    var onFinished: ((FinishedSession) -> Unit)? = null
    var onFatalError: ((Int, String) -> Unit)? = null

    private var settingsAtStart: Settings = Settings()
    private var sessionMode: DubMode? = null
    private var sessionStartedAt = 0L
    private var turnStartedAt = 0L
    private var sourceAccum = StringBuilder()
    private var targetAccum = StringBuilder()
    private val captionTrack = CaptionTrack()

    private var client: GeminiLiveClient? = null
    private var player: DubPlayer? = null
    private var originalVolume: OriginalVolume? = null
    private var readyCue: ReadyCue? = null
    private var micCapture: MicCapture? = null
    private var playbackCapture: PlaybackCapture? = null
    private var activeProjection: MediaProjection? = null
    private var watcher: MediaTitleWatcher? = null
    private var routeCallback: AudioDeviceCallback? = null
    private var audioManager: AudioManager? = null
    private var volumeBridge: VolumeKeyBridge? = null
    private var recorder: AacRecorder? = null
    private var recorderTempFile: File? = null
    private var ticker: Thread? = null
    @Volatile private var tickerRunning = false
    @Volatile private var active = false
    private var secondsAccum = 0

    // Pipeline state (rates mirror the original startSharedPipeline):
    // SCREEN: sessionRate = capture rate; MICROPHONE: sessionRate = 48000.
    private var sessionRate = 48000
    private var recResampler: SincResampler? = null // 16k capture -> sessionRate for recording
    private var sendBuffer = ShortArray(3200)
    private var sendCount = 0
    private val dubFifo = FloatRingBuffer(524288)
    @Volatile private var dubRate = 0
    private var dubResampler: SincResampler? = null
    private var dubLeftoverByte = -1
    @Volatile private var modelOpen = false
    @Volatile private var modelReady = false
    @Volatile private var dubSpeaking = false
    @Volatile private var lastDubStoppedAt = 0L
    @Volatile private var readyCueGuardUntilMs = 0L
    @Volatile private var personalConnected = false
    @Volatile private var lastModelAudioAt = 0L
    @Volatile private var lastMusicVolume = -1
    @Volatile private var quotaStopped = false

    val isActive: Boolean get() = active

    private fun publish(transform: (DubUiState) -> DubUiState) {
        _state.value = transform(_state.value)
    }

    fun start(mode: DubMode, projection: MediaProjection?, settings: Settings): Boolean {
        if (active) return false
        if (mode == DubMode.SCREEN && projection == null) {
            publish { it.copy(phase = Phase.IDLE, errorRes = R.string.err_capture, errorMessage = null) }
            mainHandler.post { onFinished?.invoke(FinishedSession()) }
            return false
        }
        val fresh = try {
            store.refresh()
        } catch (e: Exception) {
            settings
        }
        if (fresh.apiKey.isBlank()) {
            publish { it.copy(phase = Phase.IDLE, errorRes = R.string.err_no_key, errorMessage = null) }
            mainHandler.post { onFinished?.invoke(FinishedSession()) }
            return false
        }
        if (!fresh.livePlayback && !fresh.saveAudio) {
            publish { it.copy(phase = Phase.IDLE, errorRes = R.string.err_no_output, errorMessage = null) }
            mainHandler.post { onFinished?.invoke(FinishedSession()) }
            return false
        }

        settingsAtStart = fresh
        sessionMode = mode
        active = true
        quotaStopped = false
        modelOpen = false
        modelReady = false
        dubSpeaking = false
        lastDubStoppedAt = 0L
        readyCueGuardUntilMs = 0L
        lastModelAudioAt = 0L
        dubRate = 0
        dubResampler = null
        dubLeftoverByte = -1
        lastMusicVolume = -1
        dubFifo.clear()
        sendCount = 0
        captionTrack.clear()
        sourceAccum = StringBuilder()
        targetAccum = StringBuilder()
        secondsAccum = 0
        sessionStartedAt = System.currentTimeMillis()
        turnStartedAt = sessionStartedAt
        usage.addSession()
        publish {
            it.copy(
                phase = Phase.CONNECTING,
                mode = mode,
                elapsedMs = 0L,
                level = 0f,
                speaking = false,
                inputText = "",
                outputText = "",
                errorRes = null,
                errorMessage = null,
                savedFileName = null
            )
        }

        // Capture first (its rate determines the session rate), like the original.
        try {
            if (mode == DubMode.MICROPHONE) {
                val mic = MicCapture()
                micCapture = mic
                mic.start(
                    onPcm16k = { pcm -> handleCaptured(pcm) },
                    onLevel = { level -> if (!isMicSilenced()) publish { it.copy(level = level) } }
                )
                sessionRate = 48000
            } else {
                val proj = projection ?: throw IllegalStateException("Screen capture consent missing")
                activeProjection = proj
                val capture = PlaybackCapture(proj)
                playbackCapture = capture
                capture.start(
                    onPcm16k = { pcm -> handleCaptured(pcm) },
                    onLevel = { level -> publish { it.copy(level = level) } }
                )
                sessionRate = capture.sampleRate
            }
        } catch (e: Exception) {
            mainHandler.post {
                publish {
                    it.copy(
                        errorRes = if (mode == DubMode.MICROPHONE) R.string.err_mic else R.string.err_capture,
                        errorMessage = e.message
                    )
                }
            }
            stop(save = false)
            return false
        }

        val manager =
            appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audioManager = manager
        val personalDevice = AudioRoute.personalOutput(manager)
        personalConnected = AudioRoute.isPersonal(personalDevice)
        recResampler = if (sessionRate == 16000) null else SincResampler(16000, sessionRate)

        if (fresh.readyVoiceCue) {
            val cue = ReadyCue(appContext)
            if (mode == DubMode.SCREEN) cue.warmUp()
            readyCue = cue
        }

        val screen = mode == DubMode.SCREEN
        val dubPlayer = DubPlayer(
            sampleRate = sessionRate,
            prebufferMs = 60,
            maxBufferMs = 9000,
            fadeMs = 2,
            speakerUsage = if (screen) AudioAttributes.USAGE_ALARM else AudioAttributes.USAGE_MEDIA,
            headsetUsage = if (screen) {
                AudioAttributes.USAGE_VOICE_COMMUNICATION
            } else {
                AudioAttributes.USAGE_MEDIA
            },
            onActiveChanged = { speaking -> onSpeaking(speaking) },
            onPlayed = { floats, count -> dubFifo.write(floats, count) }
        )
        dubPlayer.setVolume(if (fresh.livePlayback) fresh.dubVolume else 0f)
        dubPlayer.start(personalDevice)
        player = dubPlayer

        if (screen) {
            val ov = OriginalVolume(appContext) { problem -> onVolumeProblem(problem) }
            ov.engage(personalDevice)
            ov.apply(fresh.originalMuted, fresh.originalVolume)
            originalVolume = ov
            val bridge = VolumeKeyBridge(appContext) { _, volumeIndex, _ ->
                onMusicVolumeChanged(volumeIndex)
            }
            volumeBridge = bridge
            bridge.register()
        }
        watchRoute(manager)
        publish { it.copy(audioRoute = AudioRoute.current(appContext)) }

        // Recorder at the session rate; finished audio syncs from dubFifo at flush time.
        if (fresh.saveAudio) {
            try {
                val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                val temp = File(appContext.cacheDir, "dub_${stamp}.m4a")
                temp.delete()
                val rec = AacRecorder(temp, sessionRate)
                rec.start()
                recorder = rec
                recorderTempFile = temp
            } catch (e: Exception) {
                recorder = null
                recorderTempFile = null
            }
        }

        val target = Languages.byCode(fresh.targetLang)
        val liveClient = GeminiLiveClient(
            apiKey = fresh.apiKey,
            model = LiveModels.resolve(fresh.translateModel),
            targetLanguageCode = fresh.targetLang,
            targetLanguageName = target.englishName,
            echoTargetLanguage = fresh.echoTargetLanguage,
            fixedVoiceName = if (fresh.fixedVoiceEnabled) fresh.fixedVoiceName else null,
            sourceTranscription = false,
            dubTranscription = false
        )
        liveClient.listener = liveListener
        client = liveClient
        modelOpen = true

        // Media title watcher.
        val titleWatcher = MediaTitleWatcher(appContext)
        titleWatcher.onTitleChanged = { title ->
            if (!title.isNullOrBlank()) publish { it.copy(mediaTitle = title) }
        }
        watcher = titleWatcher
        titleWatcher.start()
        publish { it.copy(mediaTitle = titleWatcher.currentTitle ?: it.mediaTitle) }

        liveClient.connect()
        startTicker()
        return true
    }

    private val liveListener = object : GeminiLiveClient.Listener {
        override fun onSetupComplete() {
            if (!modelOpen) return
            val wasReady = modelReady
            modelReady = true
            publish { it.copy(phase = Phase.LIVE, errorRes = null, errorMessage = null) }
            if (!wasReady && settingsAtStart.readyVoiceCue) {
                val isMic = sessionMode == DubMode.MICROPHONE
                if (isMic && !personalConnected) {
                    readyCueGuardUntilMs = SystemClock.elapsedRealtime() + 500L
                }
                val text = Loc.string(appContext, settingsAtStart.uiLang, R.string.ready_cue_spoken)
                readyCue?.announce(settingsAtStart.uiLang, text, isMic)
            }
        }

        override fun onAudio(pcm: ByteArray, sampleRate: Int) {
            if (!modelOpen) return
            val currentPlayer = player ?: return
            lastModelAudioAt = SystemClock.elapsedRealtime()
            if (sampleRate != dubRate) {
                dubRate = sampleRate
                dubResampler = SincResampler(sampleRate, sessionRate)
                dubLeftoverByte = -1
            }
            var floats = pushDubReader(pcm)
            if (floats.isEmpty()) return
            dubResampler?.let { floats = it.processFloats(floats) }
            if (floats.isNotEmpty()) currentPlayer.push(floats)
        }

        override fun onInputTranscript(text: String, finished: Boolean) {
            sourceAccum.append(text)
            val snapshot = sourceAccum.toString()
            mainHandler.post { publish { it.copy(inputText = snapshot) } }
        }

        override fun onOutputTranscript(text: String, finished: Boolean) {
            targetAccum.append(text)
            val snapshot = targetAccum.toString()
            mainHandler.post { publish { it.copy(outputText = snapshot) } }
        }

        override fun onTurnComplete() {
            val now = System.currentTimeMillis()
            val cue = Cue(
                startMs = (turnStartedAt - sessionStartedAt).coerceAtLeast(0L),
                endMs = (now - sessionStartedAt).coerceAtLeast(1L),
                sourceText = sourceAccum.toString().trim(),
                targetText = targetAccum.toString().trim()
            )
            if (cue.targetText.isNotBlank() || cue.sourceText.isNotBlank()) {
                captionTrack.add(cue)
            }
            sourceAccum = StringBuilder()
            targetAccum = StringBuilder()
            turnStartedAt = now
            mainHandler.post {
                publish {
                    it.copy(
                        inputText = "",
                        outputText = "",
                        lastCaption = cue.targetText.ifBlank { cue.sourceText }
                    )
                }
            }
        }

        override fun onInterrupted() {
            dubLeftoverByte = -1
            player?.reset()
            sourceAccum = StringBuilder()
            targetAccum = StringBuilder()
            turnStartedAt = System.currentTimeMillis()
        }

        override fun onUsage(inputTokens: Long, outputTokens: Long, thoughtsTokens: Long, totalTokens: Long) {
            usage.addTokens(inputTokens, outputTokens, thoughtsTokens, totalTokens)
            val current = store.value
            if (current.tokenMonitor && current.dailyTokenLimit > 0) {
                val todayTotal = usage.snapshot().today.totalTokens
                if (todayTotal >= current.dailyTokenLimit && !quotaStopped) {
                    quotaStopped = true
                    mainHandler.post {
                        publish { it.copy(errorRes = R.string.err_quota) }
                        stop(save = false)
                    }
                }
            }
        }

        override fun onError(code: Int, status: String?, message: String?) {
            val kind = ApiCheck.mapKind(code, status, message)
            if (kind == ApiCheck.Kind.QUOTA) {
                usage.addTokens(0L, 0L, 0L, 0L, quotaHit = true)
            }
            val res = kindToRes(kind)
            mainHandler.post {
                if (active || modelOpen) {
                    publish { it.copy(errorRes = res, errorMessage = message) }
                }
            }
        }

        override fun onClosed(code: Int, reason: String) {
            mainHandler.post {
                if (active && (code == 1007 || code == 1008)) {
                    val kind = ApiCheck.mapKind(code, null, reason)
                    publish { it.copy(errorRes = kindToRes(kind), errorMessage = reason) }
                    onFatalError?.invoke(code, reason)
                }
            }
        }
    }

    /** PCM16 bytes -> floats with a persistent leftover byte (server chunks may split samples). */
    private fun pushDubReader(bytes: ByteArray): FloatArray {
        val combined = if (dubLeftoverByte >= 0) {
            val merged = ByteArray(bytes.size + 1)
            merged[0] = dubLeftoverByte.toByte()
            System.arraycopy(bytes, 0, merged, 1, bytes.size)
            merged
        } else {
            bytes
        }
        val evenSize = combined.size / 2 * 2
        dubLeftoverByte = if (combined.size % 2 == 1) combined[combined.size - 1].toInt() else -1
        if (evenSize <= 0) return FloatArray(0)
        val shorts = Pcm.bytesToShorts(if (evenSize == combined.size) combined else combined.copyOf(evenSize))
        return FloatArray(shorts.size) { i -> shorts[i].toFloat() / 32768f }
    }

    private fun isMicSilenced(): Boolean {
        if (sessionMode != DubMode.MICROPHONE) return false
        val now = SystemClock.elapsedRealtime()
        return now < readyCueGuardUntilMs && !personalConnected && settingsAtStart.livePlayback &&
            (dubSpeaking || now - lastDubStoppedAt < 450L)
    }

    /** Capture callback: 16k PCM from the capture threads. */
    private fun handleCaptured(pcm16k: ByteArray) {
        if (!active) return
        var shorts = Pcm.bytesToShorts(pcm16k)
        if (isMicSilenced()) {
            shorts = ShortArray(shorts.size)
        }
        // Accumulate and flush 100 ms blocks (1600 samples) to the model.
        if (sendCount + shorts.size > sendBuffer.size) {
            sendBuffer = sendBuffer.copyOf(maxOf(sendBuffer.size * 2, sendCount + shorts.size))
        }
        System.arraycopy(shorts, 0, sendBuffer, sendCount, shorts.size)
        sendCount += shorts.size
        while (sendCount >= 1600) {
            client?.sendAudio(Pcm.shortsToBytes(sendBuffer.copyOf(1600)))
            System.arraycopy(sendBuffer, 1600, sendBuffer, 0, sendCount - 1600)
            sendCount -= 1600
        }
        // Recording path at the session rate.
        if (recorder != null && settingsAtStart.saveAudio) {
            val atSession = recResampler?.process(shorts) ?: shorts
            feedRecorder(atSession)
        }
    }

    private fun feedRecorder(capturedAtSession: ShortArray) {
        val rec = recorder ?: return
        if (!settingsAtStart.saveAudio) return
        val source = settingsAtStart.audioSource
        val n = capturedAtSession.size
        if (n <= 0) return
        val dub = FloatArray(n)
        val dubRead = if (source == "dub" || source == "mix") dubFifo.read(dub, n) else 0
        val out = ShortArray(n)
        for (i in 0 until n) {
            val cap = capturedAtSession[i].toFloat() / 32768f
            val d = if (i < dubRead) dub[i] else 0f
            val mixed = when (source) {
                "mix" -> (cap + d) * 0.5f
                "original" -> cap
                else -> d
            }
            out[i] = (mixed * 32767f).roundToInt().coerceIn(-32768, 32767).toShort()
        }
        rec.feed(Pcm.shortsToBytes(out))
    }

    private fun pumpTailToRecorder() {
        val rec = recorder ?: return
        if (!settingsAtStart.saveAudio) return
        val source = settingsAtStart.audioSource
        if (source != "dub" && source != "mix") return
        while (dubFifo.available() > 0) {
            val buf = FloatArray(minOf(4096, dubFifo.available()))
            val n = dubFifo.read(buf, buf.size)
            if (n <= 0) break
            val shorts = ShortArray(n)
            Pcm.floatToShort(buf, n, shorts)
            rec.feed(Pcm.shortsToBytes(shorts))
        }
    }

    private fun onSpeaking(speaking: Boolean) {
        if (dubSpeaking && !speaking) {
            lastDubStoppedAt = SystemClock.elapsedRealtime()
        }
        dubSpeaking = speaking
        publish { it.copy(speaking = speaking) }
    }

    private fun onVolumeProblem(problem: VolumeProblem) {
        if (active) {
            publish { it.copy(errorRes = R.string.err_mute_failed) }
        }
    }

    private fun isKeyPress(previous: Int, current: Int, expected: Int): Boolean {
        if (current < 0 || current == expected) return false
        val p = if (previous < 0) expected else previous
        if (p < 0) return false
        val delta = abs(current - p)
        return delta in 1..2
    }

    private fun onMusicVolumeChanged(volumeIndex: Int) {
        val ov = originalVolume ?: return
        val expected = ov.expectedMusic()
        if (expected >= 0 && volumeIndex != expected) {
            val keyPress = isKeyPress(lastMusicVolume, volumeIndex, expected)
            val current = store.value
            if (!keyPress || !current.volumeKeysDub) {
                if (!keyPress) {
                    if (current.originalMuted || current.volumeKeysDub) ov.enforce()
                } else if (current.originalMuted) {
                    ov.enforce()
                }
            } else {
                val previous = if (lastMusicVolume < 0) expected else lastMusicVolume
                val direction = if (volumeIndex <= previous) -1 else 1
                ov.stepDub(direction)
                ov.enforce()
            }
        }
        lastMusicVolume = volumeIndex
    }

    private fun watchRoute(manager: AudioManager) {
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
                onRouteDevicesChanged(manager, addedDevices)
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
                onRouteDevicesChanged(manager, removedDevices)
            }
        }
        try {
            manager.registerAudioDeviceCallback(callback, mainHandler)
        } catch (e: Exception) {
        }
        routeCallback = callback
    }

    private fun onRouteDevicesChanged(manager: AudioManager, devices: Array<out AudioDeviceInfo>) {
        if (!active) return
        val device = AudioRoute.personalOutput(manager)
        personalConnected = AudioRoute.isPersonal(device)
        player?.setRoute(device)
        if (sessionMode == DubMode.SCREEN) {
            originalVolume?.onRouteChanged(device)
            mainHandler.postDelayed({
                if (active) {
                    originalVolume?.apply(settingsAtStart.originalMuted, settingsAtStart.originalVolume)
                }
            }, 1200L)
        }
        publish { it.copy(audioRoute = AudioRoute.deviceKind(devices)) }
    }

    private fun startTicker() {
        tickerRunning = true
        ticker = Thread {
            while (tickerRunning && active) {
                try {
                    Thread.sleep(250L)
                } catch (e: Exception) {
                }
                if (!active) break
                val elapsed = System.currentTimeMillis() - sessionStartedAt
                publish { it.copy(elapsedMs = elapsed) }
                secondsAccum++
                if (secondsAccum >= 4) {
                    secondsAccum = 0
                    usage.addSeconds(1L)
                }
            }
        }.apply { isDaemon = true; name = "DubTicker"; start() }
    }

    fun stop(save: Boolean = true) {
        stopInternal(save)
    }

    fun failWith(errorRes: Int) {
        publish { it.copy(errorRes = errorRes, phase = Phase.IDLE, speaking = false) }
        if (active) {
            stop(save = false)
        } else {
            mainHandler.post { onFinished?.invoke(FinishedSession()) }
        }
    }

    private fun stopInternal(save: Boolean) {
        if (!active) return
        active = false
        modelOpen = false
        modelReady = false
        tickerRunning = false
        val current = store.value
        publish { it.copy(phase = Phase.FINISHING, speaking = false) }

        try {
            micCapture?.stop()
        } catch (e: Exception) {
        }
        try {
            playbackCapture?.stop()
        } catch (e: Exception) {
        }
        micCapture = null
        playbackCapture = null
        try {
            activeProjection?.stop()
        } catch (e: Exception) {
        }
        activeProjection = null

        try {
            client?.sendAudioStreamEnd()
        } catch (e: Exception) {
        }
        try {
            player?.drain()
        } catch (e: Exception) {
        }
        // Give the final dubbed audio a short window to arrive and play.
        try {
            Thread.sleep(900L)
        } catch (e: Exception) {
        }
        try {
            client?.close()
        } catch (e: Exception) {
        }
        client = null

        try {
            pumpTailToRecorder()
        } catch (e: Exception) {
        }
        try {
            player?.stop()
        } catch (e: Exception) {
        }
        player = null

        var audioName: String? = null
        var subtitleName: String? = null
        val shouldSaveAudio = save && current.saveAudio
        val shouldSaveSubtitle = save && current.saveSubtitle
        val cues = captionTrack.cues()
        // Flush trailing partial turn into captions.
        val trailing = Cue(
            startMs = (turnStartedAt - sessionStartedAt).coerceAtLeast(0L),
            endMs = (System.currentTimeMillis() - sessionStartedAt).coerceAtLeast(1L),
            sourceText = sourceAccum.toString().trim(),
            targetText = targetAccum.toString().trim()
        )
        val finalCues = if ((trailing.targetText.isNotBlank() || trailing.sourceText.isNotBlank())) {
            cues + trailing
        } else {
            cues
        }

        val finishedRecFile: File? = try {
            recorder?.finish()
        } catch (e: Exception) {
            null
        }
        recorder = null
        val recFile = finishedRecFile ?: recorderTempFile
        recorderTempFile = null

        if (shouldSaveAudio || shouldSaveSubtitle) {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(sessionStartedAt))
            val mediaTitle = _state.value.mediaTitle
            val base = Output.sessionBaseName(mediaTitle, current.useOriginalFilename, stamp)
            if (shouldSaveAudio && recFile != null && recFile.exists() && recFile.length() > 0L) {
                val fileName = "$base.m4a"
                val uri = Output.publishAudio(appContext, recFile, fileName)
                if (uri != null) audioName = fileName
            }
            if (shouldSaveSubtitle && finalCues.isNotEmpty()) {
                val ext = if (current.subtitleFormat.equals("vtt", ignoreCase = true)) "vtt" else "srt"
                val mime = if (ext == "vtt") "text/vtt" else "text/plain"
                val content = Subtitles.fileContent(
                    format = current.subtitleFormat,
                    cues = finalCues,
                    offsetMs = current.subtitleOffsetMs.toLong(),
                    bilingual = current.bilingualSubtitle
                )
                val fileName = "$base.$ext"
                val uri = Output.publishText(appContext, content, fileName, mime)
                if (uri != null) subtitleName = fileName
            }
        }
        try {
            recFile?.delete()
        } catch (e: Exception) {
        }

        try {
            originalVolume?.release()
        } catch (e: Exception) {
        }
        originalVolume = null
        try {
            readyCue?.release()
        } catch (e: Exception) {
        }
        readyCue = null
        try {
            watcher?.stop()
        } catch (e: Exception) {
        }
        watcher = null
        routeCallback?.let { cb ->
            try {
                audioManager?.unregisterAudioDeviceCallback(cb)
            } catch (e: Exception) {
            }
        }
        routeCallback = null
        audioManager = null
        try {
            volumeBridge?.unregister()
        } catch (e: Exception) {
        }
        volumeBridge = null
        try {
            ticker?.interrupt()
        } catch (e: Exception) {
        }
        ticker = null
        dubFifo.clear()

        val elapsedSeconds = ((System.currentTimeMillis() - sessionStartedAt) / 1000L).coerceAtLeast(0L)
        if (elapsedSeconds > 0) usage.addSeconds(elapsedSeconds % 60L)

        publish {
            it.copy(
                phase = Phase.IDLE,
                speaking = false,
                level = 0f,
                savedFileName = audioName ?: subtitleName
            )
        }
        onFinished?.invoke(
            FinishedSession(
                audioFileName = audioName,
                subtitleFileName = subtitleName,
                hasSavedAudio = audioName != null
            )
        )
    }

    private fun kindToRes(kind: ApiCheck.Kind): Int = when (kind) {
        ApiCheck.Kind.OK -> R.string.api_ok_simple
        ApiCheck.Kind.BAD_KEY -> R.string.api_bad_key
        ApiCheck.Kind.QUOTA -> R.string.api_quota_hit
        ApiCheck.Kind.REGION_BLOCKED -> R.string.api_region_blocked
        ApiCheck.Kind.MODEL_MISSING -> R.string.api_model_missing
        ApiCheck.Kind.NO_FREE_TIER -> R.string.api_no_free_tier
        ApiCheck.Kind.OFFLINE -> R.string.api_offline
        ApiCheck.Kind.UNKNOWN -> R.string.api_issue_simple
    }
}
