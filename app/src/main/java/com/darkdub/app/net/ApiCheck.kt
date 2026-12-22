package com.darkdub.app.net

import com.darkdub.app.core.LiveModels
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import okio.ByteString
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

object ApiCheck {
    enum class Kind { OK, BAD_KEY, QUOTA, REGION_BLOCKED, MODEL_MISSING, NO_FREE_TIER, OFFLINE, UNKNOWN }

    data class Result(
        val kind: Kind,
        val model: String = "",
        val elapsedMs: Long = 0L,
        val retryAfterSec: Long = 0L,
        val detail: String = ""
    )

    private const val WS_URL =
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
    private const val PROBE_TIMEOUT_SEC = 25L

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    fun check(
        apiKey: String,
        model: String = LiveModels.DEFAULT_MODEL,
        targetLanguageCode: String = "fa"
    ): Result {
        val key = apiKey.trim()
        if (key.isEmpty()) return Result(Kind.BAD_KEY, detail = "missing key")
        val resolved = LiveModels.resolve(model)
        val lang = targetLanguageCode.trim().ifEmpty { "fa" }
        var result = probeLive(key, resolved, lang, useHeaderKey = true)
        if (result.kind == Kind.BAD_KEY) {
            val d = result.detail.lowercase(Locale.ROOT)
            if (d.isBlank() || d == "unauthorized" || d == "forbidden") {
                result = probeLive(key, resolved, lang, useHeaderKey = false)
            }
        }
        if (result.kind == Kind.OFFLINE) {
            try { Thread.sleep(1500) } catch (e: Exception) { }
            val second = probeLive(key, resolved, lang, useHeaderKey = true)
            if (second.kind != Kind.OFFLINE) result = second
        }
        if (result.kind == Kind.QUOTA && result.retryAfterSec in 1..20) {
            try { Thread.sleep(result.retryAfterSec * 1000L) } catch (e: Exception) { }
            val second = probeLive(key, resolved, lang, useHeaderKey = true)
            if (second.kind != Kind.QUOTA) result = second
        }
        return result
    }

