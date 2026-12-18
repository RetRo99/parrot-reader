package com.retro99.reader.ui.align

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EditionLostTest {
    private val file = File.createTempFile("edition", ".epub").apply { deleteOnExit() }

    @Test
    fun `a row with no file outside the trash is lost`() {
        assertTrue(editionLost(known = true, deleted = false, file = null))
        assertTrue(editionLost(known = true, deleted = false, file = File(file.path + ".missing")))
    }

    @Test
    fun `no row at all is lost`() = assertTrue(editionLost(known = false, deleted = false, file = null))

    @Test
    fun `an edition with its file is kept`() = assertFalse(editionLost(known = true, deleted = false, file = file))

    @Test
    fun `a trashed edition is kept even without a file`() {
        assertFalse(editionLost(known = true, deleted = true, file = null))
        assertFalse(editionLost(known = true, deleted = true, file = file))
    }
}
