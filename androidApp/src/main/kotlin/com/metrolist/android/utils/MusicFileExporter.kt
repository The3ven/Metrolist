package com.metrolist.android.utils

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.core.net.toUri
import com.metrolist.android.playback.AudioCacheManager
import com.metrolist.shared.deviceconnect.DeviceConnectManager
import com.metrolist.shared.model.SongItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

/**
 * Exports downloaded or received tracks to the device's public Music/Metrolist
 * folder so they show up as normal audio files.
 *
 * Ported from the v13 fork's MusicFileExporter.
 */
object MusicFileExporter {
    private const val TAG = "MusicFileExporter"
    private const val SUBFOLDER = "Metrolist"

    /**
     * Export one downloaded song to Music/Metrolist/.
     * @return the exported file name, or null when the song has no usable downloaded audio.
     */
    suspend fun export(
        context: Context,
        song: SongItem,
        cacheManager: AudioCacheManager,
    ): String? =
        withContext(Dispatchers.IO) {
            try {
                val resource = cacheManager.getCachedPlaybackResource(song, touch = false) ?: return@withContext null
                val sourceUri = resource.url.toUri()
                if (sourceUri.scheme != "file" && sourceUri.scheme != "content") {
                    Log.w(TAG, "Unsupported source scheme ${sourceUri.scheme} for ${song.id}")
                    return@withContext null
                }
                val artist = song.artists.joinToString(", ") { it.name }.ifEmpty { "Unknown Artist" }
                val filename = sanitizeFilename("$artist - ${song.title}") + ".m4a"
                writeToMusicFolder(context, filename, "audio/mp4") { out -> copyAudio(context, sourceUri, out) }
                Log.i(TAG, "Exported '$filename' to Music/$SUBFOLDER/")
                filename
            } catch (e: Exception) {
                Log.e(TAG, "Failed to export song ${song.id}", e)
                null
            }
        }

    /** Saves a file received from another paired app into Music/Metrolist/. */
    suspend fun saveReceived(
        context: Context,
        file: DeviceConnectManager.SharedFile,
    ): String? =
        withContext(Dispatchers.IO) {
            try {
                val filename = sanitizeFilename("${file.artist} - ${file.title}") + ".m4a"
                writeToMusicFolder(context, filename, file.mimeType.takeIf { it.startsWith("audio/") } ?: "audio/mp4") {
                    it.write(file.bytes)
                }
                Log.i(TAG, "Saved received '$filename' to Music/$SUBFOLDER/")
                filename
            } catch (e: Exception) {
                Log.e(TAG, "Failed to save received file ${file.songId}", e)
                null
            }
        }

    private fun writeToMusicFolder(
        context: Context,
        filename: String,
        mimeType: String,
        write: (OutputStream) -> Unit,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            exportViaMediaStore(context, filename, mimeType, write)
        } else {
            exportViaDirectFile(filename, write)
        }
    }

    /** Write via MediaStore (API 29+, no storage permission needed). */
    private fun exportViaMediaStore(
        context: Context,
        filename: String,
        mimeType: String,
        write: (OutputStream) -> Unit,
    ) {
        val resolver = context.contentResolver
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI

        // Overwrite any existing file of the same name in our subfolder.
        val existingUri =
            resolver
                .query(
                    collection,
                    arrayOf(MediaStore.Audio.Media._ID),
                    "${MediaStore.Audio.Media.DISPLAY_NAME} = ? AND ${MediaStore.Audio.Media.RELATIVE_PATH} = ?",
                    arrayOf(filename, "Music/$SUBFOLDER/"),
                    null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        ContentUris.withAppendedId(
                            collection,
                            cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)),
                        )
                    } else {
                        null
                    }
                }
        if (existingUri != null) resolver.delete(existingUri, null, null)

        val values =
            ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, filename)
                put(MediaStore.Audio.Media.MIME_TYPE, mimeType)
                put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/$SUBFOLDER")
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
        val uri = resolver.insert(collection, values) ?: error("MediaStore insert returned null URI")

        try {
            resolver.openOutputStream(uri)?.use(write) ?: error("Failed to open output stream for $uri")
            resolver.update(uri, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    /** Write directly to external storage (pre-Q; requires WRITE_EXTERNAL_STORAGE). */
    @Suppress("DEPRECATION")
    private fun exportViaDirectFile(
        filename: String,
        write: (OutputStream) -> Unit,
    ) {
        val musicDir =
            File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
                SUBFOLDER,
            )
        musicDir.mkdirs()
        FileOutputStream(File(musicDir, filename)).use(write)
    }

    private fun copyAudio(
        context: Context,
        sourceUri: Uri,
        outputStream: OutputStream,
    ) {
        context.contentResolver.openInputStream(sourceUri)?.use { input ->
            input.copyTo(outputStream, 8192)
        } ?: error("Failed to open input stream for $sourceUri")
    }

    private fun sanitizeFilename(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().take(200)
}
