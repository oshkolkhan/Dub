package com.darkdub.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import android.view.View
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.darkdub.app.audio.AudioRoute
import com.darkdub.app.core.LiveModels
import com.darkdub.app.core.Loc
import com.darkdub.app.core.ModelStore
import com.darkdub.app.core.SettingsStore
import com.darkdub.app.overlay.BubbleArm
import com.darkdub.app.service.DubMode
import com.darkdub.app.service.DubService
import com.darkdub.app.service.Phase
import com.darkdub.app.service.SessionState
import com.darkdub.app.ui.AppActions
import com.darkdub.app.ui.AppRoot
import com.darkdub.app.ui.DarkdubTheme
import kotlinx.coroutines.delay

class MainActivity : AppCompatActivity() {

    private lateinit var store: SettingsStore
    private lateinit var models: ModelStore
    private var flow: StartFlow? = null
    private var quickStart by mutableIntStateOf(0)

    private class StartFlow(val micOnly: Boolean) {
        var notificationsAsked: Boolean = false
    }

    private val notificationsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        continueStart()
    }

    private val micLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            flow = null
            SessionState.update { it.copy(errorCode = "err.mic", errorDetail = null) }
        } else {
            continueStart()
        }
    }

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        flow = null
        if (result.resultCode != RESULT_OK) {
            SessionState.update { it.copy(errorCode = "err.capture", errorDetail = null) }
        } else {
            val data = result.data
            if (data != null) {
                DubService.start(this, result.resultCode, data)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        store = SettingsStore.get(this)
        models = ModelStore.get(this)
        applyWindowDirection(store.value.uiLang)
        consumeQuickStart(intent)
        setContent {
            val settings by store.state.collectAsState()
            val sessionState by SessionState.state.collectAsState()
            AppContent(
                settings = settings,
                sessionState = sessionState,
                onUpdateSettings = { transform ->
                    val old = store.value
                    store.update(transform)
                    val updated = store.value
                    if (updated.uiLang != old.uiLang) {
                        applyWindowDirection(updated.uiLang)
                        AppCompatDelegate.setApplicationLocales(
                            LocaleListCompat.forLanguageTags(updated.uiLang)
                        )
                        if (SessionState.isRunning() || BubbleArm.isArmed(this)) {
                            DubService.syncSettings(this)
                        }
                    } else {
                        DubService.syncSettings(this)
                    }
                },
                quickStart = quickStart,
                onBeginSession = { micOnly -> beginSession(micOnly) },
                onRestoreBubble = { restoreBubbleIfNeeded() }
            )
        }
    }

    @Composable
    private fun AppContent(
        settings: com.darkdub.app.core.Settings,
        sessionState: com.darkdub.app.service.DubUiState,
        onUpdateSettings: (((com.darkdub.app.core.Settings) -> com.darkdub.app.core.Settings) -> Unit),
        quickStart: Int,
        onBeginSession: (Boolean) -> Unit,
        onRestoreBubble: () -> Unit
    ) {
        LaunchedEffect(settings.uiLang) {
            applyWindowDirection(settings.uiLang)
        }
        LaunchedEffect(sessionState.phase, settings.volumeKeysDub) {
            updateVolumeKeys()
        }
        LaunchedEffect(quickStart) {
            if (quickStart > 0 && !SessionState.isRunning()) {
                if (!settings.onboardingCompleted) {
                    store.update { it.copy(onboardingCompleted = true) }
                }
                beginSession(false)
            }
        }
        LaunchedEffect(Unit) {
            delay(MODEL_CHECK_DELAY_MS)
            if (models.isStale(settings.primaryKey)) {
                models.refresh(settings.primaryKey)
            }
        }
        val lifecycleOwner = LocalLifecycleOwner.current
        DisposableEffect(lifecycleOwner) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) {
                    onRestoreBubble()
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
        }
        DarkdubTheme {
            LocalizationWrap(settings.uiLang) {
                AppRoot(
                    settings = settings,
                    sessionState = sessionState,
                    updateSettings = onUpdateSettings,
                    actions = AppActions(
                        onStart = { mode -> beginSession(mode == DubMode.MICROPHONE) },
                        onStop = { DubService.stop(this@MainActivity) },
                        onOpenOverlaySettings = { openOverlaySettings() },
                        onOpenAppInfo = { openAppInfo() },
                        onCreateShortcut = { createHomeShortcut() },
                        onQuickStartFromShortcut = { beginSession(false) }
                    ),
                    shortcutRequested = quickStart > 0
                )
            }
        }
    }

    @Composable
    private fun LocalizationWrap(uiLang: String, content: @Composable () -> Unit) {
        // The clone's AppRoot provides its own localization CompositionLocal.
        content()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeQuickStart(intent)
    }

    private fun consumeQuickStart(intent: Intent?) {
        if (intent != null && intent.getBooleanExtra(EXTRA_QUICK_START, false)) {
            intent.removeExtra(EXTRA_QUICK_START)
            quickStart++
        }
    }

    private fun beginSession(micOnly: Boolean = false) {
        if (SessionState.isRunning() || flow != null) return
        val settings = store.value
        SessionState.update { it.copy(errorCode = null, errorDetail = null) }
        when {
            settings.apiKey.isBlank() -> {
                SessionState.update { it.copy(errorCode = "err.noKey", errorDetail = null) }
            }
            !settings.livePlayback && !settings.saveAudio -> {
                SessionState.update { it.copy(errorCode = "err.noOutput", errorDetail = null) }
            }
            LiveModels.normalize(settings.translateModel) == null -> {
                SessionState.update { it.copy(errorCode = "err.model", errorDetail = null) }
            }
            else -> {
                flow = StartFlow(micOnly)
                continueStart()
            }
        }
    }

    private fun continueStart() {
        val activeFlow = flow ?: return
        if (isFinishing || isDestroyed) {
            flow = null
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            !activeFlow.notificationsAsked &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            activeFlow.notificationsAsked = true
            notificationsLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        if (!activeFlow.micOnly) {
            requestProjection()
        } else {
            flow = null
            DubService.startMic(this)
        }
    }

    private fun requestProjection() {
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val launched = runCatching {
            projectionLauncher.launch(manager.createScreenCaptureIntent())
        }
        if (launched.isFailure) {
            flow = null
            SessionState.update { it.copy(errorCode = "err.capture", errorDetail = null) }
        }
    }

    private fun restoreBubbleIfNeeded() {
        val settings = store.value
        if (settings.showBubble && settings.keepBubble &&
            BubbleArm.isArmed(this) && AndroidSettings.canDrawOverlays(this)
        ) {
            DubService.showBubble(this)
        }
    }

    private fun updateVolumeKeys() {
        var stream = Int.MIN_VALUE
        if (SessionState.value.phase != Phase.IDLE && store.value.volumeKeysDub) {
            val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            stream = if (AudioRoute.isPersonal(AudioRoute.personalOutput(audioManager))) {
                AudioManager.STREAM_VOICE_CALL
            } else {
                AudioManager.STREAM_ALARM
            }
        }
        volumeControlStream = stream
    }

    private fun applyWindowDirection(uiLang: String) {
        val direction = if (Loc.isRtl(uiLang)) {
            View.LAYOUT_DIRECTION_RTL
        } else {
            View.LAYOUT_DIRECTION_LTR
        }
        window.decorView.layoutDirection = direction
        window.decorView.findViewById<View>(android.R.id.content)?.layoutDirection = direction
    }

    private fun openOverlaySettings() {
        try {
            val intent = Intent(
                AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        } catch (e: Exception) {
            try {
                startActivity(Intent(AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION))
            } catch (ignored: Exception) {
            }
        }
    }

    private fun openAppInfo() {
        try {
            val intent = Intent(
                AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        } catch (e: Exception) {
        }
    }

    private fun createHomeShortcut(): Boolean {
        return try {
            if (!ShortcutManagerCompat.isRequestPinShortcutSupported(this)) {
                return false
            }
            val shortcutIntent = Intent(this, MainActivity::class.java).apply {
                action = ACTION_QUICK_START
                putExtra(EXTRA_QUICK_START, true)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
            val info = ShortcutInfoCompat.Builder(this, "quick_start_mic")
                .setShortLabel(getString(R.string.home_shortcut_title))
                .setLongLabel(getString(R.string.home_shortcut_title))
                .setIcon(IconCompat.createWithResource(this, R.drawable.ic_brand_logo))
                .setIntent(shortcutIntent)
                .build()
            ShortcutManagerCompat.requestPinShortcut(this, info, null)
        } catch (e: Exception) {
            false
        }
    }

    companion object {
        const val EXTRA_QUICK_START = "com.darkdub.app.QUICK_START"
        const val ACTION_QUICK_START = "com.darkdub.app.QUICK_START"
        const val BUBBLE_QUICK_START_EXTRA = "com.aistudio.aigoldenlivedub.QUICK_START"
        private const val MODEL_CHECK_DELAY_MS = 1500L
    }
}
