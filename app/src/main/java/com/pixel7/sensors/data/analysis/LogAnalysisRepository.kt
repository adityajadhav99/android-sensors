package com.pixel7.sensors.data.analysis

import android.content.Context
import android.net.Uri
import com.pixel7.sensors.data.logging.LogFileRepository
import com.pixel7.sensors.data.logging.StoredLogFile
import com.pixel7.sensors.domain.analysis.LogAnalysisReport
import com.pixel7.sensors.domain.analysis.LogAnalyticsEngine
import com.pixel7.sensors.domain.analysis.TelemetryLogParser
import java.io.IOException

/**
 * Local-only ContentResolver adapter loading user-selected or recorded .xlsx / .csv
 * files through the pure-Kotlin [TelemetryLogParser] and [LogAnalyticsEngine].
 */
object LogAnalysisRepository {

    fun listRecentLogs(context: Context): List<StoredLogFile> =
        LogFileRepository.listRecentLogs(context)

    @Throws(IOException::class, IllegalArgumentException::class)
    fun loadAndAnalyze(
        context: Context,
        uri: Uri,
        displayNameOverride: String? = null,
    ): LogAnalysisReport {
        val appContext = context.applicationContext
        val resolver = appContext.contentResolver
        val displayName = displayNameOverride?.takeIf { it.isNotBlank() }
            ?: LogFileRepository.queryDisplayName(appContext, uri)

        val parsed = TelemetryLogParser.parse(displayName) {
            resolver.openInputStream(uri)
                ?: throw IOException("Unable to open '$displayName' for reading.")
        }
        return LogAnalyticsEngine.analyze(parsed)
    }
}
