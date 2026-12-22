package com.darkdub.app.net

import android.util.Base64
import android.util.Log
import com.darkdub.app.core.LiveModelMode
import com.darkdub.app.core.LiveModels
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class GeminiLiveClient(
    private val apiKey: String,
    private val model: String,
    private val targetLanguageCode: String,
    private val targetLanguageName: String,
    private val echoTargetLanguage: Boolean,
    private val fixedVoiceName: String?,
    private val sourceTranscription: Boolean = false,
    private val dubTranscription: Boolean = false
) {
    interface Listener {
        fun onSetupComplete()
        fun onAudio(pcm: ByteArray, sampleRate: Int)
        fun onInputTranscript(text: String, finished: Boolean)
        fun onOutputTranscript(text: String, finished: Boolean)
        fun onTurnComplete()
        fun onInterrupted()
        fun onUsage(inputTokens: Long, outputTokens: Long, thoughtsTokens: Long, totalTokens: Long)
        fun onError(code: Int, status: String?, message: String?)
        fun onClosed(code: Int, reason: String)
    }

    var listener: Listener? = null

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    @Volatile private var socket: WebSocket? = null
    @Volatile private var generation = 0
    @Volatile var setupDone: Boolean = false
        private set
    @Volatile private var everReady = false
    @Volatile private var closedByUser = false
    @Volatile private var gaveUp = false
    @Volatile var reconnectAttempt: Int = 0
        private set
    private var quotaHits = 0
    private var resumptionHandle: String? = null
    private var triedBareTranslateSetup = false
    private var triedQueryFallback = false
    private var useHeaderAuth = true
    private var wantsConnection = false

    private val pending = ArrayDeque<ByteArray>()
    private val pendingLock = Any()
    @Volatile private var reconnectSeq = 0

    private val mode: LiveModelMode get() = LiveModels.mode(model)

    fun modelPath(): String = "models/" + (LiveModels.normalize(model) ?: LiveModels.resolve(model))

    fun connect() {
        wantsConnection = true
        closedByUser = false
        gaveUp = false
        openSocket()
    }

    private fun openSocket() {
        if (closedByUser || gaveUp || !wantsConnection) return
        val gen = ++generation
        setupDone = false
        val endpoint =
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        val builder = Request.Builder()
        if (useHeaderAuth) {
            builder.url(endpoint).header("x-goog-api-key", apiKey)
        } else {
            builder.url("$endpoint?key=$apiKey")
        }
        try {
            socket?.cancel()
        } catch (e: Exception) {
        }
        socket = http.newWebSocket(builder.build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (gen == generation) sendSetup()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (gen == generation) handleMessage(text, gen)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                try {
                    webSocket.close(code, reason)
                } catch (e: Exception) {
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (gen == generation) socketGone(code, 0, reason)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (gen == generation) {
                    val httpCode = response?.code ?: -1
                    val message = response?.let {
                        try {
                            it.body?.string()?.take(1000)
                        } catch (e: Exception) {
                            null
                        }
                    } ?: t.message
                    socketGone(-1, httpCode, message.orEmpty())
                }
            }
        })
    }

    fun close() {
        wantsConnection = false
        closedByUser = true
        reconnectSeq++
        generation++
        setupDone = false
        try {
            socket?.close(1000, "client done")
        } catch (e: Exception) {
        }
        socket = null
        synchronized(pendingLock) { pending.clear() }
    }

    fun sendAudio(pcm16: ByteArray) {
        if (pcm16.isEmpty() || closedByUser || gaveUp) return
        synchronized(pendingLock) {
            if (!setupDone) {
                pending.addLast(pcm16.copyOf())
                while (pending.size > 24) pending.removeFirst()
                return
            }
        }
        sendAudioNow(pcm16)
    }

    private fun sendAudioNow(pcm16: ByteArray) {
        if (pcm16.isEmpty()) return
        val encoded = Base64.encodeToString(pcm16, Base64.NO_WRAP)
        val json = JSONObject().put(
            "realtimeInput",
            JSONObject().put(
                "audio",
                JSONObject().put("data", encoded).put("mimeType", "audio/pcm;rate=16000")
            )
        )
        sendJson(json)
    }

    fun sendAudioStreamEnd() {
        if (!setupDone || closedByUser) return
        sendJson(JSONObject().put("realtimeInput", JSONObject().put("audioStreamEnd", true)))
    }

    private fun sendSetup() {
        val generationConfig = JSONObject().put(
            "responseModalities",
            org.json.JSONArray().put("AUDIO")
        )
        val setup = JSONObject().put("model", modelPath())
        if (mode != LiveModelMode.TRANSLATE) {
            setup.put(
                "systemInstruction",
                JSONObject().put(
                    "parts",
                    org.json.JSONArray().put(
                        JSONObject().put(
                            "text",
                            LiveProtocol.interpreterInstruction(targetLanguageName, targetLanguageCode)
                        )
                    )
                )
            )
            setup.put(
                "realtimeInputConfig",
                JSONObject()
                    .put("activityHandling", "NO_INTERRUPTION")
                    .put(
                        "automaticActivityDetection",
                        JSONObject().put("silenceDurationMs", 500).put("prefixPaddingMs", 120)
                    )
            )
            setup.put("contextWindowCompression", JSONObject().put("slidingWindow", JSONObject()))
        } else {
            generationConfig.put(
                "translationConfig",
                JSONObject()
                    .put("targetLanguageCode", targetLanguageCode)
                    .put("echoTargetLanguage", echoTargetLanguage)
            )
            if (!triedBareTranslateSetup) {
                val voice = fixedVoiceName?.trim().orEmpty()
                if (voice.isEmpty()) {
                    setup.put(
                        "systemInstruction",
                        JSONObject().put(
                            "parts",
                            org.json.JSONArray().put(
                                JSONObject().put(
                                    "text",
                                    LiveProtocol.voiceGenderHintInstruction(targetLanguageName, targetLanguageCode)
                                )
                            )
                        )
                    )
                } else {
                    generationConfig.put(
                        "speechConfig",
                        JSONObject().put(
                            "voiceConfig",
                            JSONObject().put(
                                "prebuiltVoiceConfig",
                                JSONObject().put("voiceName", voice)
                            )
                        )
                    )
                }
            }
        }
        setup.put("generationConfig", generationConfig)
        if (sourceTranscription) setup.put("inputAudioTranscription", JSONObject())
        if (dubTranscription) setup.put("outputAudioTranscription", JSONObject())
        val resumption = JSONObject()
        resumptionHandle?.let { resumption.put("handle", it) }
        setup.put("sessionResumption", resumption)
        sendJson(JSONObject().put("setup", setup))
    }

    private fun sendJson(json: JSONObject) {
        try {
            socket?.send(json.toString())
        } catch (e: Exception) {
        }
    }

    private fun handleMessage(text: String, gen: Int) {
        val root = try {
            JSONObject(text)
        } catch (e: Exception) {
            return
        }
        root.optJSONObject("usageMetadata")?.let { usage ->
            listener?.onUsage(
                usage.optLong("promptTokenCount", usage.optLong("prompt_token_count", 0L)),
                usage.optLong(
                    "candidatesTokenCount",
                    usage.optLong(
                        "candidates_token_count",
                        usage.optLong("responseTokenCount", usage.optLong("response_token_count", 0L))
                    )
                ),
                usage.optLong("thoughtsTokenCount", usage.optLong("thoughts_token_count", 0L)),
                usage.optLong("totalTokenCount", usage.optLong("total_token_count", 0L))
            )
        }
        root.optJSONObject("error")?.let { error ->
            val message = error.optString("message", "")
            val code = error.optInt("code", 0)
            val status = error.optString("status", "")
            if (LiveProtocol.isQuota(code, status.ifEmpty { null }, message)) {
                dropSocket()
                onQuotaHit(message, retryDelayOf(error, message))
            } else if (everReady) {
                listener?.onError(code, status.ifEmpty { null }, message)
            } else {
                dropSocket()
                if (mode == LiveModelMode.TRANSLATE && !triedBareTranslateSetup) {
                    Log.w(
                        "GeminiLiveClient",
                        "Setup error on ${LiveModels.resolve(model)} (fixedVoice=$fixedVoiceName): $message — retrying bare"
                    )
                    triedBareTranslateSetup = true
                    openSocket()
                } else {
                    giveUp(1008, code, message)
                }
            }
            return
        }
        if (root.has("setupComplete") || root.has("setup_complete")) {
            val flushed: List<ByteArray>
            synchronized(pendingLock) {
                setupDone = true
                everReady = true
                reconnectAttempt = 0
                quotaHits = 0
                flushed = pending.toList()
                pending.clear()
            }
            listener?.onSetupComplete()
            for (pcm in flushed) sendAudioNow(pcm)
            return
        }
        root.optJSONObject("sessionResumptionUpdate")?.let { update ->
            if (update.optBoolean("resumable", false)) {
                val handle = update.optString("newHandle", "")
                if (handle.isNotEmpty()) resumptionHandle = handle
            }
        }
        root.optJSONObject("goAway")?.let { goAway ->
            var timeLeftMs = goAway.optLong("timeLeftMs", 0L)
            if (timeLeftMs <= 0L) {
                timeLeftMs = secondsToMs(goAway.optString("timeLeft", ""))
            }
            if (timeLeftMs > 0 && wantsConnection && !closedByUser && !gaveUp) {
                val delay = ReconnectPolicy.goAwayDelayMs(timeLeftMs)
                val token = ++reconnectSeq
                Thread {
                    try {
                        Thread.sleep(delay)
                    } catch (e: Exception) {
                    }
                    if (token == reconnectSeq && wantsConnection && !closedByUser && !gaveUp && gen == generation) {
                        dropSocket()
                        openSocket()
                    }
                }.apply { isDaemon = true; name = "LiveGoAway"; start() }
            }
        }
        val serverContent = root.optJSONObject("serverContent") ?: return
        val inputTr = serverContent.optJSONObject("inputTranscription")
            ?: serverContent.optJSONObject("input_transcription")
        inputTr?.let { tr ->
            val t = tr.optString("text", "")
            if (t.isNotEmpty()) listener?.onInputTranscript(t, false)
        }
        val outputTr = serverContent.optJSONObject("outputTranscription")
            ?: serverContent.optJSONObject("output_transcription")
        outputTr?.let { tr ->
            val t = tr.optString("text", "")
            if (t.isNotEmpty()) listener?.onOutputTranscript(t, false)
        }
        val parts = serverContent.optJSONObject("modelTurn")?.optJSONArray("parts")
        if (parts != null) {
            for (i in 0 until parts.length()) {
                val part = parts.optJSONObject(i) ?: continue
                val inline = part.optJSONObject("inlineData") ?: part.optJSONObject("inline_data")
                    ?: continue
                val data = inline.optString("data", "")
                if (data.isEmpty()) continue
                val mime = inline.optString("mimeType", inline.optString("mime_type", ""))
                val rate = parseRate(mime, 24000)
                try {
                    listener?.onAudio(Base64.decode(data, Base64.NO_WRAP), rate)
                } catch (e: Exception) {
                }
            }
        }
        if (serverContent.optBoolean("interrupted", false)) listener?.onInterrupted()
        if (serverContent.has("turnComplete")) listener?.onTurnComplete()
    }

    private fun parseRate(mimeType: String, fallback: Int): Int {
        val idx = mimeType.indexOf("rate=")
        if (idx < 0) return fallback
        val digits = mimeType.substring(idx + 5).takeWhile { it.isDigit() }
        val parsed = digits.toIntOrNull() ?: return fallback
        return if (parsed > 0) parsed else fallback
    }

    private fun secondsToMs(value: String): Long {
        val match = Regex("^(\\d+(?:\\.\\d+)?)s$").find(value.trim()) ?: return 0L
        val seconds = match.groupValues[1].toDoubleOrNull() ?: return 0L
        return (seconds * 1000.0).toLong()
    }

    private fun retryDelayOf(error: JSONObject, message: String): Long {
        val details = error.optJSONArray("details") ?: return 0L
        for (i in 0 until details.length()) {
            val detail = details.optJSONObject(i) ?: continue
            val delay = secondsToMs(detail.optString("retryDelay", ""))
            if (delay > 0) return delay
        }
        return secondsToMs(message)
    }

    private fun dropSocket() {
        val old = socket
        socket = null
        setupDone = false
        generation++
        if (old != null) {
            try {
                old.close(1000, "reconnect")
            } catch (e: Exception) {
            }
        }
    }

    private fun giveUp(closeCode: Int, httpCode: Int, reason: String) {
        gaveUp = true
        wantsConnection = false
        reconnectSeq++
        synchronized(pendingLock) { pending.clear() }
        listener?.onError(if (httpCode > 0) httpCode else closeCode, null, reason)
        val reportedClose = if (closeCode == 1007 || closeCode == 1008) closeCode else 1008
        listener?.onClosed(reportedClose, reason)
    }

    private fun onQuotaHit(reason: String, retryMs: Long) {
        quotaHits++
        listener?.onError(429, "RESOURCE_EXHAUSTED", reason)
        val delay = ReconnectPolicy.quotaDelayMs(quotaHits, retryMs.takeIf { it > 0 })
        scheduleReconnect(delay)
    }

    private fun scheduleReconnect(delayMs: Long) {
        if (closedByUser || gaveUp || !wantsConnection) return
        val token = ++reconnectSeq
        val delay = maxOf(250L, delayMs)
        Thread {
            try {
                Thread.sleep(delay)
            } catch (e: Exception) {
            }
            if (token == reconnectSeq && wantsConnection && !closedByUser && !gaveUp) {
                openSocket()
            }
        }.apply { isDaemon = true; name = "LiveReconnect"; start() }
    }

    private fun socketGone(closeCode: Int, httpCode: Int, reason: String) {
        if (closedByUser || !wantsConnection) {
            listener?.onClosed(closeCode, reason)
            return
        }
        val wasEverReady = everReady
        socket = null
        setupDone = false
        generation++
        val quota = LiveProtocol.isQuota(httpCode, null, reason) ||
            (httpCode == 0 && LiveProtocol.isQuota(closeCode, null, reason))
        if (quota) {
            onQuotaHit(reason, 0L)
            return
        }
        if (!wasEverReady && useHeaderAuth && !triedQueryFallback &&
            (httpCode == 400 || httpCode == 401 || httpCode == 403 || closeCode == -1)
        ) {
            useHeaderAuth = false
            triedQueryFallback = true
            openSocket()
            return
        }
        if (!wasEverReady && mode == LiveModelMode.TRANSLATE && !triedBareTranslateSetup && closeCode == 1007) {
            Log.w(
                "GeminiLiveClient",
                "Setup closed 1007 on ${LiveModels.resolve(model)} (fixedVoice=$fixedVoiceName): $reason — retrying bare"
            )
            triedBareTranslateSetup = true
            openSocket()
            return
        }
        if (!wasEverReady && (LiveProtocol.isFatalClose(closeCode) ||
                httpCode == 400 || httpCode == 401 || httpCode == 403 || httpCode == 404)
        ) {
            giveUp(closeCode, httpCode, reason)
            return
        }
        reconnectAttempt++
        listener?.onError(0, null, reason)
        scheduleReconnect(ReconnectPolicy.delayMs(reconnectAttempt))
    }
}
