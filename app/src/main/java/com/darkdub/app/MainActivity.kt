package com.darkdub.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.view.ViewCompat
import com.darkdub.app.core.Loc
import com.darkdub.app.core.SettingsStore
import com.darkdub.app.service.DubMode
import com.darkdub.app.service.DubService
import com.darkdub.app.ui.DarkdubTheme
import com.darkdub.app.ui.AppActions
import com.darkdub.app.ui.AppRoot

class MainActivity : AppCompatActivity() {

    companion object {
        const val ACTION_QUICK_START = "com.darkdub.app.QUICK_START"
    }

    private val store by lazy { SettingsStore.get(this) }
    private var pendingMode: DubMode? = null
    private var shortcutPending by mutableStateOf(false)

    private val notificationsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        continueAfterNotifications()
    }

    private val micLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            proceedAfterPermissions()
        }
        pendingMode = null
    }

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val mode = pendingMode
        pendingMode = null
        if (mode == DubMode.SCREEN && result.resultCode == RESULT_OK && result.data != null) {
            DubService.startScreen(this, result.resultCode, result.data!!)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.action == ACTION_QUICK_START || intent?.getBooleanExtra(ACTION_QUICK_START, false) == true) {
            shortcutPending = true
        }
        setContent {
            val settings by store.state.collectAsState()
            val sessionState by DubService.sharedState.collectAsState()
            SideEffect { applyWindowDirection(settings.uiLang) }
            DarkdubTheme {
                AppRoot(
                    settings = settings,
                    sessionState = sessionState,
                    updateSettings = { transform ->
                        store.update(transform)
                        DubService.syncSettings(this@MainActivity)
                    },
                    actions = AppActions(
                        onStart = { mode -> requestStart(mode) },
                        onStop = { DubService.stop(this@MainActivity) },
                        onOpenOverlaySettings = { openOverlaySettings() },
                        onOpenAppInfo = { openAppInfo() },
                        onCreateShortcut = { createHomeShortcut() },
                        onQuickStartFromShortcut = {
                            shortcutPending = false
                            requestStart(DubMode.MICROPHONE)
                        }
                    ),
                    shortcutRequested = shortcutPending
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == ACTION_QUICK_START || intent.getBooleanExtra(ACTION_QUICK_START, false)) {
            shortcutPending = true
        }
    }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun requestStart(mode: DubMode) {
        pendingMode = mode
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !hasPermission(Manifest.permission.POST_NOTIFICATIONS)
        ) {
            notificationsLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        continueAfterNotifications()
    }

    private fun continueAfterNotifications() {
        val mode = pendingMode ?: return
        if (!hasPermission(Manifest.permission.RECORD_AUDIO)) {
            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        proceedAfterPermissions()
    }

    private fun proceedAfterPermissions() {
        val mode = pendingMode ?: return
        if (mode == DubMode.SCREEN) {
            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projectionLauncher.launch(manager.createScreenCaptureIntent())
        } else {
            pendingMode = null
            DubService.startMic(this)
        }
    }

    private fun applyWindowDirection(uiLang: String) {
        val direction = if (Loc.isRtl(uiLang)) {
            android.view.View.LAYOUT_DIRECTION_RTL
        } else {
            android.view.View.LAYOUT_DIRECTION_LTR
        }
        ViewCompat.setLayoutDirection(window.decorView, direction)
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
            } catch (ignored: Exception) { }
        }
    }

    private fun openAppInfo() {
        try {
            val intent = Intent(
                AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        } catch (e: Exception) { }
    }

    private fun createHomeShortcut(): Boolean {
        return try {
            if (!ShortcutManagerCompat.isRequestPinShortcutSupported(this)) {
                return false
            }
            val shortcutIntent = Intent(this, MainActivity::class.java).apply {
                action = ACTION_QUICK_START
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
}
