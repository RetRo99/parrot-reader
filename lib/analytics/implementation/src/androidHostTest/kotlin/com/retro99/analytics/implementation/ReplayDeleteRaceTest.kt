package com.retro99.analytics.implementation

import java.io.File
import java.nio.file.Files.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertTrue

/** A late delete that listed the folder after an opt-in and a new frame must spare that frame (flaky ReplayOptOutRaceTest, 2026-11-24). */
class ReplayDeleteRaceTest {
    @Test
    fun aDeleteDescheduledBeforeListingKeepsAFrameRecordedAfterTheOptIn() {
        val dir = createTempDirectory("ph-race").toFile()
        val frame = File(dir, "new-frame")
        optedInSince.set(Long.MAX_VALUE) // the opt-out's drop
        // The delete thread has started but not listed yet; meanwhile the user opts in and a frame is written.
        val racing = object : File(dir.path) {
            override fun listFiles(): Array<File>? {
                cancelPendingReplayDrop()
                frame.writeText("x")
                frame.setLastModified(optedInSince.get())
                return super.listFiles()
            }
        }
        deleteFiles(listOf(racing), "test", {})
        assertTrue(frame.exists(), "the late delete removed a frame recorded after the opt-in")
        dir.deleteRecursively()
    }
}
