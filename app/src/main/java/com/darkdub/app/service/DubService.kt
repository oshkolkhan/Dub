package com.darkdub.app.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import com.darkdub.app.R
import com.darkdub.app.core.SettingsStore
import com.darkdub.app.overlay.BubbleArm
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class DubService : Service() {
    companion object {
        const val ACTION_START = "com.darkdub.app.START"
        const val ACTION_START_MIC = "com.darkdub.app.START_MIC"
        const val ACTION_STOP = "com.darkdub.app.STOP"
        const val ACTION_SYNC_SETTINGS = "com.darkdub.app.SYNC_SETTINGS"
        const val ACTION_SHOW_BUBBLE = "com.darkdub.app.SHOW_BUBBLE"
        const val ACTION_DISMISS_BUBBLE = "com.darkdub.app.DISMISS_BUBBLE"

        const val EXTRA_RESULT_CODE = "resultCode"
        const val EXTRA_RESULT_DATA = "resultData"

        @Volatile var instance: DubService? = null
            private set

        private val _sharedState = MutableStateFlow(DubUiState())
        val sharedState: StateFlow<DubUiState> = _sharedState.asStateFlow()

        fun startScreen(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, DubService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
            }
            context.startForegroundService(intent)
        }

        fun startMic(context: Context) {
            val intent = Intent(context, DubService::class.java).setAction(ACTION_START_MIC)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) = send(context, ACTION_STOP)

        fun syncSettings(context: Context) {
            if (instance != null) send(context, ACTION_SYNC_SETTINGS)
        }

        fun showBubble(context: Context) = send(context, ACTION_SHOW_BUBBLE)

        fun dismissBubble(context: Context) = send(context, ACTION_DISMISS_BUBBLE)

        private fun send(context: Context, action: String) {
            try {
                context.startService(Intent(context, DubService::class.java).setAction(action))
            } catch (e: Exception) { }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var worker: HandlerThread
    private lateinit var handler: Handler
    private lateinit var mainHandler: Handler
    private lateinit var controller: DubSessionController
    private lateinit var bubbles: BubbleController
    private var wakeLock: PowerManager.WakeLock? = null
    private var collectJob: Job? = null
    private var lastNotificationAt = 0L
    private var lastPhase: Phase? = null
    @Volatile private var teardownDone = false

    override fun onCreate() {
        super.onCreate()
        instance = this
        DubNotifications.ensureChannel(this)
        worker = HandlerThread("dub-session").apply { start() }
        handler = Handler(worker.looper)
        mainHandler = Handler(Looper.getMainLooper())

        val sessionController = DubSessionController(this)
        controller = sessionController
        sessionController.onFinished = { finished ->
            mainHandler.post { handleFinished(finished) }
        }
        sessionController.onFatalError = { _, _ ->
            handler.post { sessionController.stop(save = false) }
        }

        bubbles = BubbleController(
            this,
            onTapAction = {
                if (sessionController.isActive) {
                    val save = SettingsStore.get(this).value.saveAudio
                    handler.post { sessionController.stop(save = save) }
                } else {
                    bubbles.requestQuickStart()
                }
            },
            onDismissedWhileIdle = {
                if (!sessionController.isActive) forceTeardown()
            }
        )

        collectJob = scope.launch {
            sessionController.state.collect { state ->
                _sharedState.value = state
                bubbles.onState(state)
                val now = System.currentTimeMillis()
                if (state.phase != lastPhase || now - lastNotificationAt > 5000L) {
                    lastPhase = state.phase
                    lastNotificationAt = now
                    if (state.isActive) {
                        val notif = DubNotifications.runningNotification(
                            this@DubService,
                            getString(R.string.notification_title),
                            phaseText(state)
                        )
                        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
                        try { manager.notify(DubNotifications.NOTIFICATION_ID, notif) } catch (e: Exception) { }
                    }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == null) {
            if (!controller.isActive && !standby()) {
                forceTeardown()
            } else if (!controller.isActive) {
                bubbles.ensure(SettingsStore.get(this).value, false)
            }
            return START_NOT_STICKY
        }
        when (action) {
            ACTION_START -> {
                // Foreground first (typed), then create the projection on the worker thread.
                if (!goForeground(micOnly = false)) {
                    controller.failWith(R.string.err_capture)
                    return START_NOT_STICKY
                }
                if (!controller.isActive) {
                    val data = resultData(intent)
                    val code = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
                    if (data == null) {
                        controller.failWith(R.string.err_capture)
                        return START_NOT_STICKY
                    }
                    teardownDone = false
                    acquireWakeLock()
                    handler.post {
                        val proj = createProjection(code, data)
                        if (proj == null) {
                            controller.failWith(R.string.err_capture)
                        } else {
                            registerProjectionCallback(proj)
                            controller.start(DubMode.SCREEN, proj, SettingsStore.get(this).value)
                        }
                    }
                }
            }
            ACTION_START_MIC -> {
                if (!goForeground(micOnly = true)) {
                    controller.failWith(R.string.err_mic)
                    return START_NOT_STICKY
                }
                if (!controller.isActive) {
                    teardownDone = false
                    acquireWakeLock()
                    handler.post {
                        controller.start(DubMode.MICROPHONE, null, SettingsStore.get(this).value)
                    }
                }
            }
            ACTION_STOP -> {
                if (controller.isActive) {
                    val save = SettingsStore.get(this).value.saveAudio
                    handler.post { controller.stop(save = save) }
                } else if (!standby()) {
                    forceTeardown()
                }
            }
            ACTION_SYNC_SETTINGS -> {
                val settings = SettingsStore.get(this).refresh()
                if (settings.showBubble && BubbleArm.isArmed(this)) {
                    bubbles.ensure(settings, controller.isActive)
                } else if (!controller.isActive) {
                    bubbles.hide()
                }
                bubbles.applySettings(settings)
                if (!bubbles.isShowing() && !controller.isActive) {
                    forceTeardown()
                }
            }
            ACTION_SHOW_BUBBLE -> {
                val settings = SettingsStore.get(this).refresh()
                if (BubbleArm.isArmed(this)) {
                    bubbles.ensure(settings, controller.isActive)
                }
                if (!bubbles.isShowing() && !controller.isActive) {
                    forceTeardown()
                }
            }
            ACTION_DISMISS_BUBBLE -> {
                BubbleArm.disarm(this)
                bubbles.hide()
                if (!controller.isActive) {
                    forceTeardown()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun standby(): Boolean {
        val settings = SettingsStore.get(this).value
        return settings.showBubble && settings.keepBubble && BubbleArm.isArmed(this)
    }

    private fun goForeground(micOnly: Boolean): Boolean {
        val title = getString(R.string.notification_title)
        val text = getString(if (micOnly) R.string.mic_dub_title else R.string.status_connecting)
        val notification = DubNotifications.runningNotification(this, title, text)
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val type = if (micOnly) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                } else {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                }
                startForeground(DubNotifications.NOTIFICATION_ID, notification, type)
            } else {
                startForeground(DubNotifications.NOTIFICATION_ID, notification)
            }
            true
        } catch (e: Exception) {
            try {
                startForeground(DubNotifications.NOTIFICATION_ID, notification)
                true
            } catch (ignored: Exception) {
                false
            }
        }
    }

    private fun createProjection(resultCode: Int, data: Intent): MediaProjection? {
        return try {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            manager.getMediaProjection(resultCode, data)
        } catch (e: Exception) {
            null
        }
    }

    private fun registerProjectionCallback(proj: MediaProjection) {
        try {
            proj.registerCallback(
                object : MediaProjection.Callback() {
                    override fun onStop() {
                        handler.post {
                            if (controller.isActive) controller.stop(save = false)
                        }
                    }
                },
                handler
            )
        } catch (e: Exception) { }
    }

    private fun resultData(intent: Intent): Intent? {
        return if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_RESULT_DATA)
        }
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        try {
            val manager = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = manager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Darkdub:DubService").apply {
                setReferenceCounted(false)
                acquire(6 * 60 * 60 * 1000L)
            }
        } catch (e: Exception) { }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (e: Exception) { }
        wakeLock = null
    }

    private fun handleFinished(finished: FinishedSession) {
        val settings = SettingsStore.get(this).value
        releaseWakeLock()
        if (finished.audioFileName != null || finished.subtitleFileName != null || finished.hasSavedAudio) {
            val savedText = finished.audioFileName ?: finished.subtitleFileName ?: ""
            val notification = DubNotifications.savedNotification(
                this,
                getString(R.string.notification_saved_title),
                savedText
            )
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            try { manager.notify(DubNotifications.NOTIFICATION_ID + 1, notification) } catch (e: Exception) { }
        }
        if (bubbles.keepAlive(settings)) {
            bubbles.resetToIdle(settings)
            try { stopForeground(STOP_FOREGROUND_DETACH) } catch (e: Exception) { }
        } else {
            bubbles.hide()
            forceTeardown()
        }
    }

    private fun forceTeardown() {
        if (teardownDone) return
        teardownDone = true
        releaseWakeLock()
        try {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            manager.cancel(DubNotifications.NOTIFICATION_ID)
        } catch (e: Exception) { }
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (e: Exception) { }
        stopSelf()
    }

    private fun phaseText(state: DubUiState): String = when (state.phase) {
        Phase.CONNECTING -> getString(R.string.status_connecting)
        Phase.LIVE -> if (state.speaking) getString(R.string.status_speaking) else getString(R.string.status_live)
        Phase.FINISHING -> getString(R.string.notification_saving)
        Phase.IDLE -> getString(R.string.state_off)
    }

    override fun onDestroy() {
        instance = null
        try { bubbles.hide() } catch (e: Exception) { }
        try {
            handler.post { controller.stop(save = false) }
            worker.quitSafely()
        } catch (e: Exception) { }
        collectJob?.cancel()
        releaseWakeLock()
        _sharedState.value = DubUiState()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
