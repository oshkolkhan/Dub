package com.darkdub.app.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.darkdub.app.R
import com.darkdub.app.core.Languages
import com.darkdub.app.core.LiveModels
import com.darkdub.app.core.Settings
import com.darkdub.app.net.ApiCheck
import com.darkdub.app.net.ModelDiscovery
import com.darkdub.app.overlay.BubbleArm
import com.darkdub.app.service.DubMode
import com.darkdub.app.service.DubUiState
import com.darkdub.app.service.Phase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AppActions(
    val onStart: (DubMode) -> Unit = {},
    val onStop: () -> Unit = {},
    val onOpenOverlaySettings: () -> Unit = {},
    val onOpenAppInfo: () -> Unit = {},
    val onCreateShortcut: () -> Boolean = { false },
    val onQuickStartFromShortcut: () -> Unit = {}
)

enum class MainTab { DUB, VOICE, FILES, SETTINGS }

const val API_KEY_URL = "https://aistudio.google.com/apikey"
const val USAGE_URL = "https://ai.dev/usage?tab=rate-limit"

@Composable
fun AppRoot(
    settings: Settings,
    sessionState: DubUiState,
    updateSettings: ((Settings) -> Settings) -> Unit,
    actions: AppActions,
    shortcutRequested: Boolean = false
) {
    CompositionLocalProvider(LocalUiLang provides settings.uiLang) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(DP.ScreenGradient)
        ) {
            if (!settings.onboardingCompleted) {
                OnboardingScreen(settings = settings, updateSettings = updateSettings)
            } else {
                var selectedTab by rememberSaveable { mutableStateOf(MainTab.DUB) }
                LaunchedEffect(shortcutRequested) {
                    if (shortcutRequested) {
                        selectedTab = MainTab.VOICE
                        actions.onQuickStartFromShortcut()
                    }
                }
                Scaffold(
                    containerColor = Color.Transparent,
                    bottomBar = {
                        NavigationBar(containerColor = DP.Card) {
                            val colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = DP.OnBrand,
                                indicatorColor = DP.Brand,
                                selectedTextColor = DP.Brand,
                                unselectedIconColor = DP.TextMuted,
                                unselectedTextColor = DP.TextMuted
                            )
                            NavigationBarItem(
                                selected = selectedTab == MainTab.DUB,
                                onClick = { selectedTab = MainTab.DUB },
                                icon = { Icon(Icons.Filled.PlayArrow, contentDescription = null) },
                                label = { Text(tr(R.string.nav_dub)) },
                                colors = colors
                            )
                            NavigationBarItem(
                                selected = selectedTab == MainTab.VOICE,
                                onClick = { selectedTab = MainTab.VOICE },
                                icon = { Icon(Icons.Filled.Mic, contentDescription = null) },
                                label = { Text(tr(R.string.nav_voice)) },
                                colors = colors
                            )
                            NavigationBarItem(
                                selected = selectedTab == MainTab.FILES,
                                onClick = { selectedTab = MainTab.FILES },
                                icon = { Icon(Icons.Filled.Folder, contentDescription = null) },
                                label = { Text(tr(R.string.nav_files)) },
                                colors = colors
                            )
                            NavigationBarItem(
                                selected = selectedTab == MainTab.SETTINGS,
                                onClick = { selectedTab = MainTab.SETTINGS },
                                icon = { Icon(Icons.Filled.Settings, contentDescription = null) },
                                label = { Text(tr(R.string.nav_settings)) },
                                colors = colors
                            )
                        }
                    }
                ) { padding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding)
                    ) {
                        when (selectedTab) {
                            MainTab.DUB -> DubTab(settings, sessionState, updateSettings, actions)
                            MainTab.VOICE -> VoiceDubTab(settings, sessionState, updateSettings, actions)
                            MainTab.FILES -> FilesTab()
                            MainTab.SETTINGS -> SettingsTab(settings, updateSettings, actions)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppHeader() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Image(
            painter = painterResource(R.drawable.ic_brand_logo),
            contentDescription = null,
            modifier = Modifier.size(52.dp).clip(RoundedCornerShape(14.dp))
        )
        Spacer(Modifier.width(12.dp))
        Column {
            Text(tr(R.string.app_name), style = MaterialTheme.typography.titleLarge, color = DP.Text)
            Text(tr(R.string.app_tagline), style = MaterialTheme.typography.bodySmall, color = DP.TextSecondary)
        }
    }
}

