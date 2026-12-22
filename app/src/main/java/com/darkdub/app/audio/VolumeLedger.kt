package com.darkdub.app.audio

import android.content.Context

/** Why applying a stream volume failed (mirrors the original app's VolumeProblem). */
enum class VolumeProblem {
    NOT_ALLOWED,
    NOT_APPLIED,
    FIXED_VOLUME
}

/** Saved stream volumes for one output route; -1 means "unknown". */
class VolumeLedgerEntry(
    var music: Int = -1,
    var alarm: Int = -1,
    var voice: Int = -1
)

/**
 * Persists the saved per-route stream volumes so the original
 * (pre-override) volumes can be restored even across process death.
 */
object VolumeLedger {
    private const val PREFS = "darkdub_volume_ledger"
    private const val KEY_ENTRIES = "entries"

    fun load(context: Context): MutableMap<String, VolumeLedgerEntry> {
        val out = mutableMapOf<String, VolumeLedgerEntry>()
        val raw = try {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_ENTRIES, null)
        } catch (e: Exception) {
            null
        } ?: return out
        for (part in raw.split(";")) {
            if (part.isBlank()) continue
            val kv = part.split("=", limit = 2)
            if (kv.size != 2) continue
            val nums = kv[1].split(",").mapNotNull { it.toIntOrNull() }
            if (nums.size < 3) continue
            out[kv[0]] = VolumeLedgerEntry(nums[0], nums[1], nums[2])
        }
        return out
    }

    fun save(context: Context, entries: Map<String, VolumeLedgerEntry>) {
        try {
            val raw = entries.entries.joinToString(";") { (key, e) ->
                "$key=${e.music},${e.alarm},${e.voice}"
            }
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_ENTRIES, raw).apply()
        } catch (e: Exception) {
            // Persistence is best-effort.
        }
    }
}
