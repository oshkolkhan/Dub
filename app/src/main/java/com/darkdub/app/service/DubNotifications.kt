package com.darkdub.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.darkdub.app.MainActivity
import com.darkdub.app.R
import com.darkdub.app.core.Loc
import com.darkdub.app.core.SettingsStore

class DubNotifications(private val service: Service) {

    private fun openIntent(): PendingIntent =
        PendingIntent.getActivity(
            service,
            0,
            Intent(service, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    fun createChannels(uiLang: String) {
        val res = Loc.resources(service, uiLang)
        val manager = service.getSystemService(NotificationManager::class.java) ?: return
        val live = NotificationChannel(
            CHANNEL_ID,
            res.getString(R.string.notification_channel),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            setShowBadge(false)
            enableVibration(false)
        }
        val saved = NotificationChannel(
            CHANNEL_ID_SAVED,
            res.getString(R.string.notification_channel_saved),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            setShowBadge(false)
            enableVibration(false)
        }
        manager.createNotificationChannel(live)
        manager.createNotificationChannel(saved)
    }

    private fun buildNotification(uiLang: String, sessionName: String): Notification {
        val res = Loc.resources(service, uiLang)
        val stopIntent = PendingIntent.getService(
            service,
            1,
            Intent(service, DubService::class.java).setAction("${service.packageName}.STOP"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val phase = SessionState.value.phase
        val finishing = phase == Phase.FINISHING
        val saveAudio = SettingsStore.get(service).value.saveAudio
        val title = when {
            !finishing -> res.getString(R.string.notification_title)
            saveAudio -> res.getString(R.string.notification_saving)
            else -> res.getString(R.string.notification_finishing_nosave)
        }
        val text = when (phase) {
            Phase.CONNECTING -> res.getString(R.string.status_connecting)
            Phase.FINISHING -> {
                if (sessionName.isBlank()) {
                    res.getString(
                        if (saveAudio) R.string.status_finishing else R.string.status_finishing_nosave
                    )
                } else {
                    sessionName
                }
            }
            else -> {
                if (sessionName.isBlank()) res.getString(R.string.status_live) else sessionName
            }
        }
        return NotificationCompat.Builder(service, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setContentIntent(openIntent())
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .apply {
                if (!finishing) {
                    addAction(
                        R.drawable.ic_stop,
                        res.getString(R.string.notification_stop),
                        stopIntent
                    )
                } else {
                    setProgress(0, 0, true)
                }
            }
            .build()
    }

    fun goForeground(uiLang: String, sessionName: String, micOnly: Boolean = false) {
        val notification = buildNotification(uiLang, sessionName)
        if (!micOnly || Build.VERSION.SDK_INT < 30) {
            if (micOnly) {
                service.startForeground(NOTIFICATION_ID, notification)
            } else {
                service.startForeground(NOTIFICATION_ID, notification, 32)
            }
        } else {
            service.startForeground(NOTIFICATION_ID, notification, 128)
        }
    }

    fun update(uiLang: String, sessionName: String) {
        val manager = service.getSystemService(NotificationManager::class.java) ?: return
        try {
            manager.notify(NOTIFICATION_ID, buildNotification(uiLang, sessionName))
        } catch (e: Exception) {
        }
    }

    fun publishSaved(uiLang: String, files: List<String>) {
        val res = Loc.resources(service, uiLang)
        val manager = service.getSystemService(NotificationManager::class.java) ?: return
        val body = if (files.isNotEmpty()) {
            res.getString(R.string.saved_files) + "\n" + files.joinToString("\n")
        } else {
            res.getString(R.string.notification_saved_none)
        }
        val title = if (files.isNotEmpty()) {
            res.getString(R.string.notification_saved_title)
        } else {
            res.getString(R.string.notification_saved_none)
        }
        val first = files.firstOrNull() ?: ""
        val notification = NotificationCompat.Builder(service, CHANNEL_ID_SAVED)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(first)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setOngoing(false)
            .setAutoCancel(true)
            .setSilent(true)
            .setTimeoutAfter(60_000L)
            .setContentIntent(openIntent())
            .build()
        try {
            manager.notify(NOTIFICATION_ID_SAVED, notification)
        } catch (e: Exception) {
        }
    }

    fun clear() {
        try {
            service.stopForeground(Service.STOP_FOREGROUND_REMOVE)
            try {
                service.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
            } catch (e: Exception) {
            }
        } catch (e: Exception) {
        }
    }

    companion object {
        const val CHANNEL_ID = "dubbing"
        const val CHANNEL_ID_SAVED = "dubbing-saved"
        const val NOTIFICATION_ID = 4211
        const val NOTIFICATION_ID_SAVED = 4212
    }
}
