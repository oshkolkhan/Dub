package com.qwaicode.dobleparsi.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.InputType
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.qwaicode.dobleparsi.R
import com.qwaicode.dobleparsi.core.Languages
import com.qwaicode.dobleparsi.core.LiveModels
import com.qwaicode.dobleparsi.core.SavedDubFile
import com.qwaicode.dobleparsi.core.SavedFiles
import com.qwaicode.dobleparsi.core.Settings
import com.qwaicode.dobleparsi.core.UsageSnapshot
import com.qwaicode.dobleparsi.core.UsageStore
import com.qwaicode.dobleparsi.overlay.BubbleArm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

object ModelStore {
    private const val PREFS = "aigolden_models"

    fun discovered(context: Context): List<String> {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val ids = prefs.getStringSet("discovered", emptySet()) ?: emptySet()
        return LiveModels.sortNewestFirst(ids)
    }

    fun saveDiscovered(context: Context, ids: List<String>) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit()
            .putStringSet("discovered", ids.toSet())
            .putLong("checked_at", System.currentTimeMillis())
            .apply()
    }

    fun checkedAt(context: Context): Long {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.getLong("checked_at", 0L)
    }
}

private fun mimeFor(name: String): String {
    val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return when (ext) {
        "m4a", "mp4" -> "audio/mp4"
        "aac" -> "audio/aac"
        "wav" -> "audio/wav"
        "mp3" -> "audio/mpeg"
        "srt" -> "text/plain"
        "vtt" -> "text/vtt"
        "txt" -> "text/plain"
        else -> "*/*"
    }
}

private fun shareableUri(context: Context, file: SavedDubFile): Uri {
    val uri = Uri.parse(file.uriString)
    if (uri.scheme == "file") {
        val path = uri.path ?: return uri
        return try {
            FileProvider.getUriForFile(context, context.packageName + ".fileprovider", File(path))
        } catch (e: Exception) {
            uri
        }
    }
    return uri
}

@Composable
fun FilesTab() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var files by remember { mutableStateOf<List<SavedDubFile>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    fun reload() {
        loading = true
        scope.launch {
            val loaded = withContext(Dispatchers.IO) { SavedFiles.list(context) }
            files = loaded
            loading = false
        }
    }

    LaunchedEffect(Unit) { reload() }

    val subtitleBases = remember(files) {
        files.filter { !it.isAudio }
            .map { it.name.substringBeforeLast('.') }
            .toSet()
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { Spacer(Modifier.height(6.dp)) }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr(R.string.saved_files), style = MaterialTheme.typography.titleLarge, color = DP.Text, modifier = Modifier.weight(1f))
                IconButton(onClick = { reload() }) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, tint = DP.Brand)
                }
            }
        }
        if (!loading && files.isEmpty()) {
            item {
                SectionCard(title = tr(R.string.files_empty_title)) {
                    Text(tr(R.string.files_empty_hint), color = DP.TextSecondary, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        items(files, key = { it.uriString }) { file ->
            val base = file.name.substringBeforeLast('.')
            val shareLabel = tr(R.string.files_share)
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = DP.Card),
                shape = RoundedCornerShape(18.dp)
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier.size(46.dp).clip(CircleShape).background(DP.Field),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            if (file.isAudio) Icons.Filled.PlayArrow else Icons.Filled.Refresh,
                            contentDescription = null,
                            tint = DP.Brand
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(file.name, color = DP.Text, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                        Text(
                            "${formatBytes(file.sizeBytes)} · ${formatDate(file.modifiedMs)}",
                            color = DP.TextMuted,
                            style = MaterialTheme.typography.bodySmall
                        )
                        if (file.isAudio && base in subtitleBases) {
                            Text(tr(R.string.files_subtitle), color = DP.Brand, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    if (file.isAudio) {
                        IconButton(onClick = {
                            try {
                                val intent = Intent(Intent.ACTION_VIEW).apply {
                                    setDataAndType(shareableUri(context, file), mimeFor(file.name))
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(intent)
                            } catch (e: Exception) { }
                        }) {
                            Icon(Icons.Filled.PlayArrow, contentDescription = tr(R.string.files_play), tint = DP.Brand)
                        }
                    }
                    IconButton(onClick = {
                        try {
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = mimeFor(file.name)
                                putExtra(Intent.EXTRA_STREAM, shareableUri(context, file))
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(intent, shareLabel))
                        } catch (e: Exception) { }
                    }) {
                        Icon(Icons.Filled.Share, contentDescription = tr(R.string.files_share), tint = DP.TextSecondary)
                    }
                    IconButton(onClick = {
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                try {
                                    val uri = Uri.parse(file.uriString)
                                    if (uri.scheme == "content") {
                                        context.contentResolver.delete(uri, null, null)
                                    } else {
                                        uri.path?.let { File(it).delete() }
                                    }
                                } catch (e: Exception) { }
                            }
                            reload()
                        }
                    }) {
                        Icon(Icons.Filled.Delete, contentDescription = tr(R.string.files_delete), tint = DP.Danger)
                    }
                }
            }
        }
        item { Spacer(Modifier.height(20.dp)) }
    }
}

