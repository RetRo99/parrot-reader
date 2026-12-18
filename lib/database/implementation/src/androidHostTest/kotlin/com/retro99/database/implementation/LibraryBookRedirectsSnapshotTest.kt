package com.retro99.database.implementation

import com.retro99.database.api.library.LibraryBookRedirects
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** QA-BUG-1117: redirects and deleted ids are one value, so a reader taking a snapshot sees both from the same moment. */
class LibraryBookRedirectsSnapshotTest {
    @BeforeTest @AfterTest
    fun reset() = LibraryBookRedirects.clear()

    @Test
    fun `tens of thousands of pulled tombstones are recorded quickly and stay correct`() {
        val time = kotlin.time.measureTime {
            for (i in 0 until 50_000) LibraryBookRedirects.recordDeleted("t$i", persisted = i % 2 == 0)
        }
        LibraryBookRedirects.forgetDeleted("t7")
        LibraryBookRedirects.recordDeleted("t8", persisted = false)

        assertTrue(time < kotlin.time.Duration.parse("10s"), "took $time")
        assertTrue(LibraryBookRedirects.wasDeleted("t0") && LibraryBookRedirects.wasDeleted("t49999"))
        assertFalse(LibraryBookRedirects.wasDeleted("t7"))
        assertTrue(LibraryBookRedirects.wasDeleted("t8"))
        LibraryBookRedirects.endAccountSession("p")
        LibraryBookRedirects.openProfile("p", listOf("keep"))
        LibraryBookRedirects.recordDeleted("hard")
        LibraryBookRedirects.endAccountSession("p")
        assertTrue(LibraryBookRedirects.wasDeleted("keep"))
        assertFalse(LibraryBookRedirects.wasDeleted("hard"))
    }

    @Test
    fun `a snapshot is not changed by later records`() {
        val before = LibraryBookRedirects.snapshot()

        LibraryBookRedirects.record("a", "b")
        LibraryBookRedirects.recordDeleted("c")

        assertNull(before.target("a"))
        assertFalse(before.wasDeleted("c"))
        val after = LibraryBookRedirects.snapshot()
        assertEquals("b", after.target("a"))
        assertTrue(after.wasDeleted("c"))
    }

    @Test
    fun `a snapshot holds a redirect and a deleted id together`() {
        LibraryBookRedirects.record("a", "b")
        LibraryBookRedirects.recordDeleted("b")

        val s = LibraryBookRedirects.snapshot()

        assertEquals("b", s.target("a"))
        assertTrue(s.wasDeleted("b"))
        LibraryBookRedirects.forgetDeleted("b")
        assertTrue(s.wasDeleted("b"), "the snapshot taken earlier keeps its answer")
        assertFalse(LibraryBookRedirects.wasDeleted("b"))
    }

    @Test
    fun `an old account cannot clear an already opened different profile`() {
        LibraryBookRedirects.openProfile("previous", listOf("previous-tombstone"))
        LibraryBookRedirects.openProfile("current", listOf("current-tombstone"))
        LibraryBookRedirects.record("old-book", "new-book")

        LibraryBookRedirects.endAccountSession("previous")

        assertEquals("new-book", LibraryBookRedirects.target("old-book"))
        assertFalse(LibraryBookRedirects.wasDeleted("previous-tombstone"))
        assertTrue(LibraryBookRedirects.wasDeleted("current-tombstone"))
    }
}
