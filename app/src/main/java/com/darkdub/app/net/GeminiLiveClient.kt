package com.darkdub.app.net

import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Base64
import android.util.Log
import com.darkdub.app.core.LiveModelMode
import com.darkdub.app.core.LiveModels
import com.darkdub.app.core.UsageSample
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.max

class GeminiLiveClient(
    private val apiKeys: List<String>,
    model: String,
    private val targetLanguageCode: String,
    private val targetLanguageName: String,
    private val echoTargetLanguage: Boolean,
    private val fixedVoiceName: String? = null,
    private val sourceTranscription: Boolean = false,
    private val dubTranscription: Boolean = false,
    private val listener: Listener
) {
    interface Listener {
        fun onReady()
        fun onAudio(data: ByteArray, rate: Int)
        fun onSourceText(text: String)
        fun onDubText(text: String)
        fun onError(code: String, detail: String?)
        fun onQuota(message: String?, retryDelayMs: Long)
        fun onUsage(sample: UsageSample)
        fun onInterrupted()
    }

    private val model: String = LiveModels.resolve(model)
    private val mode: LiveModelMode = LiveModels.mode(this.model)
    private val http: OkHttpClient = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()
    private val thread = HandlerThread("gemini-live").apply { start() }
    private val handler = Handler(thread.looper)
    private val endpoint =
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
    private val pending = ArrayDeque<ByteArray>()

    @Volatile private var closed: Boolean = false
    private var socket: WebSocket? = null
    private var ready: Boolean = false
    private var everReady: Boolean = false
    private var gaveUp: Boolean = false
    private var generation: Int = 0
    private var failures: Int = 0
    private var quotaHits: Int = 0
    private var keyIndex: Int = apiKeys.indexOf(lastGoodKey).coerceAtLeast(0)
    private var rotations: Int = 0
    private val apiKey: String get() = apiKeys.getOrElse(keyIndex) { "" }
    private var resumptionHandle: String? = null
    private var useHeaderAuth: Boolean = true
    private var triedQueryFallback: Boolean = false
    private var triedBareTranslateSetup: Boolean = false

    private val reconnectTask = Runnable { reconnectNow() }
    private val goAwayTask = Runnable { reconnectNow() }

    fun connect() {
        handler.post { openSocket() }
    }

    fun sendAudio(pcm: ByteArray) {
        if (closed) return
        handler.post {
            if (closed) return@post
            if (ready) {
                sendAudioNow(pcm)
            } else {
                pending.addLast(pcm)
                while (pending.size > MAX_PENDING_CHUNKS) {
                    pending.removeFirst()
                }
            }
        }
    }

    fun endAudio() {
        if (closed) return
        handler.post {
            if (!closed && ready) {
                sendJson(JSONObject().put("realtimeInput", JSONObject().put("audioStreamEnd", 1)))
            }
        }
    }

    fun close() {
        if (closed) return
        closed = true
        val latch = CountDownLatch(1)
        val posted = handler.post {
            try {
                ready = false
                generation++
                handler.removeCallbacks(reconnectTask)
                handler.removeCallbacks(goAwayTask)
                try {
                    socket?.close(1000, "session finished")
                } catch (e: Exception) {
                }
                socket = null
                pending.clear()
                latch.countDown()
                try {
                    http.dispatcher.executorService.shutdown()
                } catch (e: Exception) {
                }
                thread.quitSafely()
            } catch (e: Exception) {
                latch.countDown()
                throw e
            }
        }
        if (posted && Looper.myLooper() != thread.looper) {
            try {
                latch.await(CLOSE_WAIT_MS, TimeUnit.MILLISECONDS)
            } catch (e: Exception) {
            }
        }
    }

    private fun isCurrent(webSocket: WebSocket, socketGeneration: Int): Boolean =
        !closed && socketGeneration == generation && webSocket == socket

    private fun openSocket() {
        if (closed || gaveUp) return
        val request = if (useHeaderAuth) {
            Request.Builder()
                .url(endpoint)
                .header("x-goog-api-key", apiKey)
                .build()
        } else {
            Request.Builder()
                .url("$endpoint?key=$apiKey")
                .build()
        }
        val currentGeneration = generation
        ready = false
        socket = http.newWebSocket(request, SocketListener(currentGeneration))
    }

    private inner class SocketListener(private val socketGeneration: Int) : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            handler.post {
                if (!closed && socketGeneration == generation && webSocket == socket) {
                    sendSetup()
                }
            }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            handler.post { handleMessage(text, webSocket, socketGeneration) }
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            val text = bytes.utf8()
            handler.post { handleMessage(text, webSocket, socketGeneration) }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            try {
                webSocket.close(1000, null)
            } catch (e: Exception) {
            }
            handler.post { socketGone(webSocket, socketGeneration, code, reason, 0) }
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            handler.post { socketGone(webSocket, socketGeneration, code, reason, 0) }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val httpCode = response?.code ?: 0
            val reason = response?.message?.takeIf { it.isNotBlank() } ?: t.message
            handler.post { socketGone(webSocket, socketGeneration, -1, reason, httpCode) }
        }
    }

    private fun socketGone(
        webSocket: WebSocket,
        socketGeneration: Int,
        closeCode: Int,
        reason: String?,
        httpCode: Int
    ) {
        if (!isCurrent(webSocket, socketGeneration)) return
        val wasEverReady = everReady
        socket = null
        ready = false
        generation++
        handler.removeCallbacks(goAwayTask)
        if (LiveProtocol.isQuota(httpCode, null, reason)) {
            onQuotaHit(reason, 0L)
            return
        }
        val headerFallbackEligible = !wasEverReady && useHeaderAuth && !triedQueryFallback &&
            (httpCode == 400 || httpCode == 401 || httpCode == 403 || closeCode == -1)
        if (!headerFallbackEligible) {
            val bareRetryEligible = !wasEverReady && mode == LiveModelMode.TRANSLATE &&
                !triedBareTranslateSetup && closeCode == 1007
            if (!bareRetryEligible) {
                val fatal = !wasEverReady && (LiveProtocol.isFatalClose(closeCode) ||
                    httpCode == 400 || httpCode == 401 || httpCode == 403 || httpCode == 404)
                if (!fatal) {
                    failures++
                    listener.onError("err.socket", reason)
                    scheduleReconnect(ReconnectPolicy.backoff(failures))
                } else {
                    if (!rotateKey()) giveUp("err.setup", reason)
                }
            } else {
                Log.w(
                    TAG,
                    "Setup closed 1007 on $model (fixedVoice=$fixedVoiceName): $reason — retrying bare"
                )
                triedBareTranslateSetup = true
                openSocket()
            }
        } else {
            useHeaderAuth = false
            triedQueryFallback = true
            openSocket()
        }
    }

    private fun handleMessage(text: String, webSocket: WebSocket, socketGeneration: Int) {
        if (!isCurrent(webSocket, socketGeneration)) return
        val root = try {
            JSONObject(text)
        } catch (e: Exception) {
            return
        }
        val usageJson = root.optJSONObject("usageMetadata") ?: root.optJSONObject("usage_metadata")
        if (usageJson != null) {
            val sample = parseUsage(usageJson)
            if (!sample.isEmpty()) {
                listener.onUsage(sample)
            }
        }
        val error = root.optJSONObject("error")
        if (error == null) {
            val resumption = root.optJSONObject("sessionResumptionUpdate")
                ?: root.optJSONObject("session_resumption_update")
            if (resumption != null) {
                var handle = resumption.optString("newHandle")
                if (handle.isEmpty()) handle = resumption.optString("new_handle")
                if (resumption.optBoolean("resumable") && handle.isNotEmpty()) {
                    resumptionHandle = handle
                }
            }
            val goAway = root.optJSONObject("goAway") ?: root.optJSONObject("go_away")
            if (goAway != null) {
                var timeLeft = goAway.optString("timeLeft")
                if (timeLeft.isEmpty()) timeLeft = goAway.optString("time_left")
                handler.removeCallbacks(goAwayTask)
                handler.postDelayed(goAwayTask, ReconnectPolicy.goAwayDelay(secondsToMs(timeLeft)))
            }
            if (root.has("setupComplete") || root.has("setup_complete")) {
                ready = true
                everReady = true
                failures = 0
                quotaHits = 0
                listener.onReady()
                val queued = ArrayList(pending)
                pending.clear()
                for (chunk in queued) {
                    sendAudioNow(chunk)
                }
                return
            }
            val content = root.optJSONObject("serverContent")
                ?: root.optJSONObject("server_content") ?: return
            if (content.optBoolean("interrupted")) {
                listener.onInterrupted()
                return
            }
            val inputTranscription = content.optJSONObject("inputTranscription")
                ?: content.optJSONObject("input_transcription")
            inputTranscription?.optString("text")?.takeIf { it.isNotBlank() }?.let {
                listener.onSourceText(it)
            }
            val outputTranscription = content.optJSONObject("outputTranscription")
                ?: content.optJSONObject("output_transcription")
            outputTranscription?.optString("text")?.takeIf { it.isNotBlank() }?.let {
                listener.onDubText(it)
            }
            val turn = content.optJSONObject("modelTurn") ?: content.optJSONObject("model_turn")
            val parts = turn?.optJSONArray("parts")
            if (parts != null) {
                for (index in 0 until parts.length()) {
                    if (!isCurrent(webSocket, socketGeneration)) return
                    try {
                        val part = parts.optJSONObject(index) ?: continue
                        val inline = part.optJSONObject("inlineData")
                            ?: part.optJSONObject("inline_data") ?: continue
                        val data = inline.optString("data")
                        if (data.isNotEmpty()) {
                            var mime = inline.optString("mimeType")
                            if (mime.isEmpty()) mime = inline.optString("mime_type")
                            val bytes = Base64.decode(data, 0)
                            rotations = 0
                            lastGoodKey = apiKey
                            listener.onAudio(bytes, rateOf(mime))
                        }
                    } catch (e: Exception) {
                    }
                }
            }
            return
        }
        val message = error.optString("message")
        if (LiveProtocol.isQuota(error.optInt("code"), error.optString("status"), message)) {
            dropSocket()
            onQuotaHit(message, retryDelayOf(error, message))
        } else if (everReady) {
            listener.onError("err.api", message)
        } else {
            dropSocket()
            if (mode != LiveModelMode.TRANSLATE || triedBareTranslateSetup) {
                if (!rotateKey()) giveUp("err.setup", message)
            } else {
                Log.w(
                    TAG,
                    "Setup error on $model (fixedVoice=$fixedVoiceName): $message — retrying bare"
                )
                triedBareTranslateSetup = true
                openSocket()
            }
        }
    }

    private fun parseUsage(json: JSONObject): UsageSample {
        val prompt = json.optInt("promptTokenCount", json.optInt("prompt_token_count"))
        val response = max(
            json.optInt("responseTokenCount", json.optInt("response_token_count")),
            json.optInt("candidatesTokenCount", json.optInt("candidates_token_count"))
        )
        var total = json.optInt("totalTokenCount", json.optInt("total_token_count"))
        val thoughts = json.optInt("thoughtsTokenCount", json.optInt("thoughts_token_count"))
        val cached = json.optInt(
            "cachedContentTokenCount",
            json.optInt("cached_content_token_count")
        )
        val promptDetails = json.optJSONArray("promptTokensDetails")
            ?: json.optJSONArray("prompt_tokens_details")
        var responseDetails = json.optJSONArray("responseTokensDetails")
            ?: json.optJSONArray("response_tokens_details")
            ?: json.optJSONArray("candidatesTokensDetails")
            ?: json.optJSONArray("candidates_tokens_details")
        var audioIn = 0
        var textTokens = 0
        if (promptDetails != null) {
            for (i in 0 until promptDetails.length()) {
                val item = promptDetails.optJSONObject(i) ?: continue
                val count = item.optInt("tokenCount", item.optInt("token_count"))
                when (item.optString("modality").uppercase(Locale.ROOT)) {
                    "AUDIO" -> audioIn += count
                    "TEXT" -> textTokens += count
                }
            }
        }
        var audioOut = 0
        if (responseDetails != null) {
            for (i in 0 until responseDetails.length()) {
                val item = responseDetails.optJSONObject(i) ?: continue
                val count = item.optInt("tokenCount", item.optInt("token_count"))
                when (item.optString("modality").uppercase(Locale.ROOT)) {
                    "AUDIO" -> audioOut += count
                    "TEXT" -> textTokens += count
                }
            }
        }
        if (total <= 0) {
            total = prompt + response
        }
        return UsageSample(
            promptTokens = prompt,
            responseTokens = response,
            totalTokens = total,
            thoughtTokens = thoughts,
            cachedTokens = cached,
            audioInTokens = audioIn,
            audioOutTokens = audioOut,
            textTokens = textTokens
        )
    }

    private fun rateOf(mime: String): Int {
        val match = RATE_REGEX.find(mime) ?: return DEFAULT_OUTPUT_RATE
        val parsed = match.groupValues[1].toIntOrNull()
        return if (parsed != null && parsed > 0) parsed else DEFAULT_OUTPUT_RATE
    }

    private fun modelPath(): String = "models/$model"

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
                            LiveProtocol.interpreterInstruction(
                                targetLanguageName,
                                targetLanguageCode
                            )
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
                        JSONObject()
                            .put("silenceDurationMs", 500)
                            .put("prefixPaddingMs", 120)
                    )
            )
            setup.put(
                "contextWindowCompression",
                JSONObject().put("slidingWindow", JSONObject())
            )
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
                                    LiveProtocol.voiceGenderHintInstruction(
                                        targetLanguageName,
                                        targetLanguageCode
                                    )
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
        if (sourceTranscription) {
            setup.put("inputAudioTranscription", JSONObject())
        }
        if (dubTranscription) {
            setup.put("outputAudioTranscription", JSONObject())
        }
        val resumption = JSONObject()
        resumptionHandle?.let { resumption.put("handle", it) }
        setup.put("sessionResumption", resumption)
        sendJson(JSONObject().put("setup", setup))
    }

    private fun sendAudioNow(pcm: ByteArray) {
        val payload = JSONObject().put(
            "realtimeInput",
            JSONObject().put(
                "audio",
                JSONObject()
                    .put("data", Base64.encodeToString(pcm, Base64.NO_WRAP))
                    .put("mimeType", INPUT_MIME)
            )
        )
        sendJson(payload)
    }

    private fun sendJson(json: JSONObject) {
        socket?.send(json.toString())
    }

    private fun dropSocket() {
        val oldSocket = socket
        socket = null
        ready = false
        generation++
        handler.removeCallbacks(goAwayTask)
        try {
            oldSocket?.close(1000, "reconnect")
        } catch (e: Exception) {
        }
    }

    private fun reconnectNow() {
        if (closed || gaveUp) return
        handler.removeCallbacks(reconnectTask)
        handler.removeCallbacks(goAwayTask)
        val oldSocket = socket
        socket = null
        ready = false
        generation++
        try {
            oldSocket?.close(1000, "reconnect")
        } catch (e: Exception) {
        }
        openSocket()
    }

    private fun scheduleReconnect(delayMs: Long) {
        if (closed || gaveUp) return
        handler.removeCallbacks(reconnectTask)
        handler.postDelayed(reconnectTask, max(250L, delayMs))
    }

    private fun giveUp(code: String, detail: String?) {
        gaveUp = true
        handler.removeCallbacks(reconnectTask)
        handler.removeCallbacks(goAwayTask)
        pending.clear()
        listener.onError(code, detail)
    }

    private fun nextKey() {
        keyIndex = (keyIndex + 1) % apiKeys.size.coerceAtLeast(1)
        // A resumption handle and the auth fallback belong to the previous key.
        resumptionHandle = null
        everReady = false
        useHeaderAuth = true
        triedQueryFallback = false
        triedBareTranslateSetup = false
    }

    /** Switches to an untried key right away. False once every key has failed. */
    private fun rotateKey(): Boolean {
        if (rotations >= apiKeys.size - 1) return false
        rotations++
        handler.removeCallbacks(reconnectTask)
        handler.removeCallbacks(goAwayTask)
        nextKey()
        openSocket()
        return true
    }

    private fun onQuotaHit(message: String?, retryDelayMs: Long) {
        if (rotateKey()) return
        quotaHits++
        listener.onQuota(message, retryDelayMs)
        listener.onError("err.quota", message)
        val delay = ReconnectPolicy.quotaDelay(quotaHits, retryDelayMs)
        if (delay != null) {
            if (apiKeys.size > 1) {
                rotations = 0
                nextKey()
            }
            scheduleReconnect(delay)
        } else {
            gaveUp = true
            handler.removeCallbacks(reconnectTask)
        }
    }

    private fun retryDelayOf(error: JSONObject, message: String?): Long {
        val details = error.optJSONArray("details")
        if (details != null) {
            for (i in 0 until details.length()) {
                val item = details.optJSONObject(i) ?: continue
                var delayText = item.optString("retryDelay")
                if (delayText.isEmpty()) delayText = item.optString("retry_delay")
                val parsed = secondsToMs(delayText)
                if (parsed != null) return parsed
            }
        }
        val match = RETRY_REGEX.find(message.orEmpty()) ?: return 0L
        val seconds = match.groupValues[1].toDoubleOrNull() ?: return 0L
        return (seconds * 1000.0).toLong()
    }

    private fun secondsToMs(text: String?): Long? {
        val trimmed = text?.trim().orEmpty()
        val match = SECONDS_REGEX.matchEntire(trimmed) ?: return null
        val seconds = match.groupValues[1].toDoubleOrNull() ?: return null
        return (seconds * 1000.0).toLong()
    }

    companion object {
        @Volatile private var lastGoodKey: String = ""

        private const val TAG = "GeminiLiveClient"
        const val CLOSE_WAIT_MS = 1500L
        const val DEFAULT_OUTPUT_RATE = 24000
        const val INPUT_MIME = "audio/pcm;rate=16000"
        const val MAX_PENDING_CHUNKS = 24
        private val RATE_REGEX = Regex("rate=(\\d+)")
        private val RETRY_REGEX = Regex("retry in (\\d+(?:\\.\\d+)?)s")
        private val SECONDS_REGEX = Regex("^(\\d+(?:\\.\\d+)?)s$")
    }
}
