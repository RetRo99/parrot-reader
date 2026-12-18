package com.retro99.saved.ui.library

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import com.retro99.base.ui.compose.StatusKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class SavedSignedOutLineTest {
    @Test
    fun `signed out card is the Home sign-in card shape with one button`() {
        val spec = savedSignedOutLine()
        assertEquals(StatusKind.Note, spec.kind)
        assertEquals(Icons.Outlined.CloudOff, spec.icon)
        assertNotNull(spec.fix)
        assertEquals(null, spec.second)
    }
}
