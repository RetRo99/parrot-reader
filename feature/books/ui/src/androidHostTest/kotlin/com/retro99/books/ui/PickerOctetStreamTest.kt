package com.retro99.books.ui

import com.retro99.books.ui.model.pickerOnlyExtensions
import kotlin.test.Test
import kotlin.test.assertTrue

class PickerOctetStreamTest {
    /** Android knows no type for .azw3, so the system picker greys it out unless octet-stream is allowed. */
    @Test
    fun `the picker allows files Android has no type for`() {
        assertTrue("bin" in pickerOnlyExtensions)
    }
}
