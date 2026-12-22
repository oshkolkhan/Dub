package com.darkdub.app.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

data class UsageSample(
    val promptTokens: Int = 0,
    val responseTokens: Int = 0,
    val totalTokens: Int = 0,
    val thoughtTokens: Int = 0,
    val cachedTokens: Int = 0,
    val audioInTokens: Int = 0,
    val audioOutTokens: Int = 0,
    val textTokens: Int = 0
) {
    fun isEmpty(): Boolean =
        promptTokens == 0 && responseTokens == 0 && totalTokens == 0 && thoughtTokens == 0 &&
            audioInTokens == 0 && audioOutTokens == 0 && textTokens == 0
}

data class QuotaState(
    val hit: Boolean = false,
    val message: String? = null,
    val retryAtMs: Long = 0L,
    val at: Long = 0L
)

data class UsageDay(
    val day: String = "",
    val input: Long = 0L,
    val output: Long = 0L,
    val total: Long = 0L,
    val thoughts: Long = 0L,
    val cached: Long = 0L,
    val audioIn: Long = 0L,
    val audioOut: Long = 0L,
    val text: Long = 0L,
    val peakContext: Int = 0,
    val updates: Int = 0,
    val sessions: Int = 0,
    val lastAt: Long = 0L,
    val byModel: Map<String, Long> = emptyMap()
)

data class UsageSnapshot(
    val today: UsageDay = UsageDay(),
    val history: List<UsageDay> = emptyList(),
    val quota: QuotaState = QuotaState(),
    val resetAtMs: Long = 0L
)

