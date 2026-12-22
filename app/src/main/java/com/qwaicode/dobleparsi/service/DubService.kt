package com.qwaicode.dobleparsi.service

import android.app.Activity
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import com.qwaicode.dobleparsi.R
import com.qwaicode.dobleparsi.core.SettingsStore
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
        const val ACTION_START_SCREEN = "com.qwaicode.dobleparsi.action.START_SCREEN"
        const val ACTION_START_MIC = "com.qwaicode.dobleparsi.action.START_MIC"
        const val ACTION_STOP = "com.qwaicode.dobleparsi.action.STOP"
        const val EXTRA_PROJECTION_DATA = "extra_projection_data"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_MODE = "extra_mode"
        const val ACTION_QUICK_START = "com.aistudio.aigoldenlivedub.QUICK_START"

        @Volatile var instance: DubService? = null
            private set

        private val _sharedState = MutableStateFlow(DubUiState())
        val sharedState: StateFlow<DubUiState> = _sharedState.asStateFlow()

        fun startScreen(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, DubService::class.java).apply {
                action = ACTION_START_SCREEN
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_PROJECTION_DATA, data)
                putExtra(EXTRA_MODE, DubMode.SCREEN.name)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun startMic(context: Context) {
            val intent = Intent(context, DubService::class.java).apply {
                action = ACTION_START_MIC
                putExtra(EXTRA_MODE, DubMode.MICROPHONE.name)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, DubService::class.java).setAction(ACTION_STOP)
            try { context.startService(intent) } catch (e: Exception) { }
        }

        fun quickStartToggle(context: Context) {
            val intent = Intent(context, DubService::class.java).setAction(ACTION_QUICK_START)
            try { context.startService(intent) } catch (e: Exception) { }
        }

        fun dismissBubble(context: Context) {
            val intent = Intent(context, DubService::class.java).setAction(OverlayBubbleAction.DISMISS)
            try { context.startService(intent) } catch (e: Exception) { }
        }
    }

    object OverlayBubbleAction {
        const val DISMISS = "com.aistudio.aigoldenlivedub.DISMISS_BUBBLE"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var controller: DubSessionController? = null
    private var bubbleController: BubbleController? = null
    private var projection: MediaProjection? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var collectJob: Job? = null
    private var lastNotificationAt = 0L
    private var lastPhase: Phase? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        DubNotifications.ensureChannel(this)
        val bubble = BubbleController(this)
        bubble.onTap = {
            // Tap toggles a quick microphone dubbing session.
            val settings = SettingsStore.get(this).value
            if (controller?.isActive == true) {
                controller?.stop(save = settings.saveAudio)
            } else {
                startSession(DubMode.MICROPHONE, null)
            }
        }
        bubbleController = bubble
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        when (action) {
            ACTION_START_SCREEN -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_OK)
                val data: Intent? = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(EXTRA_PROJECTION_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_PROJECTION_DATA)
                }
                val proj = createProjection(resultCode, data)
                startSession(DubMode.SCREEN, proj)
            }
            ACTION_START_MIC -> {
                startSession(DubMode.MICROPHONE, null)
            }
            ACTION_QUICK_START -> {
                val settings = SettingsStore.get(this).value
                if (controller?.isActive == true) {
                    controller?.stop(save = settings.saveAudio)
                } else {
                    startSession(DubMode.MICROPHONE, null)
                }
            }
            OverlayBubbleAction.DISMISS -> {
                bubbleController?.hide()
                val settings = SettingsStore.get(this).value
                if (controller?.isActive != true && !settings.keepBubble) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
            ACTION_STOP -> {
                if (controller?.isActive == true) {
                    controller?.stop(save = SettingsStore.get(this).value.saveAudio)
                } else {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
            null -> {
                // Service restarted by the system: stay foreground idle until stopped.
                startForegroundIdle()
            }
        }
        return START_STICKY
    }

    private fun createProjection(resultCode: Int, data: Intent?): MediaProjection? {
        if (data == null) return null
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
                        if (sharedState.value.mode == DubMode.SCREEN && controller?.isActive == true) {
                            controller?.stop(save = false)
                        }
                    }
                },
                Handler(Looper.getMainLooper())
            )
        } catch (e: Exception) { }
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        try {
            val manager = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = manager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LiveDub:DubService").apply {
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

    private fun startForegroundForMode(mode: DubMode, title: String, text: String) {
        val type = if (mode == DubMode.SCREEN) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        }
        val notification = DubNotifications.runningNotification(this, title, text)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(DubNotifications.NOTIFICATION_ID, notification, type)
            } else {
                startForeground(DubNotifications.NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            try {
                startForeground(DubNotifications.NOTIFICATION_ID, notification)
            } catch (ignored: Exception) { }
        }
    }

    private fun startForegroundIdle() {
        try {
            startForeground(
                DubNotifications.NOTIFICATION_ID,
                DubNotifications.runningNotification(
                    this,
                    getString(R.string.app_name),
                    getString(R.string.state_off)
                )
            )
        } catch (e: Exception) { }
    }

    private fun startSession(mode: DubMode, proj: MediaProjection?) {
        val store = SettingsStore.get(this)
        val settings = store.refresh()
        if (settings.apiKey.isBlank()) {
            _sharedState.value = DubUiState(errorRes = R.string.err_no_key)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        acquireWakeLock()
        if (mode == DubMode.SCREEN) {
            projection = proj
            proj?.let { registerProjectionCallback(it) }
        }
        val title = getString(R.string.notification_title)
        val text = if (mode == DubMode.SCREEN) getString(R.string.status_connecting) else getString(R.string.mic_dub_title)
        startForegroundForMode(mode, title, text)

        val sessionController = DubSessionController(this)
        controller = sessionController
        bubbleController?.applySettings(settings)

        sessionController.onFatalError = { _, _ ->
            sessionController.stop(save = false)
        }
        sessionController.onFinished = { finished ->
            val latest = store.value
            val savedText = when {
                finished.audioFileName != null -> finished.audioFileName
                finished.subtitleFileName != null -> finished.subtitleFileName
                else -> getString(R.string.notification_saved_none)
            }
            val notification = DubNotifications.savedNotification(
                this,
                getString(R.string.notification_saved_title),
                savedText
            )
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            try { manager.notify(DubNotifications.NOTIFICATION_ID + 1, notification) } catch (e: Exception) { }
            releaseWakeLock()
            if (latest.showBubble && latest.keepBubble) {
                try { stopForeground(STOP_FOREGROUND_DETACH) } catch (e: Exception) { }
                bubbleController?.show()
            } else {
                bubbleController?.hide()
                try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (e: Exception) { }
                stopSelf()
            }
        }

        collectJob?.cancel()
        collectJob = scope.launch {
            sessionController.state.collect { state ->
                _sharedState.value = state
                bubbleController?.onState(state)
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

        val started = sessionController.start(mode, proj, settings)
        if (!started) {
            releaseWakeLock()
            bubbleController?.hide()
            try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (e: Exception) { }
            stopSelf()
        }
    }

    private fun phaseText(state: DubUiState): String = when (state.phase) {
        Phase.CONNECTING -> getString(R.string.status_connecting)
        Phase.LIVE -> if (state.speaking) getString(R.string.status_speaking) else getString(R.string.status_live)
        Phase.FINISHING -> getString(R.string.notification_saving)
        Phase.IDLE -> getString(R.string.state_off)
    }

    override fun onDestroy() {
        instance = null
        collectJob?.cancel()
        try { controller?.stop(save = false) } catch (e: Exception) { }
        controller = null
        try { bubbleController?.hide() } catch (e: Exception) { }
        bubbleController = null
        releaseWakeLock()
        try { projection?.stop() } catch (e: Exception) { }
        projection = null
        _sharedState.value = DubUiState()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
