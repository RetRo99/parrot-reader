package com.retro99.server.parrotcloud

import com.retro99.database.api.reader.ReaderSettingSync
import kotlin.test.Test
import kotlin.test.assertEquals

class ReaderSettingSyncFontsTest {

    /** The server keeps the same list (its reader settings migration): these stored values must not move. */
    @Test
    fun theFontsThatGoToParrotCloudAreUnchanged() {
        assertEquals(
            setOf(
                "\"default\"", "\"serif\"", "\"sans-serif\"", "\"cursive\"", "\"fantasy\"", "\"monospace\"",
                "\"AccessibleDfA\"", "\"IA Writer Duospace\"", "\"OpenDyslexic\"",
                "\"Droid Sans\"", "\"Atkinson Hyperlegible\"", "\"Literata\"", "\"Merriweather\"",
                "\"Source Serif 4\"", "\"Noto Sans\"", "\"Noto Serif\"",
            ),
            ReaderSettingSync.PORTABLE_FONT_FAMILY_VALUES,
        )
    }
}
