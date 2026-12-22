package com.qwaicode.dobleparsi.media

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper

object MediaTitle {
    private val friendlyPackages: List<Pair<String, String>> = listOf(
        "com.google.android.youtube" to "YouTube",
        "com.netflix.mediaclient" to "Netflix",
        "com.amazon.avod" to "Prime Video",
        "primevideo" to "Prime Video",
        "com.hulu" to "Hulu",
        "com.disney" to "Disney+",
        "com.apple.android.music" to "Apple TV",
        "appletv" to "Apple TV",
        "aparat" to "آپارات",
        "filimo" to "فیلیمو",
        "namava" to "نماوا",
        "telewebion" to "تلوبیون",
        "teleweb" to "تلوبیون",
        "rumble" to "Rumble",
        "rutube" to "RuTube",
        "cnn" to "CNN",
        "euronews" to "Euronews",
        "instagram" to "Instagram",
        "linkedin" to "LinkedIn",
        "firefox" to "Firefox"
    )

    fun friendlyName(packageName: String?): String? {
        if (packageName.isNullOrBlank()) return null
        val lower = packageName.lowercase()
        friendlyPackages.firstOrNull { lower.contains(it.first.lowercase()) }?.let { return it.second }
        return null
    }

    fun slug(title: String?): String {
        val base = title?.trim().orEmpty()
        if (base.isEmpty()) return ""
        return base.lowercase().replace(Regex("[^a-z0-9\\u0600-\\u06FF]+"), "_").trim('_')
    }
}

class MediaTitleWatcher(context: Context) {
    private val appContext = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    @Volatile private var running = false
    @Volatile var currentTitle: String? = null
        private set
    var onTitleChanged: ((String?) -> Unit)? = null

    private val poll = object : Runnable {
        override fun run() {
            if (!running) return
            val title = detectTitle()
            if (title != currentTitle) {
                currentTitle = title
                onTitleChanged?.invoke(title)
            }
            handler.postDelayed(this, 2000L)
        }
    }

    fun start() {
        if (running) return
        running = true
        handler.post(poll)
    }

    fun stop() {
        running = false
        handler.removeCallbacks(poll)
    }

    fun detectTitle(): String? {
        sessionTitle()?.let { if (it.isNotBlank()) return it }
        foregroundPackage()?.let { pkg ->
            MediaTitle.friendlyName(pkg)?.let { return it }
            labelForPackage(pkg)?.let { return it }
        }
        return currentTitle
    }

    private fun sessionTitle(): String? {
        return try {
            val manager = appContext.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
            val sessions = manager.getActiveSessions(null)
            for (session in sessions) {
                val state = session.playbackState
                val metadata = session.metadata ?: continue
                val title = metadata.getString(android.media.MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
                    ?: metadata.getString(android.media.MediaMetadata.METADATA_KEY_TITLE)
                    ?: continue
                if (state?.state == PlaybackState.STATE_PLAYING || title.isNotBlank()) {
                    val artist = metadata.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST)
                    return if (!artist.isNullOrBlank()) "$title • $artist" else title
                }
            }
            null
        } catch (e: Exception) {
            null
        }
    }

    private fun foregroundPackage(): String? {
        return try {
            val manager = appContext.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val now = System.currentTimeMillis()
            val events = manager.queryEvents(now - 10000L, now)
            val event = UsageEvents.Event()
            var foreground: String? = null
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                if (event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND ||
                    event.eventType == UsageEvents.Event.ACTIVITY_RESUMED
                ) {
                    foreground = event.packageName
                }
            }
            if (foreground == appContext.packageName) null else foreground
        } catch (e: Exception) {
            null
        }
    }

    private fun labelForPackage(packageName: String): String? {
        return try {
            val pm = appContext.packageManager
            val info = pm.getApplicationInfo(packageName, 0)
            pm.getApplicationLabel(info).toString().ifBlank { null }
        } catch (e: Exception) {
            null
        }
    }
}
