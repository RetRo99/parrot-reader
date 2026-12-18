package com.retro99.dropbox.ui

import com.retro99.server.dropbox.DropboxFolder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The picker's moves: a path crumb goes straight up, a row only opens, and only the foot chooses. */
class DropboxPickerStateTest {
    private val trail = listOf(DropboxCrumb("Books", "/Books"), DropboxCrumb("Documents", "/Books/Documents"), DropboxCrumb("Photos", "/Books/Documents/Photos"))
    private val deep = DropboxPickerState(trail)

    @Test fun `upTo the root empties the trail`() {
        val s = deep.upTo(-1)
        assertTrue(s.atTop)
        assertEquals("", s.path)
    }

    @Test fun `upTo a middle crumb keeps it and its parents`() {
        val s = deep.upTo(1)
        assertEquals(listOf("Books", "Documents"), s.trail.map { it.name })
        assertEquals("/Books/Documents", s.path)
    }

    @Test fun `upTo the last crumb changes nothing`() {
        assertEquals(trail.map { it.path }, deep.upTo(2).trail.map { it.path })
    }

    @Test fun `opening a folder adds a crumb and the choice is the folder opened`() {
        val s = DropboxPickerState().open(DropboxFolder("Books", "/Books"))
        assertEquals(listOf("Books"), s.trail.map { it.name })
        assertEquals("/Books", s.choice?.path)
    }

    @Test fun `at the top the choice is the whole Dropbox`() {
        assertNull(DropboxPickerState().choice)
        assertEquals("/Books/Documents", deep.upTo(1).choice?.path)
    }
}
