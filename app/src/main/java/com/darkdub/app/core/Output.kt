package com.darkdub.app.core

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class PendingFile(val uri: Uri, val descriptor: ParcelFileDescriptor)

object Output {
    private const val BRAND = "Darkdub"

    private val ILLEGAL = Regex("[\\x00-\\x1f\\x7f<>:\"/\\\\|?*]")
    private val NOTIFICATION_PREFIX = Regex("^\\(\\s*\\d+\\s*\\)\\s*")
    private val LEADING_JUNK = Regex("^[▶►▷•\\s]+")
    private val BRAND_SPLIT = Regex("\\s+[-|–—·•]\\s+")

    private val KNOWN_BRANDS: Set<String> = setOf(
        "youtube", "youtubemusic", "netflix", "vimeo", "twitch", "dailymotion",
        "aparat", "آپارات", "namava", "نماوا", "filimo", "فیلمو", "telewebion",
        "تلوبیون", "primevideo", "disneyplus", "hulu", "hbomax", "appletv",
        "spotify", "soundcloud", "bilibili", "rutube", "odysee", "rumble",
        "coursera", "udemy", "edx", "linkedin", "facebook", "instagram",
        "tiktok", "twitter", "reddit", "telegram", "zoom", "teams", "meet",
        "ted", "bbc", "cnn", "aljazeera", "euronews", "chrome", "firefox"
    )

    private fun relativePath(folder: String): String =
        "${Environment.DIRECTORY_DOWNLOADS}/$BRAND/$folder/"

    private fun normalizeBrand(value: String): String =
        value.lowercase(Locale.ROOT)
            .replace(Regex("[\\s._]+"), "")
            .replace(Regex("[™®]"), "")

    private fun insert(context: Context, folder: String, displayName: String, mime: String): Uri? {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, displayName)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, relativePath(folder))
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        return context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
    }

    fun createAudio(context: Context, baseName: String): PendingFile? {
        val uri = try {
            insert(context, baseName, "$baseName.m4a", "audio/mp4")
        } catch (e: Exception) {
            null
        } ?: return null
        val descriptor = try {
            context.contentResolver.openFileDescriptor(uri, "rw")
        } catch (e: Exception) {
            null
        }
        if (descriptor == null) {
            discard(context, uri)
            return null
        }
        return PendingFile(uri, descriptor)
    }

    fun discard(context: Context, uri: Uri) {
        try {
            context.contentResolver.delete(uri, null, null)
        } catch (e: Exception) {
        }
    }

    fun publish(context: Context, uri: Uri): Boolean {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.IS_PENDING, 0)
        }
        return try {
            context.contentResolver.update(uri, values, null, null) > 0
        } catch (e: Exception) {
            false
        }
    }

    fun rename(context: Context, uri: Uri, newFolder: String, newFileName: String): Boolean {
        val resolver = context.contentResolver
        val both = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, newFileName)
            put(MediaStore.Downloads.RELATIVE_PATH, relativePath(newFolder))
        }
        val updatedBoth = try {
            resolver.update(uri, both, null, null) > 0
        } catch (e: Exception) {
            false
        }
        if (updatedBoth) return true
        val pathOnly = ContentValues().apply {
            put(MediaStore.Downloads.RELATIVE_PATH, relativePath(newFolder))
        }
        val nameOnly = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, newFileName)
        }
        val pathOk = try {
            resolver.update(uri, pathOnly, null, null) > 0
        } catch (e: Exception) {
            false
        }
        val nameOk = try {
            resolver.update(uri, nameOnly, null, null) > 0
        } catch (e: Exception) {
            false
        }
        return pathOk || nameOk
    }

    fun writeText(context: Context, folder: String, displayName: String, mime: String, body: String): Uri? {
        val uri = try {
            insert(context, folder, displayName, mime)
        } catch (e: Exception) {
            null
        } ?: return null
        val stream = try {
            context.contentResolver.openOutputStream(uri, "w")
        } catch (e: Exception) {
            null
        }
        if (stream == null) {
            discard(context, uri)
            return null
        }
        try {
            stream.use { out ->
                out.write(body.toByteArray(Charsets.UTF_8))
                out.flush()
            }
        } catch (e: Exception) {
            discard(context, uri)
            return null
        }
        return if (publish(context, uri)) {
            uri
        } else {
            discard(context, uri)
            null
        }
    }

    fun cleanTitle(title: String?): String {
        var result = LEADING_JUNK.replace(
            NOTIFICATION_PREFIX.replace(title?.trim().orEmpty(), ""),
            ""
        )
        repeat(2) {
            val parts = BRAND_SPLIT.split(result)
            if (parts.size >= 2) {
                val first = parts[0].trim()
                if (first.length in 1..32 && KNOWN_BRANDS.contains(normalizeBrand(first))) {
                    result = parts.drop(1).joinToString(" - ").trim()
                }
            }
        }
        result = ILLEGAL.replace(result, " ")
        result = Regex("\\s+").replace(result, " ").trim()
        result = result.trimEnd('.')
        if (result.length > 90) {
            result = result.take(90).trim()
        }
        return result
    }

    fun isFallbackName(name: String): Boolean =
        Regex("\\s\\d{4}-\\d{2}-\\d{2} \\d{2}-\\d{2}$").containsMatchIn(name)

    fun timestampTag(): String =
        SimpleDateFormat("yyyy-MM-dd HH-mm", Locale.US).format(Date())

    fun sessionName(title: String?, fallbackTitle: String?, fallbackLabel: String): String {
        val cleaned = cleanTitle(title)
        if (cleaned.isNotEmpty()) return cleaned
        val fallbackCleaned = cleanTitle(fallbackTitle)
        val base = if (fallbackCleaned.isNotEmpty()) fallbackCleaned else fallbackLabel
        return "$base ${timestampTag()}"
    }
}
