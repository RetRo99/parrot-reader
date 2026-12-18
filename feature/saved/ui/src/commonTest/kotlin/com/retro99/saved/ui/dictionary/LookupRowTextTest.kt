package com.retro99.saved.ui.dictionary

import kotlin.test.Test
import kotlin.test.assertEquals

class LookupRowTextTest {
    @Test fun `a distinct action is the title and the app the subtitle`() =
        assertEquals(LookupRowText("Ask ChatGPT", "ChatGPT"), lookupRowText("ChatGPT", "Ask ChatGPT"))

    @Test fun `an action equal to the app name shows the name alone`() =
        assertEquals(LookupRowText("Aard", null), lookupRowText("Aard", "Aard"))

    @Test fun `no action or a blank one shows the app name alone`() {
        assertEquals(LookupRowText("Aard", null), lookupRowText("Aard", null))
        assertEquals(LookupRowText("Aard", null), lookupRowText("Aard", "  "))
    }

    @Test fun `the same words in a different case still count as the app name`() =
        assertEquals(LookupRowText("Aard", null), lookupRowText("Aard", "aard"))
}
