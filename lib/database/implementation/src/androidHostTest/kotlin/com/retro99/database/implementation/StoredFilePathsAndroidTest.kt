package com.retro99.database.implementation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Android stores and reads device-file and cover paths exactly as before. */
class StoredFilePathsAndroidTest {

    @Test
    fun androidKeepsPathsAsGiven() {
        assertNull(movableAppHome)
        val path = "/data/user/0/com.retro99.parrot/files/library/b_ebook.epub"
        assertEquals(path, path.toStoredPath())
        assertEquals(path, path.toResolvedPath())
    }
}
