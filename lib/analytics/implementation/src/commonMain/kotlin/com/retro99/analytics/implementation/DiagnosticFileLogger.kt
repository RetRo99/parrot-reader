package com.retro99.analytics.implementation

import com.retro99.analytics.api.SavedLogInfo
import com.retro99.analytics.api.FileLogger
import com.retro99.analytics.api.FileLogger.Companion.BACKUP_LOG_FILE_NAME
import com.retro99.analytics.api.FileLogger.Companion.LOG_FILE_NAME
import com.retro99.analytics.api.FileLogger.Companion.MAX_LOG_SIZE_BYTES
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import okio.FileSystem
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath
import okio.buffer
import okio.use
import kotlin.time.Clock

/**
 * The diagnostic log users share, on Android and iPhone: [LOG_FILE_NAME] in [dir], moved to
 * [BACKUP_LOG_FILE_NAME] once it passes [maxBytes]. Entries are appended under a lock, so two
 * threads logging at once both keep their entry.
 */
class DiagnosticFileLogger(
    dir: Path,
    private val fileSystem: FileSystem,
    /** Told once per run of failed writes; never this logger, so a failing file does not feed itself. */
    private val reportWriteFailure: (Exception) -> Unit,
    private val maxBytes: Long = MAX_LOG_SIZE_BYTES.toLong(),
) : FileLogger {

    private val logFile = dir / LOG_FILE_NAME
    private val backupFile = dir / BACKUP_LOG_FILE_NAME
    private val lock = SynchronizedObject()
    private var lostEntries = 0

    override fun logException(throwable: Throwable, message: String?) {
        val sanitizedThrowable = sanitizeDiagnosticThrowable(throwable)
        val sanitizedMessage = sanitizeDiagnosticMessage(message)
        val logEntry = buildString {
            appendLine("[${diagnosticLogTimestamp()}] ERROR")
            if (!sanitizedMessage.isNullOrEmpty()) {
                appendLine("Message: $sanitizedMessage")
            }
            appendLine("Exception: ${sanitizedThrowable::class.simpleName}: ${sanitizedThrowable.message}")
            appendLine("Stack trace:")
            appendLine(sanitizedThrowable.stackTraceToString())
            appendLine("---")
        }
        append(logEntry)
    }

    override fun log(tag: String, message: String) {
        append("[${diagnosticLogTimestamp()}] [$tag] $message\n")
    }

    override fun getLogFilePath(): String = synchronized(lock) { shareableLogFile().toString() }

    override fun clearLogs(): Unit = synchronized(lock) {
        clearDiagnosticLogFiles(
            paths = listOf(logFile.toString(), backupFile.toString()),
            exists = { path -> fileSystem.exists(path.toPath()) },
            delete = { path -> fileSystem.delete(path.toPath()); true },
        )
    }

    override fun getLogContents(): String = synchronized(lock) {
        val file = shareableLogFile()
        if (!fileSystem.exists(file)) "" else try {
            fileSystem.read(file) { readUtf8() }
        } catch (error: Exception) {
            throw IOException("Diagnostic logs could not be read", error)
        }
    }

    override fun getLogInfo(): SavedLogInfo? = synchronized(lock) {
        val metadata = fileSystem.metadataOrNull(shareableLogFile())
        metadata?.size?.takeIf { it > 0 }?.let { SavedLogInfo(it, metadata.lastModifiedAtMillis) }
    }

    private fun shareableLogFile(): Path =
        if ((fileSystem.metadataOrNull(logFile)?.size ?: 0L) == 0L && (fileSystem.metadataOrNull(backupFile)?.size ?: 0L) > 0L) {
            backupFile
        } else {
            logFile
        }

    private fun append(entry: String) = synchronized(lock) {
        try {
            if ((fileSystem.metadataOrNull(logFile)?.size ?: 0L) > maxBytes) rotate()
            val gap = if (lostEntries > 0) {
                "[${diagnosticLogTimestamp()}] [FileLogger] $lostEntries earlier log entries could not be written\n"
            } else {
                ""
            }
            fileSystem.appendingSink(logFile).buffer().use { it.writeUtf8(gap + entry) }
            lostEntries = 0
        } catch (e: Exception) {
            // Logging must not crash the app. Counted for the gap line, reported once per run of failures.
            if (lostEntries++ == 0) reportWriteFailure(e)
        }
    }

    private fun rotate() {
        try {
            // atomicMove replaces the old backup, which is kept if the move fails.
            fileSystem.atomicMove(logFile, backupFile)
        } catch (_: Exception) {
            // The log must not grow past its limit: without a backup it starts again.
            runCatching { fileSystem.delete(logFile) }
        }
    }
}

/** Local time to the second, "2026-10-25 14:03:07". */
private fun diagnosticLogTimestamp(): String {
    val localDateTime = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
    return "${localDateTime.date} ${localDateTime.hour.toString().padStart(2, '0')}:" +
        "${localDateTime.minute.toString().padStart(2, '0')}:" +
        "${localDateTime.second.toString().padStart(2, '0')}"
}
