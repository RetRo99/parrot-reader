package com.retro99.cloudaccount.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CloudPendingChangesTest {
    @Test
    fun `only supported cloud entities count as unsynced changes`() {
        listOf(
            "reading_position",
            "reading_session",
            "library_book",
            "book_link",
            "book_link_decision",
            "reader_settings",
        ).forEach {
            assertTrue(isCloudMutation(it))
        }
        listOf("bookmark", "collection", "unknown").forEach {
            assertFalse(isCloudMutation(it))
        }
    }

    @Test
    fun `prepare activity never warns at sign-out`() {
        // Losing it costs at most one night of preparing (docs/prepare-smart-plan.md).
        assertFalse(isCloudMutation("prepare_activity"))
        assertEquals(null, "prepare_activity".pendingChangeKind())
    }
}
