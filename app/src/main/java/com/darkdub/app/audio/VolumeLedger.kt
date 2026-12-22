package com.darkdub.app.audio

import android.content.Context
import android.media.AudioManager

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
    private const val PREFS = "volume_ledger"
    private const val KEY_PENDING = "pending"

    @Synchronized
    fun load(context: Context): MutableMap<String, VolumeLedgerEntry> {
        val out = mutableMapOf<String, VolumeLedgerEntry>()
        val raw = try {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_PENDING, null)
        } catch (e: Exception) {
            null
        } ?: return out
        for (part in raw.split(";")) {
            if (part.isBlank()) continue
            val kv = part.split(":", limit = 2)
            if (kv.size != 2) continue
            val nums = kv[1].split(",").mapNotNull { it.toIntOrNull() }
            if (nums.size < 3) continue
            out[kv[0]] = VolumeLedgerEntry(nums[0], nums[1], nums[2])
        }
        return out
    }

    @Synchronized
    fun save(context: Context, entries: Map<String, VolumeLedgerEntry>) {
        try {
            val kept = entries.entries.filter { (_, entry) ->
                !(entry.music < 0 && entry.alarm < 0 && entry.voice < 0)
            }
            val raw = kept.joinToString(";") { (key, e) ->
                "$key:${e.music},${e.alarm},${e.voice}"
            }
            val editor = context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            if (raw.isNotEmpty()) {
                editor.putString(KEY_PENDING, raw)
            } else {
                editor.remove(KEY_PENDING)
            }
            editor.apply()
        } catch (e: Exception) {
            // Persistence is best-effort.
        }
    }

    @Synchronized
    fun restorePending(context: Context, sessionRunning: Boolean) {
        if (sessionRunning) return
        val entries = HashMap(load(context))
        if (entries.isEmpty()) return
        val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val key = AudioRoute.key(AudioRoute.personalOutput(manager))
        val entry = entries.remove(key) ?: return
        setStreamVolume(manager, AudioManager.STREAM_MUSIC, entry.music)
        setStreamVolume(manager, AudioManager.STREAM_ALARM, entry.alarm)
        setStreamVolume(manager, AudioManager.STREAM_VOICE_CALL, entry.voice)
        save(context, entries)
    }

    private fun setStreamVolume(manager: AudioManager, stream: Int, value: Int) {
        if (value < 0) return
        try {
            manager.setStreamVolume(stream, value, 0)
        } catch (e: Exception) {
        }
    }
}
