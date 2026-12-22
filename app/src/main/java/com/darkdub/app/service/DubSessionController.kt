package com.darkdub.app.service

import android.content.Context
import android.media.AudioManager
import android.media.AudioDeviceCallback
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.Looper
import com.darkdub.app.R
import com.darkdub.app.audio.AudioRoute
import com.darkdub.app.audio.DubPlayer
import com.darkdub.app.audio.DuckController
import com.darkdub.app.audio.MicCapture
import com.darkdub.app.audio.Pcm
import com.darkdub.app.audio.PlaybackCapture
import com.darkdub.app.audio.ReadyCue
import com.darkdub.app.audio.SincResampler
import com.darkdub.app.audio.VolumeKeyBridge
import com.darkdub.app.captions.CaptionTrack
import com.darkdub.app.captions.Cue
import com.darkdub.app.captions.Subtitles
import com.darkdub.app.core.Languages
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
    private var duck: DuckController? = null
    private var micCapture: MicCapture? = null
    private var playbackCapture: PlaybackCapture? = null
    private var activeProjection: MediaProjection? = null
    private var watcher: MediaTitleWatcher? = null
    private var routeCallback: AudioDeviceCallback? = null
    private var volumeBridge: VolumeKeyBridge? = null
    private var recorder: AacRecorder? = null
    private var recorderTempFile: File? = null
    private var ticker: Thread? = null
    @Volatile private var tickerRunning = false
    @Volatile private var active = false
    private var secondsAccum = 0
    private val recorderRate = 24000
    private var originalResampler: SincResampler? = null
    @Volatile private var latestDubShorts: ShortArray = ShortArray(0)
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
        settingsAtStart = settings
        sessionMode = mode
        active = true
        quotaStopped = false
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

        val duckController = DuckController(appContext)
        duckController.begin()
        duck = duckController

        val dubPlayer = DubPlayer()
        dubPlayer.onSpeakingChanged = { speaking ->
            publish { it.copy(speaking = speaking) }
            duckController.apply(store.value, speaking)
        }
        player = dubPlayer

        // Recorder (temp file, published to Downloads/Darkdub on finish).
        val wantsRecord = settings.saveAudio || settings.audioSource == "mix"
        if (wantsRecord) {
            try {
                val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                val temp = File(appContext.cacheDir, "dub_${stamp}.m4a")
                temp.delete()
                val rec = AacRecorder(temp, recorderRate)
                rec.start()
                recorder = rec
                recorderTempFile = temp
            } catch (e: Exception) {
                recorder = null
                recorderTempFile = null
            }
        }
        originalResampler = SincResampler(16000, recorderRate)

        val target = Languages.byCode(settings.targetLang)
        val liveClient = GeminiLiveClient(
            apiKey = settings.apiKey,
            model = settings.translateModel,
            targetLanguageCode = target.code,
            targetLanguageName = target.nativeName.ifBlank { target.englishName },
            echoTargetLanguage = settings.echoTargetLanguage,
            fixedVoiceName = if (settings.fixedVoiceEnabled) settings.fixedVoiceName else null,
            sourceTranscription = true,
            dubTranscription = true,
            manualReconnect = false
        )
        liveClient.listener = object : GeminiLiveClient.Listener {
            override fun onSetupComplete() {
                mainHandler.post {
                    publish { it.copy(phase = Phase.LIVE) }
                    turnStartedAt = System.currentTimeMillis()
                    if (store.value.readyVoiceCue) {
                        ReadyCue.playToneCue()
                    }
                }
            }

            override fun onAudio(pcm: ByteArray, sampleRate: Int) {
                val current = store.value
                dubPlayer.enqueue(pcm, sampleRate, current.dubVolume, current.dubSyncMs)
                if (current.saveAudio && current.audioSource == "dub") {
                    val shorts = Pcm.bytesToShorts(pcm)
                    latestDubShorts = shorts
                    val converted = if (sampleRate != recorderRate) {
                        SincResampler(sampleRate, recorderRate).process(shorts)
                    } else shorts
                    recorder?.feed(Pcm.shortsToBytes(converted))
                } else {
                    latestDubShorts = Pcm.bytesToShorts(pcm)
                }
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
                dubPlayer.flush()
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
                    publish { it.copy(errorRes = res, errorMessage = message) }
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
        client = liveClient

        // Media title watcher.
        val titleWatcher = MediaTitleWatcher(appContext)
        titleWatcher.onTitleChanged = { title ->
            if (!title.isNullOrBlank()) publish { it.copy(mediaTitle = title) }
        }
        watcher = titleWatcher
        titleWatcher.start()
        publish { it.copy(mediaTitle = titleWatcher.currentTitle ?: it.mediaTitle) }

        // Audio route.
        val routeCb = AudioRoute.watch(appContext) { route ->
            publish { it.copy(audioRoute = route) }
        }
        routeCallback = routeCb

        // Volume keys bridge.
        val bridge = VolumeKeyBridge(appContext) { _, volumeIndex, maxVolume ->
            if (maxVolume <= 0) return@VolumeKeyBridge
            if (dubPlayer.isSpeaking) return@VolumeKeyBridge
            val fraction = volumeIndex.toFloat() / maxVolume.toFloat()
            val current = store.value
            store.update { s ->
                if (s.volumeKeysDub) s.copy(dubVolume = fraction) else s.copy(originalVolume = fraction)
            }
            if (current.volumeKeysDub) {
                // keep duck baseline in sync
            }
        }
        volumeBridge = bridge
        bridge.register()

        // Capture.
        try {
            if (mode == DubMode.MICROPHONE) {
                val mic = MicCapture()
                micCapture = mic
                mic.start(
                    onPcm16k = { pcm ->
                        liveClient.sendAudio(pcm)
                        handleOriginalForRecording(pcm)
                    },
                    onLevel = { level -> publish { it.copy(level = level) } }
                )
            } else {
                val proj = projection ?: throw IllegalStateException("Screen capture consent missing")
                activeProjection = proj
                val capture = PlaybackCapture(proj)
                playbackCapture = capture
                capture.start(
                    onPcm16k = { pcm ->
                        liveClient.sendAudio(pcm)
                        handleOriginalForRecording(pcm)
                    },
                    onLevel = { level ->
                        val threshold = store.value.originalLevel
                        publish { it.copy(level = if (level > threshold) level else it.level * 0.9f) }
                    }
                )
            }
        } catch (e: Exception) {
            mainHandler.post {
                publish { it.copy(errorRes = if (mode == DubMode.MICROPHONE) R.string.err_mic else R.string.err_capture, errorMessage = e.message) }
            }
            stop(save = false)
            return false
        }

        liveClient.connect()
        startTicker()
        return true
    }

    private fun handleOriginalForRecording(pcm16k: ByteArray) {
        val current = store.value
        if (!current.saveAudio) return
        val rec = recorder ?: return
        if (current.audioSource == "dub") return
        val shorts16 = Pcm.bytesToShorts(pcm16k)
        val resampler = originalResampler ?: SincResampler(16000, recorderRate).also { originalResampler = it }
        val original24 = resampler.process(shorts16)
        if (current.audioSource == "mix") {
            val dub = latestDubShorts
            val dub24 = if (dub.isNotEmpty()) {
                // latestDubShorts are at the server rate (usually 24000 = recorderRate)
                dub
            } else {
                ShortArray(original24.size)
            }
            rec.feed(Pcm.shortsToBytes(Pcm.mix(original24, dub24)))
        } else {
            rec.feed(Pcm.shortsToBytes(original24))
        }
    }

    private fun startTicker() {
        tickerRunning = true
        ticker = Thread {
            while (tickerRunning && active) {
                try { Thread.sleep(250L) } catch (e: Exception) { }
                if (!active) break
                player?.updateSpeakingWatchdog()
                val elapsed = System.currentTimeMillis() - sessionStartedAt
                publish { it.copy(elapsedMs = elapsed) }
                duck?.apply(store.value, player?.isSpeaking == true)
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
        tickerRunning = false
        val current = store.value
        publish { it.copy(phase = Phase.FINISHING, speaking = false) }

        try { micCapture?.stop() } catch (e: Exception) { }
        try { playbackCapture?.stop() } catch (e: Exception) { }
        micCapture = null
        playbackCapture = null
        try { activeProjection?.stop() } catch (e: Exception) { }
        activeProjection = null

        try { client?.sendAudioStreamEnd() } catch (e: Exception) { }
        // Give the final dubbed audio a short window to arrive and play.
        try { Thread.sleep(900L) } catch (e: Exception) { }
        try { client?.close() } catch (e: Exception) { }
        client = null

        try { player?.flush() } catch (e: Exception) { }
        try { player?.release() } catch (e: Exception) { }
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
        try { recFile?.delete() } catch (e: Exception) { }

        try { duck?.release() } catch (e: Exception) { }
        duck = null
        try { watcher?.stop() } catch (e: Exception) { }
        watcher = null
        routeCallback?.let { cb ->
            try { AudioRoute.unwatch(appContext, cb) } catch (e: Exception) { }
        }
        routeCallback = null
        try { volumeBridge?.unregister() } catch (e: Exception) { }
        volumeBridge = null
        try { ticker?.interrupt() } catch (e: Exception) { }
        ticker = null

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