class UsageStore private constructor(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("darkdub_usage", Context.MODE_PRIVATE)
    private val days = LinkedHashMap<String, UsageDay>()
    private var quota: QuotaState = QuotaState()
    private val _state = MutableStateFlow(UsageSnapshot())
    val state: StateFlow<UsageSnapshot> = _state.asStateFlow()
    val value: UsageSnapshot get() = _state.value

    init {
        load()
        publish()
    }

    private fun load() {
        try {
            val rawDays = prefs.getString("days", null)
            if (rawDays != null) {
                val arr = JSONArray(rawDays)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val dayKey = obj.optString("day")
                    if (dayKey.isEmpty()) continue
                    val byModel = LinkedHashMap<String, Long>()
                    obj.optJSONObject("byModel")?.let { modelObj ->
                        val keys = modelObj.keys()
                        while (keys.hasNext()) {
                            val model = keys.next()
                            byModel[model] = modelObj.optLong(model)
                        }
                    }
                    days[dayKey] = UsageDay(
                        day = dayKey,
                        input = obj.optLong("input"),
                        output = obj.optLong("output"),
                        total = obj.optLong("total"),
                        thoughts = obj.optLong("thoughts"),
                        cached = obj.optLong("cached"),
                        audioIn = obj.optLong("audioIn"),
                        audioOut = obj.optLong("audioOut"),
                        text = obj.optLong("text"),
                        peakContext = obj.optInt("peakContext"),
                        updates = obj.optInt("updates"),
                        sessions = obj.optInt("sessions"),
                        lastAt = obj.optLong("lastAt"),
                        byModel = byModel
                    )
                }
            }
        } catch (e: Exception) {
        }
        try {
            val rawQuota = prefs.getString("quota", null) ?: return
            val obj = JSONObject(rawQuota)
            val message = obj.optString("message").takeIf { it.isNotEmpty() }
            quota = QuotaState(
                hit = obj.optBoolean("hit"),
                message = message,
                retryAtMs = obj.optLong("retryAtMs"),
                at = obj.optLong("at")
            )
        } catch (e: Exception) {
        }
    }

    private fun publish() {
        val key = Companion.dayKey()
        val today = days[key] ?: UsageDay(day = key)
        val history = days.values.sortedByDescending { it.day }
        _state.value = UsageSnapshot(
            today = today,
            history = history,
            quota = quota,
            resetAtMs = Companion.nextResetMs()
        )
    }

    private fun save() {
        try {
            val arr = JSONArray()
            for (day in days.values.sortedBy { it.day }) {
                val byModel = JSONObject()
                for ((model, total) in day.byModel) {
                    byModel.put(model, total)
                }
                arr.put(
                    JSONObject()
                        .put("day", day.day)
                        .put("input", day.input)
                        .put("output", day.output)
                        .put("total", day.total)
                        .put("thoughts", day.thoughts)
                        .put("cached", day.cached)
                        .put("audioIn", day.audioIn)
                        .put("audioOut", day.audioOut)
                        .put("text", day.text)
                        .put("peakContext", day.peakContext)
                        .put("updates", day.updates)
                        .put("sessions", day.sessions)
                        .put("lastAt", day.lastAt)
                        .put("byModel", byModel)
                )
            }
            val quotaObj = JSONObject()
                .put("hit", quota.hit)
                .put("message", quota.message ?: "")
                .put("retryAtMs", quota.retryAtMs)
                .put("at", quota.at)
            prefs.edit()
                .putString("days", arr.toString())
                .putString("quota", quotaObj.toString())
                .apply()
        } catch (e: Exception) {
        }
    }

    private fun trim() {
        if (days.size > 14) {
            val keep = days.keys.sorted().takeLast(14).toSet()
            val removeKeys = days.keys.filter { it !in keep }
            for (key in removeKeys) {
                days.remove(key)
            }
        }
    }

    @Synchronized
    fun record(sample: UsageSample, model: String = "") {
        if (sample.isEmpty()) return
        val key = Companion.dayKey()
        val current = days[key] ?: UsageDay(day = key)
        val effectiveTotal = if (sample.totalTokens > 0) {
            sample.totalTokens.toLong()
        } else {
            (sample.promptTokens + sample.responseTokens).toLong()
        }
        val normalizedModel = LiveModels.normalize(model)
        val byModel = if (normalizedModel == null || effectiveTotal <= 0L) {
            current.byModel
        } else {
            val copy = LinkedHashMap(current.byModel)
            copy[normalizedModel] = (copy[normalizedModel] ?: 0L) + effectiveTotal
            copy
        }
        days[key] = current.copy(
            input = current.input + sample.promptTokens,
            output = current.output + sample.responseTokens,
            total = current.total + effectiveTotal,
            thoughts = current.thoughts + sample.thoughtTokens,
            cached = current.cached + sample.cachedTokens,
            audioIn = current.audioIn + sample.audioInTokens,
            audioOut = current.audioOut + sample.audioOutTokens,
            text = current.text + sample.textTokens,
            peakContext = maxOf(current.peakContext, sample.promptTokens),
            updates = current.updates + 1,
            lastAt = System.currentTimeMillis(),
            byModel = byModel
        )
        trim()
        save()
        publish()
    }

    @Synchronized
    fun startSession() {
        val key = Companion.dayKey()
        val current = days[key] ?: UsageDay(day = key)
        days[key] = current.copy(
            sessions = current.sessions + 1,
            lastAt = System.currentTimeMillis()
        )
        if (quota.hit) {
            val now = System.currentTimeMillis()
            if (quota.retryAtMs in 1..now) {
                quota = QuotaState()
            }
        }
        trim()
        save()
        publish()
    }

    @Synchronized
    fun noteQuota(message: String?, retryDelayMs: Long) {
        val now = System.currentTimeMillis()
        quota = QuotaState(
            hit = true,
            message = message?.take(400),
            retryAtMs = if (retryDelayMs > 0) now + retryDelayMs else 0L,
            at = now
        )
        save()
        publish()
    }

    @Synchronized
    fun clearQuota() {
        if (!quota.hit) return
        quota = QuotaState()
        save()
        publish()
    }

    @Synchronized
    fun clearAll() {
        days.clear()
        quota = QuotaState()
        save()
        publish()
    }

    fun remaining(limit: Int): Long? =
        if (limit > 0) maxOf(0L, limit.toLong() - value.today.total) else null

    fun usedFraction(limit: Int): Float? =
        if (limit > 0) (value.today.total.toFloat() / limit.toFloat()).coerceIn(0f, 1f) else null

    companion object {
        private val PACIFIC: ZoneId = try {
            ZoneId.of("America/Los_Angeles")
        } catch (e: Exception) {
            ZoneOffset.ofHours(-8)
        }

        fun dayKey(millis: Long = System.currentTimeMillis()): String =
            Instant.ofEpochMilli(millis).atZone(PACIFIC).toLocalDate().toString()

        fun nextResetMs(millis: Long = System.currentTimeMillis()): Long =
            Instant.ofEpochMilli(millis).atZone(PACIFIC).toLocalDate().plusDays(1)
                .atStartOfDay(PACIFIC).toInstant().toEpochMilli()

        @Volatile private var instance: UsageStore? = null

        fun get(context: Context): UsageStore =
            instance ?: synchronized(this) {
                instance ?: UsageStore(context.applicationContext).also { instance = it }
            }
    }
}
