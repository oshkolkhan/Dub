package com.darkdub.app.ui

import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.runtime.rememberUpdatedState
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.darkdub.app.R
import com.darkdub.app.core.Languages
import com.darkdub.app.core.Loc
import com.darkdub.app.core.NarratorVoices
import com.darkdub.app.core.Settings
import com.darkdub.app.core.VoiceGender
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

val LocalUiLang = compositionLocalOf { "en" }

@Composable
fun tr(@StringRes resId: Int): String {
    val context = LocalContext.current
    val lang = LocalUiLang.current
    return remember(context, lang, resId) { Loc.string(context, lang, resId) }
}

fun openUrl(context: Context, url: String) {
    try {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    } catch (e: Exception) { }
}

fun formatElapsed(ms: Long): String {
    val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0) {
        String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}

fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    return String.format(Locale.US, "%.1f MB", mb)
}

fun formatDate(ms: Long): String {
    if (ms <= 0) return ""
    return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(ms))
}

@Composable
fun SectionCard(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = DP.Card),
        shape = RoundedCornerShape(20.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = DP.Text
            )
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
fun SliderRow(
    label: String,
    value: Float,
    valueText: String,
    range: ClosedFloatingPointRange<Float> = 0f..1f,
    onValueChange: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = DP.TextSecondary,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelLarge,
                color = DP.Brand
            )
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = DP.Brand,
                activeTrackColor = DP.Brand,
                inactiveTrackColor = DP.BorderSoft
            )
        )
    }
}

@Composable
fun SwitchRow(
    label: String,
    checked: Boolean,
    hint: String? = null,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = DP.Text
            )
            if (!hint.isNullOrBlank()) {
                Text(
                    text = hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = DP.TextMuted
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = DP.OnBrand,
                checkedTrackColor = DP.Brand,
                uncheckedThumbColor = DP.TextMuted,
                uncheckedTrackColor = DP.Field
            )
        )
    }
}

@Composable
fun SegmentedOptions(
    options: List<Pair<String, String>>,
    selectedValue: String,
    onSelect: (String) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.forEach { (value, label) ->
            val selected = value == selectedValue
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (selected) DP.BrandGradient else BrushHolder.fieldBrush())
                    .border(
                        width = 1.dp,
                        color = if (selected) Color.Transparent else DP.BorderSoft,
                        shape = RoundedCornerShape(12.dp)
                    )
                    .clickable { onSelect(value) }
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selected) DP.OnBrand else DP.TextSecondary,
                    maxLines = 2
                )
            }
        }
    }
}

private object BrushHolder {
    @Composable
    fun fieldBrush() = androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(DP.Field, DP.Field))
}

@Composable
fun VerticalAudioFader(
    label: String,
    value: Float,
    onValueChange: (Float) -> Unit
) {
    val level = value.coerceIn(0f, 1f)
    val change by rememberUpdatedState(onValueChange)
    val height = 160.dp
    val thumb = 18.dp
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        // Wide touch area around a thin track. Keys stay constant so a drag is not cancelled mid-way.
        Box(
            modifier = Modifier
                .width(48.dp)
                .height(height)
                .pointerInput(Unit) {
                    val inset = thumb.toPx() / 2f
                    detectTapGestures { offset ->
                        change((1f - (offset.y - inset) / (size.height - 2f * inset)).coerceIn(0f, 1f))
                    }
                }
                .pointerInput(Unit) {
                    val inset = thumb.toPx() / 2f
                    detectDragGestures { event, _ ->
                        event.consume()
                        change((1f - (event.position.y - inset) / (size.height - 2f * inset)).coerceIn(0f, 1f))
                    }
                },
            contentAlignment = Alignment.BottomCenter
        ) {
            Box(
                modifier = Modifier
                    .padding(vertical = thumb / 2)
                    .width(4.dp)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(DP.BorderSoft),
                contentAlignment = Alignment.BottomCenter
            ) {
                Box(Modifier.fillMaxWidth().fillMaxHeight(level).background(DP.BrandGradient))
            }
            Box(
                modifier = Modifier
                    .padding(bottom = (height - thumb) * level)
                    .size(thumb)
                    .clip(CircleShape)
                    .background(DP.Accent)
                    .border(2.dp, DP.OnBrand, CircleShape)
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = DP.TextSecondary,
            maxLines = 1
        )
        Text(
            text = "${(value.coerceIn(0f, 1f) * 100).toInt()}%",
            style = MaterialTheme.typography.labelMedium,
            color = DP.Brand
        )
    }
}

