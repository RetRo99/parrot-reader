package com.retro99.books.ui.list

import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberDayStyle
import com.retro99.base.ui.compose.EmberNightStyle
import kotlin.test.Test
import kotlin.test.assertEquals

class LibraryWebRulesTest {
    @Test
    fun day_library_covers_are_flat_on_web_and_native() {
        assertEquals(0.dp, libraryCoverElevation(EmberDayStyle, web = true))
        assertEquals(0.dp, libraryCoverElevation(EmberDayStyle, web = false))
        assertEquals(0.dp, libraryCoverElevation(EmberNightStyle, web = true))
        assertEquals(EmberNightStyle.coverElevation, libraryCoverElevation(EmberNightStyle, web = false))
    }
}