    private fun probeLive(apiKey: String, model: String, lang: String, useHeaderKey: Boolean): Result {
        val started = System.currentTimeMillis()
        val request = if (useHeaderKey) {
            Request.Builder().url(WS_URL).header("x-goog-api-key", apiKey).build()
        } else {
            Request.Builder().url("$WS_URL?key=$apiKey").build()
        }
        val latch = CountDownLatch(1)
        val outcome = AtomicReference<Result?>(null)
        val payload = buildSetupPayload(model, lang)
        fun elapsed() = System.currentTimeMillis() - started
        fun finish(result: Result, socket: WebSocket?) {
            if (outcome.compareAndSet(null, result)) {
                try { socket?.close(1000, "") } catch (e: Exception) { }
                latch.countDown()
            }
        }
        val socket = http.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (outcome.get() == null && !webSocket.send(payload)) {
                    finish(Result(Kind.OFFLINE, model, elapsed()), webSocket)
                }
            }
            override fun onMessage(webSocket: WebSocket, text: String) { handle(text, webSocket) }
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) { handle(bytes.utf8(), webSocket) }
            private fun handle(text: String, ws: WebSocket) {
                if (outcome.get() != null) return
                val root = try { JSONObject(text) } catch (e: Exception) { return }
                if (root.has("setupComplete") || root.has("setup_complete")) {
                    finish(Result(Kind.OK, model, elapsed()), ws)
                    return
                }
                root.optJSONObject("error")?.let { err ->
                    finish(
                        classify(err.optInt("code"), 0, err.optString("status"), err.optString("message"), model, elapsed()),
                        ws
                    )
                }
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                try { webSocket.close(1000, "") } catch (e: Exception) { }
                finish(classify(0, code, null, reason, model, elapsed()), webSocket)
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                finish(classify(0, code, null, reason, model, elapsed()), webSocket)
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val httpCode = response?.code ?: 0
                var status: String? = null
                var detail = ""
                val body = response?.let { try { it.body?.string() } catch (e: Exception) { null } }
                if (!body.isNullOrBlank()) {
                    val err = try { JSONObject(body).optJSONObject("error") } catch (e: Exception) { null }
                    if (err != null) {
                        status = err.optString("status").ifEmpty { null }
                        detail = err.optString("message")
                    }
                }
                if (detail.isBlank()) {
                    detail = response?.message?.takeIf { it.isNotBlank() } ?: t.message.orEmpty()
                }
                var result = classify(httpCode, 0, status, detail, model, elapsed())
                if (httpCode == 0 && result.kind == Kind.UNKNOWN) {
                    result = result.copy(kind = Kind.OFFLINE)
                }
                finish(result, webSocket)
            }
        })
        try {
            if (!latch.await(PROBE_TIMEOUT_SEC, TimeUnit.SECONDS)) {
                finish(Result(Kind.OFFLINE, model, elapsed(), detail = "timeout"), socket)
            }
        } catch (e: Exception) {
            finish(Result(Kind.OFFLINE, model, elapsed(), detail = e.message.orEmpty()), socket)
        }
        return outcome.get() ?: Result(Kind.OFFLINE, model, elapsed(), detail = "timeout")
    }

    private fun buildSetupPayload(model: String, lang: String): String {
        val generationConfig = JSONObject().put(
            "responseModalities",
            org.json.JSONArray().put("AUDIO")
        )
        if (LiveModels.isTranslate(model)) {
            generationConfig.put(
                "translationConfig",
                JSONObject().put("targetLanguageCode", lang).put("echoTargetLanguage", true)
            )
        }
        return JSONObject()
            .put(
                "setup",
                JSONObject()
                    .put("model", "models/$model")
                    .put("generationConfig", generationConfig)
            )
            .toString()
    }

    fun classify(httpCode: Int, closeCode: Int, status: String?, message: String?, model: String, elapsedMs: Long): Result {
        val detail = trimDetail(message.orEmpty())
        val text = (status.orEmpty() + " " + message.orEmpty()).lowercase(Locale.ROOT)
        val kind = when {
            text.contains("free tier is not available") || text.contains("set up billing") ||
                text.contains("enable billing") -> Kind.NO_FREE_TIER
            text.contains("location is not supported") || text.contains("not available in your country") ||
                text.contains("user location") -> Kind.REGION_BLOCKED
            LiveProtocol.isQuota(httpCode, status, message) -> Kind.QUOTA
            httpCode == 404 || text.contains("not found") || text.contains("does not exist") ||
                (text.contains("not supported") && !text.contains("location") &&
                    !text.contains("region") && !text.contains("country")) -> Kind.MODEL_MISSING
            httpCode == 401 || httpCode == 403 || text.contains("api key") || text.contains("api_key") ||
                text.contains("permission denied") || text.contains("unauthenticated") -> Kind.BAD_KEY
            closeCode == 1007 || closeCode == 1008 ->
                if (text.contains("key") || text.contains("auth") || text.contains("permission")) {
                    Kind.BAD_KEY
                } else {
                    Kind.UNKNOWN
                }
            closeCode == 1006 -> Kind.OFFLINE
            httpCode == 0 && closeCode == 0 && detail.isBlank() -> Kind.OFFLINE
            else -> Kind.UNKNOWN
        }
        return Result(kind, model, elapsedMs, retrySeconds(message.orEmpty()), detail)
    }

    fun mapKind(code: Int, status: String?, message: String?): Kind =
        if (code >= 1000) classify(0, code, status, message, "", 0).kind
        else classify(code, 0, status, message, "", 0).kind

    private fun retrySeconds(message: String): Long {
        val match = Regex("retry in ([0-9.]+)s").find(message) ?: return 0
        val value = match.groupValues[1].toDoubleOrNull() ?: return 0
        return kotlin.math.ceil(value).toLong()
    }

    private fun trimDetail(raw: String): String {
        val collapsed = raw.replace(Regex("\\s+"), " ").trim()
        return if (collapsed.length > 180) collapsed.take(180) + "…" else collapsed
    }
}
