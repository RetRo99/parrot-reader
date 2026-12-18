package com.retro99.home.ui.navigation

import com.retro99.base.server.LOCAL_SERVER_ID
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// QA-BUG-0526: a cold start opened "Can't open this book" for a library book deleted from this device.
class LastBookGoneTest {
    @Test
    fun aLibraryBookMissingFromTheLibraryIsGone() {
        assertTrue(lastBookIsGone(LOCAL_SERVER_ID, "deleted", setOf("other")))
        assertTrue(lastBookIsGone(LOCAL_SERVER_ID, "deleted", emptySet()))
    }

    @Test
    fun aLibraryBookStillInTheLibraryIsNotGone() {
        assertFalse(lastBookIsGone(LOCAL_SERVER_ID, "kept", setOf("kept", "other")))
    }

    @Test
    fun aBookOfAnotherServerIsNeverJudgedByThisDevicesLibrary() {
        assertFalse(lastBookIsGone("server", "remote", emptySet()))
    }
}
