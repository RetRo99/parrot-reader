package com.retro99.saved.ui

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The note editor's Save looks disabled until the note differs from the saved one (QA-BUG-2337). */
class NoteChangedTest {
    @Test
    fun `an empty new note is not a change`() = assertFalse(noteChanged("", ""))

    @Test
    fun `only outer spaces is not a change`() = assertFalse(noteChanged("Nice line", "  Nice line "))

    @Test
    fun `typing into an empty note is a change`() = assertTrue(noteChanged("", "Nice line"))

    @Test
    fun `clearing a saved note is a change`() = assertTrue(noteChanged("Nice line", ""))
}