data class PickerItem(val key: String, val label: String, val sublabel: String = "")

@Composable
fun PickerDialog(
    title: String,
    items: List<PickerItem>,
    selectedKey: String?,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(items, query) {
        if (query.isBlank()) items
        else items.filter {
            it.label.contains(query, ignoreCase = true) ||
                it.sublabel.contains(query, ignoreCase = true) ||
                it.key.contains(query, ignoreCase = true)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DP.Card,
        title = { Text(title, color = DP.Text) },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = DP.TextMuted) },
                    placeholder = { Text(tr(R.string.search_languages), color = DP.TextMuted) },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = DP.Brand,
                        unfocusedBorderColor = DP.BorderSoft,
                        focusedTextColor = DP.Text,
                        unfocusedTextColor = DP.Text
                    )
                )
                Spacer(Modifier.height(8.dp))
                LazyColumn(modifier = Modifier.height(360.dp)) {
                    itemsIndexed(filtered) { _, item ->
                        val selected = item.key == selectedKey
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) DP.CardHigh else Color.Transparent)
                                .clickable { onPick(item.key) }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.label, color = DP.Text, style = MaterialTheme.typography.bodyLarge)
                                if (item.sublabel.isNotBlank()) {
                                    Text(item.sublabel, color = DP.TextMuted, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            if (selected) {
                                Icon(Icons.Filled.Check, contentDescription = null, tint = DP.Brand)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(tr(R.string.close_action), color = DP.Brand)
            }
        }
    )
}

@Composable
fun LanguagePickerDialog(
    settings: Settings,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val items = remember(settings.uiLang) {
        Languages.all.map { lang ->
            PickerItem(
                key = lang.code,
                label = Languages.displayName(lang, settings.uiLang),
                sublabel = lang.nativeName
            )
        }
    }
    PickerDialog(
        title = tr(R.string.target_lang),
        items = items,
        selectedKey = settings.targetLang,
        onPick = onPick,
        onDismiss = onDismiss
    )
}

@Composable
fun voiceCategoryRes(category: String): Int = when (category) {
    "tutor" -> R.string.voice_cat_tutor
    "commercial" -> R.string.voice_cat_commercial
    "instructional" -> R.string.voice_cat_instructional
    "podcast" -> R.string.voice_cat_podcast
    "storyteller" -> R.string.voice_cat_storyteller
    "assistant" -> R.string.voice_cat_assistant
    "call_center" -> R.string.voice_cat_call_center
    "concierge" -> R.string.voice_cat_concierge
    "tech_support" -> R.string.voice_cat_tech_support
    "professional" -> R.string.voice_cat_professional
    else -> R.string.voice_cat_assistant
}

@Composable
fun VoicePickerDialog(
    selectedName: String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val items = NarratorVoices.ALL.map { voice ->
        PickerItem(
            key = voice.id,
            label = voice.id,
            sublabel = "${tr(voiceCategoryRes(voice.style))} · " +
                tr(if (voice.gender == VoiceGender.MALE) R.string.voice_gender_male else R.string.voice_gender_female)
        )
    }
    PickerDialog(
        title = tr(R.string.fixed_voice_picker_label),
        items = items,
        selectedKey = selectedName,
        onPick = onPick,
        onDismiss = onDismiss
    )
}

@Composable
fun UiLanguagePickerDialog(
    selectedCode: String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val items = Loc.languages.map { lang ->
        PickerItem(key = lang.code, label = lang.nativeName, sublabel = lang.code)
    }
    PickerDialog(
        title = tr(R.string.ui_language),
        items = items,
        selectedKey = selectedCode,
        onPick = onPick,
        onDismiss = onDismiss
    )
}

@Composable
fun CloseIconButton(onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(Icons.Filled.Close, contentDescription = null, tint = DP.TextSecondary)
    }
}
