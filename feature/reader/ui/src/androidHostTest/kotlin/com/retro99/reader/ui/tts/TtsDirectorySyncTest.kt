package com.retro99.reader.ui.tts

import okio.Path.Companion.toOkioPath
import java.nio.file.Files
import kotlin.test.Test

class TtsDirectorySyncTest {
    // The rename journal's durability depends on this: the real sync must open a directory, not throw (and be swallowed).
    @Test
    fun `the real directory sync opens and syncs a directory without throwing`() {
        val directory = Files.createTempDirectory("tts-dir-sync").toFile()
        try {
            flushDirectory(directory.toOkioPath())
        } finally {
            directory.deleteRecursively()
        }
    }
}
