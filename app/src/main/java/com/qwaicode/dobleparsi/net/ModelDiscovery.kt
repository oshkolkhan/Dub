package com.qwaicode.dobleparsi.net

import com.qwaicode.dobleparsi.core.LiveModels
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

object ModelDiscovery {
    enum class Kind { OK, BAD_KEY, QUOTA, REGION_BLOCKED, MODEL_MISSING, NO_FREE_TIER, OFFLINE, UNKNOWN }

    data class RemoteModel(val id: String, val displayName: String)

    data class Result(
        val kind: Kind,
        val models: List<RemoteModel> = emptyList(),
        val message: String = ""
    )

    fun classify(code: Int, body: String?): Kind {
        val text = body?.lowercase() ?: ""
        return when {
            code == 401 || text.contains("api key not valid") || text.contains("api_key_invalid") ||
                text.contains("invalid api key") -> Kind.BAD_KEY
            code == 429 || text.contains("resource_exhausted") || text.contains("quota") ||
                text.contains("rate limit") -> Kind.QUOTA
            text.contains("free tier") || text.contains("billing") -> Kind.NO_FREE_TIER
            text.contains("not supported") && (text.contains("location") || text.contains("region") || text.contains("country")) ->
                Kind.REGION_BLOCKED
            text.contains("failed_precondition") && text.contains("location") -> Kind.REGION_BLOCKED
            code == 400 && (text.contains("not found") || text.contains("not supported")) -> Kind.MODEL_MISSING
            code == 403 -> Kind.BAD_KEY
            code in 200..299 -> Kind.OK
            else -> Kind.UNKNOWN
        }
    }

    fun fetch(apiKey: String): Result {
        if (apiKey.isBlank()) return Result(Kind.BAD_KEY, message = "missing key")
        val client = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
        val models = mutableListOf<RemoteModel>()
        var pageToken: String? = null
        var firstCode = 0
        var firstBody: String? = null
        try {
            do {
                val url = StringBuilder()
                    .append("https://generativelanguage.googleapis.com/v1beta/models?pageSize=1000")
                if (!pageToken.isNullOrEmpty()) url.append("&pageToken=").append(pageToken)
                val request = Request.Builder()
                    .url(url.toString())
                    .header("x-goog-api-key", apiKey)
                    .get()
                    .build()
                client.newCall(request).execute().use { response ->
                    val body = response.body?.string()
                    if (firstCode == 0) {
                        firstCode = response.code
                        firstBody = body
                    }
                    if (!response.isSuccessful) {
                        return Result(classify(response.code, body), message = body?.take(500).orEmpty())
                    }
                    val root = JSONObject(body ?: "{}")
                    val arr = root.optJSONArray("models")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val item = arr.optJSONObject(i) ?: continue
                            val name = item.optString("name", "")
                            val id = LiveModels.normalize(name) ?: continue
                            val methods = mutableListOf<String>()
                            item.optJSONArray("supportedGenerationMethods")?.let { m ->
                                for (j in 0 until m.length()) methods.add(m.optString(j))
                            }
                            if (!LiveModels.isLiveCandidate(id, methods)) continue
                            models.add(RemoteModel(id, item.optString("displayName", id)))
                        }
                    }
                    pageToken = root.optString("nextPageToken", "").ifEmpty { null }
                }
            } while (!pageToken.isNullOrEmpty())
        } catch (e: Exception) {
            return Result(Kind.OFFLINE, message = e.message.orEmpty())
        }
        val kind = if (firstCode in 200..299) Kind.OK else classify(firstCode, firstBody)
        val sorted = models.distinctBy { it.id }.sortedByDescending { LiveModels.version(it.id) }
        return Result(kind, sorted, firstBody?.take(500).orEmpty())
    }
}
