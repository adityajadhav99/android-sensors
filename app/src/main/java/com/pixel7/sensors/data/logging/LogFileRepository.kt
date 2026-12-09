package com.pixel7.sensors.data.logging

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.pixel7.sensors.domain.logging.LogFileFormat
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.OutputStream

data class PendingLogFile(
    val uri: Uri,
    val displayName: String,
    val relativePath: String,
    val outputStream: OutputStream,
)

data class StoredLogFile(
    val uri: Uri,
    val displayName: String,
    val relativePath: String,
    val sizeBytes: Long,
    val modifiedEpochSec: Long,
    val mimeType: String,
)

/**
 * Local-only MediaStore & Storage Access Framework helper for Pixel 7 XLSX & CSV telemetry logs.
 * Requires ZERO broad storage permissions on Android 13+ (API 33+).
 */
object LogFileRepository {

    const val RELATIVE_SUBDIR: String = "Pixel7Cockpit"
    private const val STREAM_BUFFER_BYTES = 64 * 1024

    @Throws(IOException::class)
    fun openPendingLogFile(
        context: Context,
        fileName: String,
        mimeType: String,
    ): PendingLogFile {
        val appContext = context.applicationContext
        val resolver = appContext.contentResolver
        val relativePath = "${Environment.DIRECTORY_DOWNLOADS}/$RELATIVE_SUBDIR"

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }

        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Unable to create log file in Downloads/$RELATIVE_SUBDIR")

        return try {
            val rawStream = resolver.openOutputStream(uri, "w")
                ?: throw IOException("Unable to open output stream for $fileName")
            PendingLogFile(
                uri = uri,
                displayName = fileName,
                relativePath = relativePath,
                outputStream = BufferedOutputStream(rawStream, STREAM_BUFFER_BYTES),
            )
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            if (t is IOException) throw t
            throw IOException("Failed to initialize log stream: ${t.message}", t)
        }
    }

    @Throws(IOException::class)
    fun openPendingCsvFile(context: Context, fileName: String): PendingLogFile =
        openPendingLogFile(context, fileName, LogFileFormat.CSV.mimeType)

    fun finalizePendingFile(context: Context, uri: Uri) {
        val resolver = context.applicationContext.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        runCatching {
            resolver.update(uri, values, null, null)
        }
    }

    fun deletePendingFile(context: Context, uri: Uri) {
        runCatching {
            context.applicationContext.contentResolver.delete(uri, null, null)
        }
    }

    @Throws(IOException::class)
    fun copyUriToDestination(context: Context, sourceUri: Uri, destUri: Uri): Long {
        val resolver = context.applicationContext.contentResolver
        val input = resolver.openInputStream(sourceUri)
            ?: throw IOException("Unable to read recorded log file")
        input.use { src ->
            val output = resolver.openOutputStream(destUri, "wt")
                ?: throw IOException("Unable to open destination file for Save As")
            output.use { dst ->
                return src.copyTo(dst)
            }
        }
    }

    fun listRecentLogs(context: Context, limit: Int = 25): List<StoredLogFile> {
        val resolver = context.applicationContext.contentResolver
        val projection = arrayOf(
            MediaStore.Downloads._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.MIME_TYPE,
        )
        val selection =
            "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? AND " +
                "${MediaStore.MediaColumns.IS_PENDING} = 0 AND " +
                "(${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ? OR ${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?)"
        val selectionArgs = arrayOf("%$RELATIVE_SUBDIR%", "%.xlsx", "%.csv")
        val sortOrder = "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"

        val items = ArrayList<StoredLogFile>()
        runCatching {
            resolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                sortOrder,
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val pathCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.RELATIVE_PATH)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val modCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)

                while (cursor.moveToNext() && items.size < limit) {
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol) ?: continue
                    val relPath = cursor.getString(pathCol) ?: "${Environment.DIRECTORY_DOWNLOADS}/$RELATIVE_SUBDIR"
                    val size = cursor.getLong(sizeCol)
                    val modified = cursor.getLong(modCol)
                    val mime = cursor.getString(mimeCol) ?: inferMimeType(name)
                    items.add(
                        StoredLogFile(
                            uri = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id),
                            displayName = name,
                            relativePath = relPath.trimEnd('/'),
                            sizeBytes = size,
                            modifiedEpochSec = modified,
                            mimeType = mime,
                        ),
                    )
                }
            }
        }
        return items
    }

    fun queryDisplayName(context: Context, uri: Uri): String {
        val resolver = context.applicationContext.contentResolver
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = c.getString(idx)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "sensor_log"
    }

    fun buildShareIntent(
        context: Context,
        contentUri: Uri,
        displayName: String,
        mimeType: String = inferMimeType(displayName),
    ): Intent {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, contentUri)
            putExtra(Intent.EXTRA_SUBJECT, displayName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(sendIntent, "Share $displayName")
    }

    private fun inferMimeType(fileName: String): String =
        if (fileName.endsWith(".xlsx", ignoreCase = true)) {
            LogFileFormat.XLSX.mimeType
        } else {
            LogFileFormat.CSV.mimeType
        }
}
