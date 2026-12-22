package com.qwaicode.dobleparsi.net

import android.util.Base64
import com.qwaicode.dobleparsi.core.LiveModelMode
import com.qwaicode.dobleparsi.core.LiveModels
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
    private val sourceTranscription: Boolean = true,
    private val dubTranscription: Boolean = true,
    private val manualReconnect: Boolean = false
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
    @Volatile private var closedByUser = false
    @Volatile var reconnectAttempt: Int = 0
        private set
    private var resumptionHandle: String? = null
    private var triedBareTranslateSetup: Boolean = false
    private var wantsConnection = false

    private val mode: LiveModelMode get() = LiveModels.mode(model)

    fun modelPath(): String = "models/" + LiveModels.normalize(model)!!

    fun connect() {
        wantsConnection = true
        closedByUser = false
        openSocket()
    }

    private fun openSocket() {
        val gen = ++generation
        setupDone = false
        val url = "wss://generativelanguage.googleapis.com/ws/" +
            "google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=" + apiKey
        val request = Request.Builder().url(url).build()
        socket?.cancel()
        socket = http.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (gen == generation) sendSetup()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (gen == generation) handleMessage(text, webSocket, gen)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, reason)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (gen == generation) socketGone(webSocket, code, reason)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (gen == generation) {
                    val code = response?.code ?: 0
                    val message = response?.let {
                        try { it.body?.string()?.take(1000) } catch (e: Exception) { null }
                    } ?: t.message
                    socketGone(webSocket, code, message.orEmpty())
                }
            }
        })
    }

    fun close() {
        wantsConnection = false
        closedByUser = true
        generation++
        try { socket?.close(1000, "client done") } catch (e: Exception) { }
        socket = null
        http.connectionPool.evictAll()
    }

    fun sendAudio(pcm16: ByteArray) {
        if (pcm16.isEmpty() || !setupDone) return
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
        } catch (e: Exception) { }
    }

    private fun handleMessage(text: String, webSocket: WebSocket, gen: Int) {
        val root = try { JSONObject(text) } catch (e: Exception) { return }
        if (root.has("setupComplete") || root.has("setup_complete")) {
            setupDone = true
            reconnectAttempt = 0
            listener?.onSetupComplete()
            return
        }
        root.optJSONObject("sessionResumptionUpdate")?.let { update ->
            update.optString("newHandle", "").let { if (it.isNotEmpty()) resumptionHandle = it }
            if (update.optBoolean("resumable", false) && wantsConnection && !closedByUser) {
                // Session will be resumed on the next socket with the stored handle.
            }
        }
        root.optJSONObject("usageMetadata")?.let { usage ->
            listener?.onUsage(
                usage.optLong("promptTokenCount", 0L),
                usage.optLong("candidatesTokenCount", 0L),
                usage.optLong("thoughtsTokenCount", 0L),
                usage.optLong("totalTokenCount", 0L)
            )
        }
        root.optJSONObject("goAway")?.let {
            val timeLeft = it.optLong("timeLeftMs", 0L)
            if (timeLeft > 0 && wantsConnection && !closedByUser) {
                val delay = ReconnectPolicy.goAwayDelayMs(timeLeft)
                Thread {
                    try { Thread.sleep(delay) } catch (e: Exception) { }
                    if (wantsConnection && !closedByUser && gen == generation) openSocket()
                }.start()
            }
        }
        val serverContent = root.optJSONObject("serverContent") ?: run {
            root.optString("error", "").let { if (it.isNotEmpty()) listener?.onError(0, null, it) }
            return
        }
        serverContent.optJSONObject("inputTranscription")?.let { tr ->
            val t = tr.optString("text", "")
            if (t.isNotEmpty()) listener?.onInputTranscript(t, false)
        }
        serverContent.optJSONObject("outputTranscription")?.let { tr ->
            val t = tr.optString("text", "")
            if (t.isNotEmpty()) listener?.onOutputTranscript(t, false)
        }
        val modelTurn = serverContent.optJSONObject("modelTurn")
        val parts = modelTurn?.optJSONArray("parts")
        if (parts != null) {
            for (i in 0 until parts.length()) {
                val part = parts.optJSONObject(i) ?: continue
                val inline = part.optJSONObject("inlineData") ?: continue
                val data = inline.optString("data", "")
                if (data.isEmpty()) continue
                val mime = inline.optString("mimeType", "")
                val rate = parseRate(mime, 24000)
                try {
                    listener?.onAudio(Base64.decode(data, Base64.NO_WRAP), rate)
                } catch (e: Exception) { }
            }
        }
        if (serverContent.has("interrupted")) listener?.onInterrupted()
        if (serverContent.has("turnComplete")) listener?.onTurnComplete()
    }

    private fun parseRate(mimeType: String, fallback: Int): Int {
        val idx = mimeType.indexOf("rate=")
        if (idx < 0) return fallback
        val digits = mimeType.substring(idx + 5).takeWhile { it.isDigit() }
        return digits.toIntOrNull() ?: fallback
    }

    private fun socketGone(webSocket: WebSocket, code: Int, reason: String) {
        if (closedByUser || !wantsConnection) {
            listener?.onClosed(code, reason)
            return
        }
        val isQuota = LiveProtocol.isQuota(code, null, reason)
        if (isQuota) {
            listener?.onError(429, "RESOURCE_EXHAUSTED", reason)
        }
        if (LiveProtocol.isFatalClose(code)) {
            listener?.onError(code, null, reason)
            listener?.onClosed(code, reason)
            wantsConnection = false
            return
        }
        // Translate models: retry once without voice hint / speech config if setup never completed.
        if (!setupDone && mode == LiveModelMode.TRANSLATE && !triedBareTranslateSetup) {
            triedBareTranslateSetup = true
            listener?.onClosed(code, reason)
            openSocket()
            return
        }
        if (manualReconnect) {
            listener?.onClosed(code, reason)
            wantsConnection = false
            return
        }
        listener?.onClosed(code, reason)
        reconnectAttempt++
        val delay = if (isQuota) ReconnectPolicy.quotaDelayMs(reconnectAttempt, null)
        else ReconnectPolicy.delayMs(reconnectAttempt)
        val gen = generation
        Thread {
            try { Thread.sleep(delay) } catch (e: Exception) { }
            if (wantsConnection && !closedByUser && gen == generation) openSocket()
        }.start()
    }
}
