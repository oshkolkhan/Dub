package com.darkdub.app.core

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.StringWriter
import java.util.Locale

data class SavedDubFile(
    val id: Long,
    val uri: Uri,
    val displayName: String,
    val folder: String,
    val sizeBytes: Long,
    val modifiedMs: Long,
    val mimeType: String
)

object SavedFiles {
    private val FOLDER_MARKER: String = "${Environment.DIRECTORY_DOWNLOADS}/Darkdub/"

    fun list(context: Context): List<SavedDubFile> {
        val out = ArrayList<SavedDubFile>()
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Downloads._ID,
            MediaStore.Downloads.DISPLAY_NAME,
            MediaStore.Downloads.RELATIVE_PATH,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Downloads.DATE_MODIFIED,
            MediaStore.Downloads.MIME_TYPE
        )
        val cursor = try {
            context.contentResolver.query(
                collection,
                projection,
                "relative_path LIKE ? AND is_pending = 0",
                arrayOf("%$FOLDER_MARKER%"),
                "date_modified DESC"
            )
        } catch (e: Exception) {
            return out
        } ?: return out
        cursor.use {
            val idIdx = it.getColumnIndexOrThrow(MediaStore.Downloads._ID)
            val nameIdx = it.getColumnIndexOrThrow(MediaStore.Downloads.DISPLAY_NAME)
            val pathIdx = it.getColumnIndexOrThrow(MediaStore.Downloads.RELATIVE_PATH)
            val sizeIdx = it.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
            val modifiedIdx = it.getColumnIndexOrThrow(MediaStore.Downloads.DATE_MODIFIED)
            val mimeIdx = it.getColumnIndexOrThrow(MediaStore.Downloads.MIME_TYPE)
            while (it.moveToNext()) {
                val name = it.getString(nameIdx) ?: continue
                val relativePath = it.getString(pathIdx) ?: ""
                val folder = relativePath.substringAfter(FOLDER_MARKER, "").trimEnd('/')
                val id = it.getLong(idIdx)
                out.add(
                    SavedDubFile(
                        id = id,
                        uri = ContentUris.withAppendedId(collection, id),
                        displayName = name,
                        folder = folder,
                        sizeBytes = it.getLong(sizeIdx),
                        modifiedMs = it.getLong(modifiedIdx),
                        mimeType = it.getString(mimeIdx) ?: ""
                    )
                )
            }
        }
        return out
    }

    fun delete(context: Context, uri: Uri): Boolean =
        try {
            context.contentResolver.delete(uri, null, null) > 0
        } catch (e: Exception) {
            false
        }

    fun formatSize(bytes: Long, uiLang: String): String {
        if (bytes < 1024) {
            return "${LocaleFormat.number(bytes, uiLang)} B"
        }
        val kb = bytes / 1024
        return if (kb >= 1024) {
            String.format(Loc.locale(uiLang), "%.1f", bytes.toDouble() / 1048576.0) + " MB"
        } else {
            "${LocaleFormat.number(kb, uiLang)} KB"
        }
    }

    fun readText(context: Context, uri: Uri): String {
        return try {
            val stream = context.contentResolver.openInputStream(uri) ?: return ""
            val reader = BufferedReader(InputStreamReader(stream, Charsets.UTF_8), 8192)
            val writer = StringWriter()
            val buffer = CharArray(8192)
            reader.use {
                var read = it.read(buffer)
                while (read >= 0) {
                    writer.write(buffer, 0, read)
                    read = it.read(buffer)
                }
            }
            writer.toString()
        } catch (e: Exception) {
            ""
        }
    }
}
