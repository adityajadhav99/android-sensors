package com.pixel7.sensors.data.logging

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.OutputStream

data class PendingLogFile(
    val uri: Uri,
    val displayName: String,
    val relativePath: String,
    val outputStream: OutputStream,
)

/**
 * Local-only MediaStore & Storage Access Framework helper for Pixel 7 CSV telemetry logs.
 * Requires ZERO broad storage permissions on Android 13+ (API 33+).
 */
object LogFileRepository {

    const val RELATIVE_SUBDIR: String = "Pixel7Cockpit"
    private const val STREAM_BUFFER_BYTES = 64 * 1024

    @Throws(IOException::class)
    fun openPendingCsvFile(context: Context, fileName: String): PendingLogFile {
        val appContext = context.applicationContext
        val resolver = appContext.contentResolver
        val relativePath = "${Environment.DIRECTORY_DOWNLOADS}/$RELATIVE_SUBDIR"

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, "text/csv")
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }

        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Unable to create CSV log file in Downloads/$RELATIVE_SUBDIR")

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
            throw IOException("Failed to initialize CSV stream: ${t.message}", t)
        }
    }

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
            ?: throw IOException("Unable to read recorded CSV file")
        input.use { src ->
            val output = resolver.openOutputStream(destUri, "wt")
                ?: throw IOException("Unable to open destination file for Save As")
            output.use { dst ->
                return src.copyTo(dst)
            }
        }
    }

    fun buildShareIntent(context: Context, contentUri: Uri, displayName: String): Intent {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_STREAM, contentUri)
            putExtra(Intent.EXTRA_SUBJECT, displayName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(sendIntent, "Share $displayName")
    }
}
