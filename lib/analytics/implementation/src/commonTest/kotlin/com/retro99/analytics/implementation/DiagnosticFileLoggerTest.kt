package com.retro99.analytics.implementation

import com.retro99.base.file.systemFileSystem
import com.retro99.analytics.api.FileLogger
import okio.FileSystem
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertNull

class DiagnosticFileLoggerTest {

    private val fileSystem = systemFileSystem
    private val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "file-logger-${Random.nextLong().toULong()}"
    private val failures = mutableListOf<Exception>()
    private val logger = logger()

    private fun logger(maxBytes: Long = FileLogger.MAX_LOG_SIZE_BYTES.toLong()) =
        DiagnosticFileLogger(dir.also { fileSystem.createDirectories(it) }, fileSystem, { failures += it }, maxBytes)

    @AfterTest
    fun cleanUp() {
        fileSystem.deleteRecursively(dir)
    }

    @Test
    fun entriesKeepTheirFormatAndTheFileItsName() {
        logger.log("Test", "hello")
        logger.logException(IllegalStateException("broken"), "while testing")

        assertEquals((dir / "parrot_logs.txt").toString(), logger.getLogFilePath())
        val lines = logger.getLogContents().lines()
        val stamp = "\\[\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}\\]"
        assertTrue(Regex("$stamp \\[Test\\] hello").matches(lines[0]), lines[0])
        assertTrue(Regex("$stamp ERROR").matches(lines[1]), lines[1])
        // Free-form text and exception messages never reach the file (DiagnosticPayloadSanitizer).
        assertEquals("Message: Handled failure; free-form context omitted", lines[2])
        assertEquals("Exception: SanitizedDiagnosticException: Handled failure (IllegalStateException)", lines[3])
        assertEquals("Stack trace:", lines[4])
        assertEquals("---", lines.dropLast(1).last())
    }

    @Test
    fun theLogMovesToTheBackupOncePastItsCap() {
        val small = logger(maxBytes = 100)
        repeat(3) { small.log("Test", "a".repeat(60)) }

        val backup = dir / FileLogger.BACKUP_LOG_FILE_NAME
        assertTrue(fileSystem.exists(backup))
        assertEquals(1, small.getLogContents().lines().count { it.isNotEmpty() })
        assertEquals(2, fileSystem.read(backup) { readUtf8() }.lines().count { it.isNotEmpty() })

        small.clearLogs()
        assertFalse(fileSystem.exists(backup))
        assertEquals("", small.getLogContents())
    }

    @Test
    fun logInfoDescribesTheShareableContentsAndDisappearsOnClear() {
        assertNull(logger.getLogInfo())
        logger.log("Test", "Text with accents: čž")
        val current = dir / FileLogger.LOG_FILE_NAME
        val backup = dir / FileLogger.BACKUP_LOG_FILE_NAME
        fileSystem.atomicMove(current, backup)

        assertEquals(backup.toString(), logger.getLogFilePath())
        assertEquals(logger.getLogContents().encodeToByteArray().size.toLong(), logger.getLogInfo()?.sizeBytes)
        assertEquals(fileSystem.metadata(backup).lastModifiedAtMillis, logger.getLogInfo()?.lastSavedAtMillis)

        logger.clearLogs()
        assertNull(logger.getLogInfo())
    }

    @Test
    fun aRunOfFailedWritesIsReportedOnceAndTheNextWriteSaysHowManyEntriesWereLost() {
        // A folder where the log file belongs makes every write fail.
        val blocker = dir / FileLogger.LOG_FILE_NAME
        fileSystem.createDirectory(blocker)

        logger.log("Test", "first")
        logger.log("Test", "second")
        assertEquals(1, failures.size)

        fileSystem.delete(blocker)
        logger.log("Test", "third")
        logger.log("Test", "fourth")

        val contents = logger.getLogContents()
        assertTrue(contents.contains("[FileLogger] 2 earlier log entries could not be written"))
        assertTrue(contents.contains("[Test] third"))
        assertTrue(contents.contains("[Test] fourth"))
        assertFalse(contents.contains("[Test] first"))
        assertEquals(1, Regex("could not be written").findAll(contents).count())
    }

    @Test
    fun aNewRunOfFailuresAfterASuccessfulWriteIsReportedAgain() {
        val logFile = dir / FileLogger.LOG_FILE_NAME
        fileSystem.createDirectory(logFile)
        logger.log("Test", "lost")
        fileSystem.delete(logFile)
        logger.log("Test", "written")

        fileSystem.delete(logFile)
        fileSystem.createDirectory(logFile)
        logger.log("Test", "lost again")

        assertEquals(2, failures.size)
    }
}