@Composable
fun SettingsTab(
    settings: Settings,
    updateSettings: ((Settings) -> Settings) -> Unit,
    actions: AppActions
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var keyText by remember(settings.apiKey) { mutableStateOf(settings.apiKey) }
    var showKey by remember { mutableStateOf(false) }
    var showVoicePicker by remember { mutableStateOf(false) }
    var showLanguagePicker by remember { mutableStateOf(false) }
    var showUiPicker by remember { mutableStateOf(false) }
    var showBubbleGuide by remember { mutableStateOf(false) }
    var snapshot by remember { mutableStateOf(UsageSnapshot()) }
    var limitText by remember(settings.dailyTokenLimit) { mutableStateOf(if (settings.dailyTokenLimit > 0) settings.dailyTokenLimit.toString() else "") }
    var shortcutResultRes by remember { mutableStateOf<Int?>(null) }
    val isTranslateModel = LiveModels.isTranslate(settings.translateModel)

    LaunchedEffect(Unit) {
        snapshot = withContext(Dispatchers.IO) { UsageStore.get(context).snapshot() }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item { Spacer(Modifier.height(6.dp)) }
        item {
            SectionCard(title = tr(R.string.section_key)) {
                OutlinedTextField(
                    value = keyText,
                    onValueChange = { value ->
                        keyText = value
                        updateSettings { it.copy(apiKey = value.trim()) }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(tr(R.string.api_key), color = DP.TextMuted) },
                    placeholder = { Text(tr(R.string.api_key_hint), color = DP.TextMuted) },
                    visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showKey = !showKey }) {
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
                Spacer(Modifier.height(6.dp))
                Text(tr(R.string.api_key_help), color = DP.TextMuted, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(10.dp))
                ApiVerifyRow(settings, apiKeyOverride = keyText.trim())
                Spacer(Modifier.height(8.dp))
                Row {
                    OutlinedButton(onClick = { openUrl(context, API_KEY_URL) }) {
                        Text(tr(R.string.get_free_key), color = DP.Brand)
                    }
                    Spacer(Modifier.width(10.dp))
                    TextButton(onClick = {
                        keyText = ""
                        updateSettings { it.copy(apiKey = "") }
                    }) {
                        Text(tr(R.string.clear_key), color = DP.DangerSoft)
                    }
                }
                SwitchRow(
                    label = tr(R.string.save_key_device),
                    hint = tr(R.string.save_key_device_hint),
                    checked = settings.rememberApiKey
                ) { checked -> updateSettings { it.copy(rememberApiKey = checked) } }
            }
        }
        item {
            SectionCard(title = tr(R.string.section_engine)) {
                val uiLanguage = com.qwaicode.dobleparsi.core.Loc.languages.firstOrNull { it.code == settings.uiLang }
                PickerRow(label = tr(R.string.ui_language), value = uiLanguage?.nativeName ?: settings.uiLang) {
                    showUiPicker = true
                }
                Spacer(Modifier.height(10.dp))
                val target = Languages.byCode(settings.targetLang)
                PickerRow(label = tr(R.string.target_lang), value = Languages.displayName(target, settings.uiLang)) {
                    showLanguagePicker = true
                }
                Spacer(Modifier.height(10.dp))
                ModelPickerWithPanel(settings, updateSettings)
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
                    Spacer(Modifier.height(4.dp))
                    Text(tr(R.string.save_mix_original_hint), color = DP.TextMuted, style = MaterialTheme.typography.bodySmall)
                }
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
                if (settings.showBubble && !BubbleArm.canDrawOverlay(context)) {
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
                    SwitchRow(label = tr(R.string.bubble), checked = settings.keepBubble) { checked ->
                        updateSettings { it.copy(keepBubble = checked) }
                    }
                }
            }
        }
        item {
            SectionCard(title = tr(R.string.tokens_today)) {
                val today = snapshot.today
                Row(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(tr(R.string.tokens_today), color = DP.TextMuted, style = MaterialTheme.typography.labelMedium)
                        Text(today.totalTokens.toString(), color = DP.Text, style = MaterialTheme.typography.titleMedium)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(tr(R.string.tokens_sessions), color = DP.TextMuted, style = MaterialTheme.typography.labelMedium)
                        Text("${today.sessions} · ${formatElapsed(today.seconds * 1000L)}", color = DP.Text, style = MaterialTheme.typography.titleMedium)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(tr(R.string.tokens_remaining), color = DP.TextMuted, style = MaterialTheme.typography.labelMedium)
                        val remaining = if (settings.dailyTokenLimit > 0) {
                            maxOf(0, settings.dailyTokenLimit - today.totalTokens.toInt())
                        } else {
                            null
                        }
                        Text(remaining?.toString() ?: "—", color = DP.Text, style = MaterialTheme.typography.titleMedium)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(tr(R.string.tokens_reset_in), color = DP.TextMuted, style = MaterialTheme.typography.labelMedium)
                        Text(formatElapsed(snapshot.resetInMs), color = DP.Text, style = MaterialTheme.typography.titleMedium)
                    }
                }
                if (snapshot.quotaHit || today.quotaHit) {
                    Spacer(Modifier.height(8.dp))
                    Text(tr(R.string.tokens_quota_hit), color = DP.DangerSoft, style = MaterialTheme.typography.bodyMedium)
                }
                Spacer(Modifier.height(12.dp))
                SwitchRow(
                    label = tr(R.string.tokens_limit),
                    hint = tr(R.string.tokens_limit_hint),
                    checked = settings.tokenMonitor
                ) { checked -> updateSettings { it.copy(tokenMonitor = checked) } }
                OutlinedTextField(
                    value = limitText,
                    onValueChange = { value ->
                        val digits = value.filter { it.isDigit() }.take(9)
                        limitText = digits
                        val parsed = digits.toIntOrNull() ?: 0
                        updateSettings { it.copy(dailyTokenLimit = parsed) }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(tr(R.string.tokens_limit), color = DP.TextMuted) },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = DP.Brand,
                        unfocusedBorderColor = DP.BorderSoft,
                        focusedTextColor = DP.Text,
                        unfocusedTextColor = DP.Text,
                        cursorColor = DP.Brand
                    )
                )
                Spacer(Modifier.height(10.dp))
                Text(tr(R.string.tokens_history), color = DP.TextSecondary, style = MaterialTheme.typography.titleSmall)
                snapshot.samples.takeLast(5).asReversed().forEach { sample ->
                    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                        Text(formatDate(sample.at), color = DP.TextMuted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        Text(sample.totalTokens.toString(), color = DP.Text, style = MaterialTheme.typography.bodySmall)
                    }
                }
                Spacer(Modifier.height(6.dp))
                TextButton(onClick = { openUrl(context, USAGE_URL) }) {
                    Text(tr(R.string.tokens_reset_in) + " · ai.dev", color = DP.Brand)
                }
            }
        }
        item {
            SectionCard(title = tr(R.string.section_about)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(
                        painter = painterResource(R.drawable.ic_brand_logo),
                        contentDescription = null,
                        modifier = Modifier.size(56.dp).clip(RoundedCornerShape(14.dp))
                    )
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(tr(R.string.app_name), color = DP.Text, style = MaterialTheme.typography.titleMedium)
                        Text(tr(R.string.app_version), color = DP.TextMuted, style = MaterialTheme.typography.bodySmall)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(tr(R.string.app_tagline), color = DP.TextSecondary, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(4.dp))
                Text(tr(R.string.about_role), color = DP.TextMuted, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(4.dp))
                Text(tr(R.string.about_license), color = DP.TextMuted, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(12.dp))
                Row {
                    OutlinedButton(onClick = { openUrl(context, TELEGRAM_URL) }, modifier = Modifier.weight(1f)) {
                        Text(tr(R.string.about_telegram), color = DP.Brand)
                    }
                    Spacer(Modifier.width(10.dp))
                    OutlinedButton(onClick = { openUrl(context, YOUTUBE_URL) }, modifier = Modifier.weight(1f)) {
                        Text(tr(R.string.about_youtube), color = DP.Brand)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = {
                        val requested = actions.onCreateShortcut()
                        shortcutResultRes = if (requested) R.string.home_shortcut_requested else R.string.home_shortcut_unsupported
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = DP.Brand, contentColor = DP.OnBrand),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(tr(R.string.home_shortcut_title), fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(6.dp))
                Text(tr(R.string.home_shortcut_hint), color = DP.TextMuted, style = MaterialTheme.typography.bodySmall)
                shortcutResultRes?.let { res ->
                    Spacer(Modifier.height(6.dp))
                    Text(tr(res), color = DP.Brand, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item { Spacer(Modifier.height(20.dp)) }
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
    if (showBubbleGuide) {
        BubbleGuideDialog(
            onOpenOverlaySettings = { actions.onOpenOverlaySettings() },
            onOpenAppInfo = { actions.onOpenAppInfo() },
            onDismiss = { showBubbleGuide = false }
        )
    }
}