@Composable
private fun StatusCard(state: DubUiState) {
    val statusText = when (state.phase) {
        Phase.CONNECTING -> tr(R.string.status_connecting)
        Phase.LIVE -> if (state.speaking) tr(R.string.status_speaking) else tr(R.string.status_live)
        Phase.FINISHING -> tr(R.string.status_finishing)
        Phase.IDLE -> tr(R.string.state_off)
    }
    val dotColor = when (state.phase) {
        Phase.LIVE -> if (state.speaking) DP.Accent else DP.Brand
        Phase.CONNECTING -> DP.BrandEnd
        Phase.FINISHING -> DP.TextMuted
        Phase.IDLE -> DP.Border
    }
    SectionCard(title = statusText) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.size(12.dp).clip(CircleShape).background(dotColor)
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = statusText,
                style = MaterialTheme.typography.titleMedium,
                color = DP.Text,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = formatElapsed(state.elapsedMs),
                style = MaterialTheme.typography.titleMedium,
                color = DP.Brand
            )
        }
        val chips = mutableListOf<String>()
        state.mediaTitle?.takeIf { it.isNotBlank() }?.let { chips.add(it) }
        chips.add(state.audioRoute.replaceFirstChar { it.titlecase() })
        if (state.mode != null) {
            chips.add(if (state.mode == DubMode.SCREEN) "Screen" else tr(R.string.mic_dub_title))
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            chips.forEach { chip ->
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(DP.CardHigh)
                        .border(1.dp, DP.BorderSoft, RoundedCornerShape(999.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(chip, style = MaterialTheme.typography.labelMedium, color = DP.TextSecondary)
                }
            }
        }
    }
}

@Composable
fun CaptionsCard(state: DubUiState) {
    val caption = state.outputText.ifBlank { state.lastCaption }
    if (caption.isBlank() && state.inputText.isBlank()) return
    SectionCard(title = tr(R.string.files_subtitle)) {
        if (caption.isNotBlank()) {
            Text(caption, style = MaterialTheme.typography.bodyLarge, color = DP.Text)
        }
        if (state.inputText.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(state.inputText, style = MaterialTheme.typography.bodySmall, color = DP.TextMuted)
        }
    }
}

@Composable
private fun ErrorCard(state: DubUiState) {
    val res = state.errorRes ?: return
    val message = tr(res)
    Spacer(Modifier.height(8.dp))
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(DP.CardHigh)
            .border(1.dp, DP.Danger.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
            .padding(14.dp)
    ) {
        Text(message, color = DP.DangerSoft, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun PickerRow(label: String, value: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(DP.Field)
            .border(1.dp, DP.BorderSoft, RoundedCornerShape(14.dp))
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = DP.TextMuted)
            Text(value, style = MaterialTheme.typography.bodyLarge, color = DP.Text, maxLines = 1)
        }
        Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = DP.TextMuted)
    }
}

@Composable
fun modelDisplayName(modelId: String): String = when (LiveModels.normalize(modelId)) {
    "gemini-4-live-translate" -> tr(R.string.model_name_gen4_translate)
    "gemini-3.5-live-translate-preview" -> tr(R.string.model_name_35_translate)
    else -> LiveModels.readableName(modelId)
}

fun apiKindRes(kind: ApiCheck.Kind): Int = when (kind) {
    ApiCheck.Kind.OK -> R.string.api_ok_simple
    ApiCheck.Kind.BAD_KEY -> R.string.api_bad_key
    ApiCheck.Kind.QUOTA -> R.string.api_quota_hit
    ApiCheck.Kind.REGION_BLOCKED -> R.string.api_region_blocked
    ApiCheck.Kind.MODEL_MISSING -> R.string.api_model_missing
    ApiCheck.Kind.NO_FREE_TIER -> R.string.api_no_free_tier
    ApiCheck.Kind.OFFLINE -> R.string.api_offline
    ApiCheck.Kind.UNKNOWN -> R.string.api_issue_simple
}

