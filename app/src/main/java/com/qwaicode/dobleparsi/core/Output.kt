package com.qwaicode.dobleparsi.core

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

object Output {
    const val FOLDER_NAME = "AIGolden"
    private const val RELATIVE_PATH = "${Environment.DIRECTORY_DOWNLOADS}/$FOLDER_NAME"

    fun appFolder(context: Context): File =
        File(context.getExternalFilesDir(null) ?: context.filesDir, FOLDER_NAME).apply { mkdirs() }

    fun publishAudio(context: Context, source: File, fileName: String): Uri? {
        publishToDownloads(context, source, fileName, "audio/mp4")?.let { return it }
        val dest = File(appFolder(context), fileName)
        return try {
            source.inputStream().use { input -> dest.outputStream().use { input.copyTo(it) } }
            Uri.fromFile(dest)
        } catch (e: Exception) {
            null
        }
    }

    fun publishText(context: Context, text: String, fileName: String, mimeType: String): Uri? {
        val tmp = File(context.cacheDir, fileName)
        try {
            tmp.writeText(text)
        } catch (e: Exception) {
            return null
        }
        publishToDownloads(context, tmp, fileName, mimeType)?.let { return it }
        val dest = File(appFolder(context), fileName)
        return try {
            tmp.inputStream().use { input -> dest.outputStream().use { input.copyTo(it) } }
            Uri.fromFile(dest)
        } catch (e: Exception) {
            null
        } finally {
            tmp.delete()
        }
    }

    private fun publishToDownloads(context: Context, source: File, fileName: String, mimeType: String): Uri? {
        return try {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, RELATIVE_PATH)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(source).use { input -> input.copyTo(out) }
            } ?: return null
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            uri
        } catch (e: Exception) {
            null
        }
    }

    fun sanitizeBaseName(raw: String): String {
        val cleaned = raw.lowercase()
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .uppercase()
            .take(48)
        return cleaned.ifEmpty { "LiveDub" }
    }

    fun sessionBaseName(mediaTitle: String?, useOriginalFilename: Boolean, timestamp: String): String {
        return if (useOriginalFilename && !mediaTitle.isNullOrBlank()) {
            val slug = sanitizeBaseName(mediaTitle)
            if (slug == "LIVEDUB") "LiveDub_$timestamp" else "${slug}_$timestamp"
        } else {
            "LiveDub_$timestamp"
        }
    }
}
