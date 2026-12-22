package com.qwaicode.dobleparsi.core

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.File

data class SavedDubFile(
    val name: String,
    val uriString: String,
    val sizeBytes: Long = 0L,
    val modifiedMs: Long = 0L,
    val isAudio: Boolean = true
)

object SavedFiles {
    private val audioExtensions = setOf("m4a", "mp4", "aac", "wav", "mp3")
    private val subtitleExtensions = setOf("srt", "vtt", "txt")

    fun list(context: Context): List<SavedDubFile> {
        val results = LinkedHashMap<String, SavedDubFile>()
        queryMediaStore(context).forEach { results[it.uriString] = it }
        scanFolder(Output.appFolder(context)).forEach { results[it.uriString] = it }
        return results.values.sortedByDescending { it.modifiedMs }
    }

    private fun queryMediaStore(context: Context): List<SavedDubFile> {
        val out = mutableListOf<SavedDubFile>()
        try {
            val projection = arrayOf(
                MediaStore.Files.FileColumns._ID,
                MediaStore.Files.FileColumns.DISPLAY_NAME,
                MediaStore.Files.FileColumns.SIZE,
                MediaStore.Files.FileColumns.DATE_MODIFIED,
                MediaStore.Files.FileColumns.MIME_TYPE,
                MediaStore.Files.FileColumns.RELATIVE_PATH
            )
            val selection = "${MediaStore.Files.FileColumns.RELATIVE_PATH} LIKE ?"
            val args = arrayOf("%/${Output.FOLDER_NAME}/%")
            context.contentResolver.query(
                MediaStore.Files.getContentUri("external"),
                projection,
                selection,
                args,
                "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                val nameIdx = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
                val modifiedIdx = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_MODIFIED)
                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameIdx) ?: continue
                    val ext = name.substringAfterLast('.', "").lowercase()
                    if (ext !in audioExtensions && ext !in subtitleExtensions) continue
                    val id = cursor.getLong(idIdx)
                    val uri = Uri.withAppendedPath(MediaStore.Files.getContentUri("external"), id.toString())
                    out.add(
                        SavedDubFile(
                            name = name,
                            uriString = uri.toString(),
                            sizeBytes = cursor.getLong(sizeIdx),
                            modifiedMs = cursor.getLong(modifiedIdx) * 1000L,
                            isAudio = ext in audioExtensions
                        )
                    )
                }
            }
        } catch (e: Exception) {
            // MediaStore unavailable: folder scan below still works.
        }
        @Suppress("UNUSED_EXPRESSION")
        Environment.DIRECTORY_DOWNLOADS
        return out
    }

    private fun scanFolder(folder: File): List<SavedDubFile> {
        if (!folder.exists()) return emptyList()
        return folder.walkTopDown()
            .filter { it.isFile }
            .filter { file ->
                val ext = file.extension.lowercase()
                ext in audioExtensions || ext in subtitleExtensions
            }
            .map { file ->
                val ext = file.extension.lowercase()
                SavedDubFile(
                    name = file.name,
                    uriString = Uri.fromFile(file).toString(),
                    sizeBytes = file.length(),
                    modifiedMs = file.lastModified(),
                    isAudio = ext in audioExtensions
                )
            }
            .toList()
    }
}
