package com.darkdub.app.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import com.darkdub.app.core.SettingsStore
import com.darkdub.app.overlay.BubbleArm

class DubService : Service() {
    private lateinit var worker: HandlerThread
    private lateinit var handler: Handler
    private lateinit var mainHandler: Handler
    private lateinit var notifications: DubNotifications
    private lateinit var bubbles: BubbleController
    private lateinit var controller: DubSessionController
    private var teardownDone: Boolean = false

    override fun onCreate() {
        super.onCreate()
        worker = HandlerThread("dub-session").apply { start() }
        handler = Handler(worker.looper)
        mainHandler = Handler(mainLooper)
        notifications = DubNotifications(this)
        bubbles = BubbleController(
            this,
            onTapAction = {
                if (!controller.sessionOwned) {
                    bubbles.requestQuickStart()
                } else {
                    handler.post { controller.finish() }
                }
            },
            onDismissedWhileIdle = {
                if (!controller.sessionOwned) {
                    forceTeardown()
                }
            }
        )
        controller = DubSessionController(
            this,
            handler,
            mainHandler,
            notifications,
            bubbles
        ) {
            forceTeardown()
        }
        notifications.createChannels(controller.settings.uiLang)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == null) {
            if (!controller.sessionOwned && !controller.standby) {
                forceTeardown()
            }
            return START_NOT_STICKY
        }
        when (action) {
            actionName("STOP") -> {
                if (!controller.sessionOwned) {
                    if (!controller.standby) {
                        forceTeardown()
                    }
                } else {
                    handler.post { controller.finish() }
                }
            }
            actionName("START") -> {
                val goForegroundResult = runCatching {
                    notifications.goForeground(
                        controller.settings.uiLang,
                        controller.currentSessionName(),
                        false
                    )
                }
                if (goForegroundResult.isFailure && !controller.sessionOwned) {
                    controller.fail("err.capture", null)
                    return START_NOT_STICKY
                }
                if (!controller.sessionOwned) {
                    val resultData = intent.getParcelableExtra<Intent>("resultData")
                    val resultCode = intent.getIntExtra("resultCode", 0)
                    if (resultData != null) {
                        teardownDone = false
                        controller.markStarted()
                        handler.post { controller.begin(resultCode, resultData) }
                    } else {
                        controller.fail("err.capture", null)
                        return START_NOT_STICKY
                    }
                } else {
                    notifications.update(controller.settings.uiLang, controller.currentSessionName())
                    return START_NOT_STICKY
                }
            }
            actionName("START_MIC") -> {
                val goForegroundResult = runCatching {
                    notifications.goForeground(
                        controller.settings.uiLang,
                        controller.currentSessionName(),
                        true
                    )
                }
                if (goForegroundResult.isFailure && !controller.sessionOwned) {
                    controller.fail("err.mic", null)
                    return START_NOT_STICKY
                }
                if (!controller.sessionOwned) {
                    teardownDone = false
                    controller.markStarted()
                    handler.post { controller.beginMic() }
                } else {
                    notifications.update(controller.settings.uiLang, controller.currentSessionName())
                    return START_NOT_STICKY
                }
            }
            actionName("SYNC_SETTINGS") -> {
                val refreshed = SettingsStore.get(this).refresh()
                controller.setSettings(refreshed)
                handler.post { controller.applyLiveVolumes() }
                if (!refreshed.showBubble || !BubbleArm.isArmed(this)) {
                    if (!controller.sessionOwned) {
                        bubbles.hide()
                    }
                } else {
                    bubbles.ensure(refreshed, controller.sessionOwned)
                }
                bubbles.applySettings(refreshed)
                if (!bubbles.isShowing() && !controller.sessionOwned) {
                    forceTeardown()
                }
            }
            actionName("SHOW_BUBBLE") -> {
                val refreshed = SettingsStore.get(this).refresh()
                controller.setSettings(refreshed)
                if (BubbleArm.isArmed(this)) {
                    bubbles.ensure(refreshed, controller.sessionOwned)
                }
                if (!bubbles.isShowing() && !controller.sessionOwned) {
                    forceTeardown()
                }
            }
            actionName("DISMISS_BUBBLE") -> {
                BubbleArm.disarm(this)
                bubbles.hide()
                if (!controller.sessionOwned) {
                    forceTeardown()
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        controller.onDestroy()
        worker.quitSafely()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun forceTeardown() {
        if (teardownDone) return
        teardownDone = true
        notifications.clear()
        stopSelf()
    }

    private fun actionName(suffix: String): String = "${packageName}.$suffix"

    companion object {
        private fun action(context: Context, suffix: String): String =
            "${context.packageName}.$suffix"

        private fun send(context: Context, suffix: String) {
            val intent = Intent(context, DubService::class.java).apply {
                setAction(action(context, suffix))
            }
            try {
                context.startService(intent)
            } catch (e: Exception) {
            }
        }

        fun start(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, DubService::class.java).apply {
                setAction(action(context, "START"))
                putExtra("resultCode", resultCode)
                putExtra("resultData", data)
            }
            context.startForegroundService(intent)
        }

        fun startMic(context: Context) {
            val intent = Intent(context, DubService::class.java).apply {
                setAction(action(context, "START_MIC"))
            }
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            send(context, "STOP")
        }

        fun syncSettings(context: Context) {
            send(context, "SYNC_SETTINGS")
        }

        fun showBubble(context: Context) {
            send(context, "SHOW_BUBBLE")
        }

        fun dismissBubble(context: Context) {
            send(context, "DISMISS_BUBBLE")
        }
    }
}
