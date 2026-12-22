package com.qwaicode.dobleparsi.net

import com.qwaicode.dobleparsi.core.LiveModels
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

object ApiCheck {
    enum class Kind { OK, BAD_KEY, QUOTA, REGION_BLOCKED, MODEL_MISSING, NO_FREE_TIER, OFFLINE, UNKNOWN }

    data class Result(val kind: Kind, val message: String = "")

    fun probeLive(
        apiKey: String,
        model: String,
        targetLanguageCode: String,
        targetLanguageName: String,
        timeoutSeconds: Long = 15
    ): Result {
        if (apiKey.isBlank()) return Result(Kind.BAD_KEY, "missing key")
        val latch = CountDownLatch(1)
        val resultRef = AtomicReference(Result(Kind.OFFLINE, "timeout"))
        val client = GeminiLiveClient(
            apiKey = apiKey,
            model = LiveModels.resolve(model),
            targetLanguageCode = targetLanguageCode,
            targetLanguageName = targetLanguageName,
            echoTargetLanguage = false,
            fixedVoiceName = null,
            sourceTranscription = false,
            dubTranscription = false,
            manualReconnect = true
        )
        client.listener = object : GeminiLiveClient.Listener {
            override fun onSetupComplete() {
                resultRef.set(Result(Kind.OK))
                latch.countDown()
            }
            override fun onAudio(pcm: ByteArray, sampleRate: Int) { }
            override fun onInputTranscript(text: String, finished: Boolean) { }
            override fun onOutputTranscript(text: String, finished: Boolean) { }
            override fun onTurnComplete() { }
            override fun onInterrupted() { }
            override fun onUsage(inputTokens: Long, outputTokens: Long, thoughtsTokens: Long, totalTokens: Long) { }
            override fun onError(code: Int, status: String?, message: String?) {
                resultRef.set(Result(mapKind(code, status, message), message.orEmpty()))
                latch.countDown()
            }
            override fun onClosed(code: Int, reason: String) {
                if (resultRef.get().kind == Kind.OFFLINE) {
                    resultRef.set(Result(mapKind(code, null, reason), reason))
                }
                latch.countDown()
            }
        }
        try {
            client.connect()
            latch.await(timeoutSeconds, TimeUnit.SECONDS)
        } catch (e: Exception) {
            resultRef.set(Result(Kind.OFFLINE, e.message.orEmpty()))
        } finally {
            try { client.close() } catch (e: Exception) { }
        }
        return resultRef.get()
    }

    fun mapKind(code: Int, status: String?, message: String?): Kind {
        val text = (status.orEmpty() + " " + message.orEmpty()).lowercase()
        return when {
            text.contains("api key") && (text.contains("invalid") || text.contains("valid")) -> Kind.BAD_KEY
            code == 401 || code == 1008 -> Kind.BAD_KEY
            LiveProtocol.isQuota(code, status, message) -> Kind.QUOTA
            text.contains("free tier") || text.contains("billing") -> Kind.NO_FREE_TIER
            text.contains("not supported") && (text.contains("location") || text.contains("region") || text.contains("country")) ->
                Kind.REGION_BLOCKED
            code == 1007 || text.contains("not found") || text.contains("not supported") -> Kind.MODEL_MISSING
            code == 0 && text.isBlank() -> Kind.OFFLINE
            code == 0 -> Kind.OFFLINE
            else -> Kind.UNKNOWN
        }
    }
}