@Composable
fun ApiVerifyRow(settings: Settings, apiKeyOverride: String? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var verifying by remember { mutableStateOf(false) }
    var resultKind by remember { mutableStateOf<ApiCheck.Kind?>(null) }
    val key = apiKeyOverride ?: settings.apiKey
    Column {
        if (key.isBlank()) {
            Text(tr(R.string.err_no_key), color = DP.DangerSoft, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(6.dp))
            OutlinedButton(onClick = { openUrl(context, API_KEY_URL) }) {
                Text(tr(R.string.get_free_key), color = DP.Brand)
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = {
                        if (verifying) return@Button
                        verifying = true
                        scope.launch {
                            val target = Languages.byCode(settings.targetLang)
                            val result = withContext(Dispatchers.IO) {
                                ApiCheck.check(
                                    apiKey = key,
                                    model = settings.translateModel,
                                    targetLanguageCode = target.code
                                )
                            }
                            resultKind = result.kind
                            verifying = false
                        }
                    },
                    enabled = !verifying,
                    colors = ButtonDefaults.buttonColors(containerColor = DP.Brand, contentColor = DP.OnBrand)
                ) {
                    Text(if (verifying) tr(R.string.api_testing) else tr(R.string.api_test), fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(12.dp))
                resultKind?.let { kind ->
                    val (res, color) = when (kind) {
                        ApiCheck.Kind.OK -> R.string.api_ok_simple to DP.Brand
                        ApiCheck.Kind.OFFLINE -> R.string.api_offline_warn to DP.Warning
                        ApiCheck.Kind.QUOTA, ApiCheck.Kind.UNKNOWN -> apiKindRes(kind) to DP.Warning
                        else -> apiKindRes(kind) to DP.DangerSoft
                    }
                    Text(
                        tr(res),
                        color = color,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
fun ModelPickerWithPanel(
    settings: Settings,
    updateSettings: ((Settings) -> Settings) -> Unit
) {
    var showPanel by remember { mutableStateOf(false) }
    PickerRow(label = tr(R.string.model), value = modelDisplayName(settings.translateModel)) {
        showPanel = true
    }
    if (showPanel) {
        ModelPanelDialog(settings = settings, onPick = { id ->
            updateSettings { it.copy(translateModel = id) }
            showPanel = false
        }, onDismiss = { showPanel = false })
    }
}

@Composable
fun ModelPanelDialog(
    settings: Settings,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var discovered by remember { mutableStateOf(ModelStore.discovered(context)) }
    var checking by remember { mutableStateOf(false) }
    var statusRes by remember { mutableStateOf<Int?>(null) }
    val options = remember(discovered) {
        LiveModels.merge(discovered, emptyList(), settings.translateModel)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DP.Card,
        title = { Text(tr(R.string.model), color = DP.Text) },
        text = {
            Column {
                Text(
                    text = if (LiveModels.isTranslate(settings.translateModel)) {
                        tr(R.string.model_kind_translate)
                    } else {
                        modelDisplayName(settings.translateModel)
                    },
                    color = DP.TextSecondary,
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(10.dp))
                LazyColumn(modifier = Modifier.height(320.dp)) {
                    items(options.size) { index ->
                        val id = options[index]
                        val selected = id == settings.translateModel
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) DP.CardHigh else Color.Transparent)
                                .clickable { onPick(id) }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(modelDisplayName(id), color = DP.Text, style = MaterialTheme.typography.bodyLarge)
                                Text(id, color = DP.TextMuted, style = MaterialTheme.typography.bodySmall)
                            }
                            if (LiveModels.isTranslate(id)) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(DP.Brand)
                                        .padding(horizontal = 8.dp, vertical = 3.dp)
                                ) {
                                    Text(tr(R.string.model_kind_translate), color = DP.OnBrand, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
                statusRes?.let { res ->
                    Spacer(Modifier.height(8.dp))
                    Text(tr(res), color = DP.TextSecondary, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (checking) return@TextButton
                checking = true
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        ModelDiscovery.fetch(settings.apiKey)
                    }
                    if (result.kind == ModelDiscovery.Kind.OK) {
                        discovered = result.models.map { it.id }
                        ModelStore.saveDiscovered(context, discovered)
                        statusRes = R.string.api_ok_simple
                    } else {
                        statusRes = discoveryKindRes(result.kind)
                    }
                    checking = false
                }
            }) {
                Text(if (checking) tr(R.string.api_testing) else tr(R.string.files_refresh), color = DP.Brand)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr(R.string.close_action), color = DP.Brand) }
        }
    )
}

fun discoveryKindRes(kind: ModelDiscovery.Kind): Int = when (kind) {
    ModelDiscovery.Kind.OK -> R.string.api_ok_simple
    ModelDiscovery.Kind.BAD_KEY -> R.string.api_bad_key
    ModelDiscovery.Kind.QUOTA -> R.string.api_quota_hit
    ModelDiscovery.Kind.REGION_BLOCKED -> R.string.api_region_blocked
    ModelDiscovery.Kind.MODEL_MISSING -> R.string.api_model_missing
    ModelDiscovery.Kind.NO_FREE_TIER -> R.string.api_no_free_tier
    ModelDiscovery.Kind.OFFLINE -> R.string.api_offline
    ModelDiscovery.Kind.UNKNOWN -> R.string.api_issue_simple
}

@Composable
fun BubbleGuideDialog(
    onOpenOverlaySettings: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DP.Card,
        title = { Text(tr(R.string.bubble_guide_title), color = DP.Text) },
        text = { Text(tr(R.string.bubble_guide_body), color = DP.TextSecondary) },
        confirmButton = {
            TextButton(onClick = onOpenOverlaySettings) {
                Text(tr(R.string.bubble_guide_open_overlay), color = DP.Brand)
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onOpenAppInfo) {
                    Text(tr(R.string.bubble_guide_open_app_info), color = DP.Brand)
                }
                TextButton(onClick = onDismiss) {
                    Text(tr(R.string.bubble_guide_skip), color = DP.TextSecondary)
                }
            }
        }
    )
}

@Composable
private fun DubTab(
    settings: Settings,
    sessionState: DubUiState,
    updateSettings: ((Settings) -> Settings) -> Unit,
    actions: AppActions
) {
    val context = LocalContext.current
    var showLanguagePicker by remember { mutableStateOf(false) }
    var showVoicePicker by remember { mutableStateOf(false) }
    var showBubbleGuide by remember { mutableStateOf(false) }
    val active = sessionState.isActive
    val isTranslateModel = LiveModels.isTranslate(settings.translateModel)
    val micGranted = remember(sessionState.phase) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }
    val canOverlay = remember(settings.showBubble) { BubbleArm.canDrawOverlay(context) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item { Spacer(Modifier.height(6.dp)) }
        item { AppHeader() }
        item { StatusCard(sessionState) }
        item { CaptionsCard(sessionState) }
        item {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                ErrorCard(sessionState)
                Spacer(Modifier.height(10.dp))
                Image(
                    painter = painterResource(if (active) R.drawable.btn_dub_active else R.drawable.btn_dub_idle),
                    contentDescription = null,
                    modifier = Modifier
                        .size(196.dp)
                        .clip(CircleShape)
                        .clickable {
                            if (active) actions.onStop() else actions.onStart(DubMode.SCREEN)
                        }
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (active) {
                        if (settings.saveAudio) tr(R.string.dub_tap_stop) else tr(R.string.dub_tap_stop_nosave)
                    } else {
                        tr(R.string.dub_tap_start)
                    },
                    color = DP.TextSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center
                )
            }
        }
        item {
            SectionCard(title = tr(R.string.dub_controls_title)) {
                val target = Languages.byCode(settings.targetLang)
                PickerRow(label = tr(R.string.target_lang), value = Languages.displayName(target, settings.uiLang)) {
                    showLanguagePicker = true
                }
                Spacer(Modifier.height(10.dp))
                ModelPickerWithPanel(settings, updateSettings)
                Spacer(Modifier.height(12.dp))
                ApiVerifyRow(settings)
                Spacer(Modifier.height(6.dp))
                SwitchRow(
                    label = tr(R.string.echo_target_lang),
                    hint = tr(R.string.echo_target_lang_hint),
                    checked = settings.echoTargetLanguage
                ) { checked -> updateSettings { it.copy(echoTargetLanguage = checked) } }

                if (isTranslateModel) {
                    SwitchRow(
                        label = tr(R.string.fixed_voice_toggle),
                        checked = settings.fixedVoiceEnabled
                    ) { checked -> updateSettings { it.copy(fixedVoiceEnabled = checked) } }
                    if (settings.fixedVoiceEnabled) {
                        PickerRow(label = tr(R.string.fixed_voice_picker_label), value = settings.fixedVoiceName) {
                            showVoicePicker = true
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(tr(R.string.fixed_voice_hint), color = DP.TextMuted, style = MaterialTheme.typography.bodySmall)
                        Text(tr(R.string.fixed_voice_single_speaker_note), color = DP.TextMuted, style = MaterialTheme.typography.bodySmall)
                    }
                }

                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    VerticalAudioFader(
                        label = tr(R.string.dub_volume),
                        value = settings.dubVolume
                    ) { v -> updateSettings { it.copy(dubVolume = v) } }
                    val originalDisplay = if (settings.originalVolume < 0f) 0.35f else settings.originalVolume
                    VerticalAudioFader(
                        label = tr(R.string.original_volume),
                        value = originalDisplay
                    ) { v -> updateSettings { it.copy(originalVolume = v) } }
                }
                Text(tr(R.string.original_volume_hint), color = DP.TextMuted, style = MaterialTheme.typography.bodySmall)
                SwitchRow(
                    label = tr(R.string.mute_original),
                    checked = settings.originalMuted
                ) { checked -> updateSettings { it.copy(originalMuted = checked) } }
                SwitchRow(
                    label = tr(R.string.mute_dub),
                    checked = settings.dubVolume == 0f
                ) { checked ->
                    updateSettings { s -> s.copy(dubVolume = if (checked) 0f else if (s.dubVolume == 0f) 1f else s.dubVolume) }
                }
                SwitchRow(
                    label = tr(R.string.ready_cue_toggle),
                    hint = tr(R.string.ready_cue_toggle_hint),
                    checked = settings.readyVoiceCue
                ) { checked -> updateSettings { it.copy(readyVoiceCue = checked) } }
            }
        }
        item {
            SectionCard(title = tr(R.string.section_outputs)) {
                SwitchRow(
                    label = tr(R.string.save_audio),
                    hint = tr(R.string.save_audio_hint),
                    checked = settings.saveAudio
                ) { checked -> updateSettings { it.copy(saveAudio = checked) } }
                if (settings.saveAudio) {
                    Spacer(Modifier.height(8.dp))
                    SegmentedOptions(
                        options = listOf(
                            "dub" to tr(R.string.audio_source_dub),
                            "mix" to tr(R.string.audio_source_mix),
                            "original" to tr(R.string.audio_source)
                        ),
                        selectedValue = settings.audioSource
                    ) { value -> updateSettings { it.copy(audioSource = value) } }
                }
                Spacer(Modifier.height(6.dp))
                SwitchRow(
                    label = tr(R.string.files_subtitle),
                    checked = settings.saveSubtitle
                ) { checked -> updateSettings { it.copy(saveSubtitle = checked) } }
                if (settings.saveSubtitle) {
                    SegmentedOptions(
                        options = listOf("srt" to "SRT", "vtt" to "VTT"),
                        selectedValue = settings.subtitleFormat
                    ) { value -> updateSettings { it.copy(subtitleFormat = value) } }
                }
            }
        }
        item {
            SectionCard(title = tr(R.string.bubble)) {
                SwitchRow(
                    label = tr(R.string.bubble),
                    hint = tr(R.string.bubble_hint),
                    checked = settings.showBubble
                ) { checked ->
                    if (checked && !BubbleArm.canDrawOverlay(context)) {
                        showBubbleGuide = true
                    } else {
                        updateSettings { it.copy(showBubble = checked) }
                    }
                }
                if (settings.showBubble && !canOverlay) {
                    Text(
                        tr(R.string.bubble_perm_missing_hint),
                        color = DP.Brand,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.clickable { showBubbleGuide = true }.padding(vertical = 4.dp)
                    )
                }
                if (settings.showBubble) {
                    SliderRow(
                        label = tr(R.string.bubble),
                        value = settings.bubbleScale,
                        valueText = "${(settings.bubbleScale * 100).toInt()}%",
                        range = 0.6f..1.6f
                    ) { v -> updateSettings { it.copy(bubbleScale = v) } }
                }
                if (!micGranted) {
                    Spacer(Modifier.height(8.dp))
                    Text(tr(R.string.err_mic), color = DP.DangerSoft, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { actions.onOpenAppInfo() }) {
                        Text(tr(R.string.open_settings), color = DP.Brand)
                    }
                }
            }
        }
        item { Spacer(Modifier.height(20.dp)) }
    }

    if (showLanguagePicker) {
        LanguagePickerDialog(
            settings = settings,
            onPick = { code ->
                updateSettings { it.copy(targetLang = code) }
                showLanguagePicker = false
            },
            onDismiss = { showLanguagePicker = false }
        )
    }
    if (showVoicePicker) {
        VoicePickerDialog(
            selectedName = settings.fixedVoiceName,
            onPick = { name ->
                updateSettings { it.copy(fixedVoiceName = name) }
                showVoicePicker = false
            },
            onDismiss = { showVoicePicker = false }
        )
    }
    if (showBubbleGuide) {
        BubbleGuideDialog(
            onOpenOverlaySettings = { actions.onOpenOverlaySettings() },
            onOpenAppInfo = { actions.onOpenAppInfo() },
            onDismiss = { showBubbleGuide = false }
        )
    }
}

