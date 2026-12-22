package com.qwaicode.dobleparsi.core

import android.content.Context
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class UsageDay(
    val day: String = "",
    val seconds: Long = 0L,
    val sessions: Int = 0,
    val inputTokens: Long = 0L,
    val outputTokens: Long = 0L,
    val thoughtsTokens: Long = 0L,
    val totalTokens: Long = 0L,
    val quotaHit: Boolean = false
)

data class UsageSample(
    val at: Long = 0L,
    val inputTokens: Long = 0L,
    val outputTokens: Long = 0L,
    val thoughtsTokens: Long = 0L,
    val totalTokens: Long = 0L,
    val quotaHit: Boolean = false,
    val message: String = ""
)

data class UsageSnapshot(
    val today: UsageDay = UsageDay(),
    val samples: List<UsageSample> = emptyList(),
    val resetInMs: Long = 0L,
    val quotaHit: Boolean = false
)

class UsageStore private constructor(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("aigolden_usage", Context.MODE_PRIVATE)

    private val dayFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    private fun todayKey(): String = dayFormat.format(Date())

    private fun loadDays(): MutableMap<String, JSONObject> {
        val raw = prefs.getString("days", null) ?: return mutableMapOf()
        return try {
            val obj = JSONObject(raw)
            val map = mutableMapOf<String, JSONObject>()
            obj.keys().forEach { key -> obj.optJSONObject(key)?.let { map[key] = it } }
            map
        } catch (e: Exception) {
            mutableMapOf()
        }
    }

    @Synchronized
    private fun saveDays(days: Map<String, JSONObject>) {
        val obj = JSONObject()
        days.forEach { (k, v) -> obj.put(k, v) }
        prefs.edit().putString("days", obj.toString()).apply()
    }

    @Synchronized
    fun addSeconds(seconds: Long) {
        if (seconds <= 0) return
        val days = loadDays()
        val key = todayKey()
        val day = days.getOrPut(key) { JSONObject() }
        day.put("seconds", day.optLong("seconds", 0L) + seconds)
        saveDays(days)
    }

    @Synchronized
    fun addSession() {
        val days = loadDays()
        val key = todayKey()
        val day = days.getOrPut(key) { JSONObject() }
        day.put("sessions", day.optInt("sessions", 0) + 1)
        saveDays(days)
    }

    @Synchronized
    fun addTokens(input: Long, output: Long, thoughts: Long, total: Long, quotaHit: Boolean = false) {
        val days = loadDays()
        val key = todayKey()
        val day = days.getOrPut(key) { JSONObject() }
        day.put("input", day.optLong("input", 0L) + input)
        day.put("output", day.optLong("output", 0L) + output)
        day.put("thoughts", day.optLong("thoughts", 0L) + thoughts)
        day.put("total", day.optLong("total", 0L) + total)
        if (quotaHit) day.put("quota", true)
        saveDays(days)
        val samples = loadSamples().toMutableList()
        samples.add(
            UsageSample(
                at = System.currentTimeMillis(),
                inputTokens = input,
                outputTokens = output,
                thoughtsTokens = thoughts,
                totalTokens = total,
                quotaHit = quotaHit
            )
        )
        while (samples.size > 100) samples.removeAt(0)
        saveSamples(samples)
    }

    private fun loadSamples(): List<UsageSample> {
        val raw = prefs.getString("samples", null) ?: return emptyList()
        return try {
            val arr = org.json.JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.optJSONObject(i) ?: JSONObject()
                UsageSample(
                    at = o.optLong("at", 0L),
                    inputTokens = o.optLong("input", 0L),
                    outputTokens = o.optLong("output", 0L),
                    thoughtsTokens = o.optLong("thoughts", 0L),
                    totalTokens = o.optLong("total", 0L),
                    quotaHit = o.optBoolean("quota", false),
                    message = o.optString("message", "")
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun saveSamples(samples: List<UsageSample>) {
        val arr = org.json.JSONArray()
        samples.forEach { s ->
            arr.put(
                JSONObject()
                    .put("at", s.at)
                    .put("input", s.inputTokens)
                    .put("output", s.outputTokens)
                    .put("thoughts", s.thoughtsTokens)
                    .put("total", s.totalTokens)
                    .put("quota", s.quotaHit)
                    .put("message", s.message)
            )
        }
        prefs.edit().putString("samples", arr.toString()).apply()
    }

    fun snapshot(): UsageSnapshot {
        val days = loadDays()
        val key = todayKey()
        val o = days[key] ?: JSONObject()
        val today = UsageDay(
            day = key,
            seconds = o.optLong("seconds", 0L),
            sessions = o.optInt("sessions", 0),
            inputTokens = o.optLong("input", 0L),
            outputTokens = o.optLong("output", 0L),
            thoughtsTokens = o.optLong("thoughts", 0L),
            totalTokens = o.optLong("total", 0L),
            quotaHit = o.optBoolean("quota", false)
        )
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        cal.add(Calendar.DAY_OF_MONTH, 1)
        val resetIn = (cal.timeInMillis - System.currentTimeMillis()).coerceAtLeast(0L)
        return UsageSnapshot(today = today, samples = loadSamples(), resetInMs = resetIn, quotaHit = today.quotaHit)
    }

    companion object {
        @Volatile private var instance: UsageStore? = null
        fun get(context: Context): UsageStore =
            instance ?: synchronized(this) {
                instance ?: UsageStore(context.applicationContext).also { instance = it }
            }
    }
}
