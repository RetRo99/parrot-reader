package com.retro99.analytics.implementation

import com.retro99.analytics.api.FileLogger
import com.retro99.analytics.implementation.di.PlatformAnalyticsModule
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSNumber
import kotlin.native.concurrent.TransferMode
import kotlin.native.concurrent.Worker
import kotlin.test.AfterTest
import kotlin.test.assertEquals
import kotlin.test.Test
import kotlin.test.assertTrue

/** The iPhone's own logger, in the simulator's Documents folder, with the real size cap. */
@OptIn(ExperimentalForeignApi::class, kotlin.native.concurrent.ObsoleteWorkersApi::class)
class IosFileLoggerTest {

    private val logger: FileLogger = PlatformAnalyticsModule().provideFileLogger()

    @AfterTest
    fun cleanUp() = logger.clearLogs()

    private fun sizeOf(path: String): Long =
        (NSFileManager.defaultManager.attributesOfItemAtPath(path, null)?.get(NSFileSize) as? NSNumber)?.longLongValue ?: -1L

    private fun startEmpty() {
        logger.clearLogs()
        // A test process on a fresh simulator has no Documents folder yet; an app always has one.
        NSFileManager.defaultManager.createDirectoryAtPath(
            logger.getLogFilePath().substringBeforeLast('/'), withIntermediateDirectories = true, attributes = null, error = null,
        )
    }

    @Test
    fun entriesLoggedFromFourThreadsAtOnceAreAllKept() {
        startEmpty()
        val workers = List(4) { Worker.start() }
        workers.mapIndexed { index, worker ->
            worker.execute(TransferMode.SAFE, { logger to index }) { (log, thread) ->
                repeat(100) { log.log("Thread$thread", "entry $it") }
            }
        }.forEach { it.result }
        workers.forEach { it.requestTermination().result }

        val lines = logger.getLogContents().lines().count { it.contains("] [Thread") }
        println("IosFileLoggerTest: $lines of 400 entries kept")
        assertEquals(400, lines)
    }

    @Test
    fun theLogRotatesOnceItPassesItsCap() {
        startEmpty()
        val megabyte = "x".repeat(1024 * 1024)
        repeat(12) { logger.log("Test", megabyte) }

        val path = logger.getLogFilePath()
        val backup = path.substringBeforeLast('/') + "/" + FileLogger.BACKUP_LOG_FILE_NAME
        val size = sizeOf(path)
        println("IosFileLoggerTest: log $size bytes, backup ${sizeOf(backup)} bytes, cap ${FileLogger.MAX_LOG_SIZE_BYTES}")
        assertTrue(NSFileManager.defaultManager.fileExistsAtPath(backup), "no backup file: the log never rotated")
        assertTrue(size <= FileLogger.MAX_LOG_SIZE_BYTES + 2 * 1024 * 1024, "log is $size bytes, past its cap")
    }
}
