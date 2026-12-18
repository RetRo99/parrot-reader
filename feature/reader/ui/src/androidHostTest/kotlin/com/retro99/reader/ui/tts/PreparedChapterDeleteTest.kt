package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

/**
 * The designer's answer 8: "Delete from this phone" removes only the local copy, so Parrot
 * Cloud keeps its copy for other devices; "Delete everywhere" is today's delete.
 */
class PreparedChapterDeleteTest {

    @Test fun `delete from this phone removes the local copy and asks Parrot Cloud for nothing`() = runTest {
        val calls = mutableListOf<String>()

        deletePreparedChapterAudio(
            everywhere = false,
            deleteLocal = { calls += "local" },
            deleteCloudCopy = { calls += "cloud" },
        )

        assertEquals(listOf("local"), calls)
    }

    @Test fun `delete everywhere removes the local copy, then the one in Parrot Cloud`() = runTest {
        val calls = mutableListOf<String>()

        deletePreparedChapterAudio(
            everywhere = true,
            deleteLocal = { calls += "local" },
            deleteCloudCopy = { calls += "cloud" },
        )

        assertEquals(listOf("local", "cloud"), calls)
    }

    @Test fun `a failed local delete still removes the cloud copy when everywhere was asked`() = runTest {
        val calls = mutableListOf<String>()

        deletePreparedChapterAudio(
            everywhere = true,
            deleteLocal = { error("disk") },
            deleteCloudCopy = { calls += "cloud" },
            log = { _, _ -> calls += "logged" },
        )

        assertEquals(listOf("logged", "cloud"), calls)
    }
}