@Composable
private fun VoiceDubTab(
    settings: Settings,
    sessionState: DubUiState,
    updateSettings: ((Settings) -> Settings) -> Unit,
    actions: AppActions
) {
    var showLanguagePicker by remember { mutableStateOf(false) }
    var showVoicePicker by remember { mutableStateOf(false) }
    val active = sessionState.isActive
    val micActive = active && sessionState.mode == DubMode.MICROPHONE
    val isTranslateModel = LiveModels.isTranslate(settings.translateModel)

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item { Spacer(Modifier.height(6.dp)) }
        item {
            Column {
                Text(tr(R.string.mic_dub_title), style = MaterialTheme.typography.titleLarge, color = DP.Text)
                Spacer(Modifier.height(4.dp))
                Text(
                    text = when (sessionState.phase) {
                        Phase.CONNECTING -> tr(R.string.status_connecting)
                        Phase.LIVE -> if (sessionState.speaking) tr(R.string.status_speaking) else tr(R.string.status_live)
                        Phase.FINISHING -> tr(R.string.status_finishing)
                        Phase.IDLE -> tr(R.string.state_off)
                    },
                    color = DP.TextSecondary,
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
        item {
            SectionCard(title = tr(R.string.mic_dub_model_tip)) {
                Text(
                    if (isTranslateModel) tr(R.string.mic_dub_model_tip) else tr(R.string.mic_dub_model_switch),
                    color = DP.TextSecondary,
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(6.dp))
                Text(tr(R.string.mic_dub_speaker_guard), color = DP.TextMuted, style = MaterialTheme.typography.bodySmall)
                if (sessionState.audioRoute == AudioRouteKind.WIRED || sessionState.audioRoute == AudioRouteKind.BLUETOOTH) {
                    Spacer(Modifier.height(6.dp))
                    Text(tr(R.string.mic_dub_headset_active), color = DP.Brand, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item { CaptionsCard(sessionState) }
        item {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                ErrorCard(sessionState)
                Spacer(Modifier.height(10.dp))
                val pulse = if (micActive) 1f + sessionState.level * 0.08f else 1f
                Box(
                    modifier = Modifier
                        .size(196.dp)
                        .graphicsLayer { scaleX = pulse; scaleY = pulse }
                        .clip(CircleShape)
                        .background(DP.BrandGradientDiagonal)
                        .border(6.dp, DP.BgSoft, CircleShape)
                        .clickable {
                            if (active) actions.onStop() else actions.onStart(DubMode.MICROPHONE)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Filled.Mic,
                        contentDescription = null,
                        tint = DP.OnBrand,
                        modifier = Modifier.size(84.dp)
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = if (active) {
                        if (settings.saveAudio) tr(R.string.mic_dub_tap_stop) else tr(R.string.mic_dub_tap_stop_nosave)
                    } else {
                        tr(R.string.mic_dub_tap_start)
                    },
                    color = DP.TextSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center
                )
                Text(formatElapsed(sessionState.elapsedMs), color = DP.Brand, style = MaterialTheme.typography.titleMedium)
                if (active && !micActive) {
                    Spacer(Modifier.height(4.dp))
                    Text(tr(R.string.mic_dub_busy_other_mode), color = DP.TextMuted, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item {
            SectionCard(title = tr(R.string.dub_controls_title)) {
                val target = Languages.byCode(settings.targetLang)
                PickerRow(label = tr(R.string.target_lang), value = Languages.displayName(target, settings.uiLang)) {
                    showLanguagePicker = true
                }
                Spacer(Modifier.height(10.dp))
                ModelPickerWithPanel(settings, updateSettings)
                Spacer(Modifier.height(12.dp))
                ApiVerifyRow(settings)
                if (isTranslateModel) {
                    Spacer(Modifier.height(6.dp))
                    SwitchRow(
                        label = tr(R.string.fixed_voice_toggle),
                        checked = settings.fixedVoiceEnabled
                    ) { checked -> updateSettings { it.copy(fixedVoiceEnabled = checked) } }
                    if (settings.fixedVoiceEnabled) {
                        PickerRow(label = tr(R.string.fixed_voice_picker_label), value = settings.fixedVoiceName) {
                            showVoicePicker = true
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                SliderRow(
                    label = tr(R.string.dub_volume),
                    value = settings.dubVolume,
                    valueText = "${(settings.dubVolume * 100).toInt()}%"
                ) { v -> updateSettings { it.copy(dubVolume = v) } }
                SwitchRow(
                    label = tr(R.string.save_audio),
                    hint = tr(R.string.save_audio_hint),
                    checked = settings.saveAudio
                ) { checked -> updateSettings { it.copy(saveAudio = checked) } }
                if (settings.saveAudio) {
                    Spacer(Modifier.height(8.dp))
                    SegmentedOptions(
                        options = listOf(
                            "dub" to tr(R.string.mic_dub_saving_dub_only),
                            "mix" to tr(R.string.mic_dub_saving_mix)
                        ),
                        selectedValue = if (settings.audioSource == "mix") "mix" else "dub"
                    ) { value -> updateSettings { it.copy(audioSource = value) } }
                }
                SwitchRow(
                    label = tr(R.string.mic_dub_subtitle),
                    checked = settings.saveSubtitle
                ) { checked -> updateSettings { it.copy(saveSubtitle = checked) } }
                if (settings.saveSubtitle) {
                    SegmentedOptions(
                        options = listOf("srt" to "SRT", "vtt" to "VTT"),
                        selectedValue = settings.subtitleFormat
                    ) { value -> updateSettings { it.copy(subtitleFormat = value) } }
                }
                SwitchRow(
                    label = tr(R.string.ready_cue_toggle),
                    hint = tr(R.string.ready_cue_toggle_hint),
                    checked = settings.readyVoiceCue
                ) { checked -> updateSettings { it.copy(readyVoiceCue = checked) } }
            }
        }
        item { Spacer(Modifier.height(20.dp)) }
    }

    if (showLanguagePicker) {
        LanguagePickerDialog(
            settings = settings,
            onPick = { code ->
                updateSettings { it.copy(targetLang = code) }
                showLanguagePicker = false
            },
            onDismiss = { showLanguagePicker = false }
        )
    }
    if (showVoicePicker) {
        VoicePickerDialog(
            selectedName = settings.fixedVoiceName,
            onPick = { name ->
                updateSettings { it.copy(fixedVoiceName = name) }
                showVoicePicker = false
            },
            onDismiss = { showVoicePicker = false }
        )
    }
}

private object AudioRouteKind {
    const val WIRED = "wired"
    const val BLUETOOTH = "bluetooth"
}

@Composable
private fun OnboardingScreen(
    settings: Settings,
    updateSettings: ((Settings) -> Settings) -> Unit
) {
    val context = LocalContext.current
    var apiKeyText by remember { mutableStateOf(settings.apiKey) }
    var showKey by remember { mutableStateOf(false) }
    var showLanguagePicker by remember { mutableStateOf(false) }
    var showUiPicker by remember { mutableStateOf(false) }
    val target = Languages.byCode(settings.targetLang)

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item { Spacer(Modifier.height(28.dp)) }
        item {
            Image(
                painter = painterResource(R.drawable.ic_brand_logo),
                contentDescription = null,
                modifier = Modifier.size(132.dp).clip(RoundedCornerShape(28.dp))
            )
        }
        item {
            Text(
                tr(R.string.welcome_title),
                style = MaterialTheme.typography.headlineMedium,
                color = DP.Text,
                textAlign = TextAlign.Center
            )
        }
        item {
            Text(
                tr(R.string.welcome_subtitle),
                style = MaterialTheme.typography.bodyLarge,
                color = DP.TextSecondary,
                textAlign = TextAlign.Center
            )
        }
        item {
            SectionCard(title = tr(R.string.welcome_step_1_title)) {
                Text(tr(R.string.welcome_step_1_body), color = DP.TextSecondary, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = apiKeyText,
                    onValueChange = { apiKeyText = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(tr(R.string.welcome_optional_key), color = DP.TextMuted) },
                    placeholder = { Text(tr(R.string.api_key_hint), color = DP.TextMuted) },
                    visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        androidx.compose.material3.IconButton(onClick = { showKey = !showKey }) {
                            Icon(
                                if (showKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = null,
                                tint = DP.TextMuted
                            )
                        }
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = DP.Brand,
                        unfocusedBorderColor = DP.BorderSoft,
                        focusedTextColor = DP.Text,
                        unfocusedTextColor = DP.Text,
                        cursorColor = DP.Brand
                    )
                )
                Spacer(Modifier.height(10.dp))
                OutlinedButton(onClick = { openUrl(context, API_KEY_URL) }, modifier = Modifier.fillMaxWidth()) {
                    Text(tr(R.string.get_free_key), color = DP.Brand)
                }
                Spacer(Modifier.height(4.dp))
                Text(tr(R.string.api_key_help), color = DP.TextMuted, style = MaterialTheme.typography.bodySmall)
                if (apiKeyText.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    ApiVerifyRow(settings = settings, apiKeyOverride = apiKeyText.trim())
                }
            }
        }
        item {
            SectionCard(title = tr(R.string.welcome_step_2_title)) {
                Text(tr(R.string.welcome_step_2_body), color = DP.TextSecondary, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(12.dp))
                PickerRow(label = tr(R.string.target_lang), value = Languages.displayName(target, settings.uiLang)) {
                    showLanguagePicker = true
                }
                Spacer(Modifier.height(10.dp))
                PickerRow(label = tr(R.string.welcome_choose_lang), value = settings.uiLang) {
                    showUiPicker = true
                }
            }
        }
        item {
            SectionCard(title = tr(R.string.welcome_step_3_title)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Star, contentDescription = null, tint = DP.Brand)
                    Spacer(Modifier.width(10.dp))
                    Text(tr(R.string.welcome_step_3_body), color = DP.TextSecondary, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        item {
            Button(
                onClick = {
                    updateSettings { it.copy(onboardingCompleted = true, apiKey = apiKeyText.trim()) }
                },
                modifier = Modifier.fillMaxWidth().height(54.dp),
                colors = ButtonDefaults.buttonColors(containerColor = DP.Brand, contentColor = DP.OnBrand),
                shape = RoundedCornerShape(16.dp)
            ) {
                Text(tr(R.string.welcome_get_started), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }

    if (showLanguagePicker) {
        LanguagePickerDialog(
            settings = settings,
            onPick = { code ->
                updateSettings { it.copy(targetLang = code) }
                showLanguagePicker = false
            },
            onDismiss = { showLanguagePicker = false }
        )
    }
    if (showUiPicker) {
        UiLanguagePickerDialog(
            selectedCode = settings.uiLang,
            onPick = { code ->
                updateSettings { it.copy(uiLang = code) }
                showUiPicker = false
            },
            onDismiss = { showUiPicker = false }
        )
    }
}
