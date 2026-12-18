package com.retro99.reader.ui.tts

import com.retro99.preferences.testing.InMemoryPreferences
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PreferencesDropboxSendSettingsTest {
    @Test fun `both switches are off until the user turns them on`() {
        val settings = PreferencesDropboxSendSettings(InMemoryPreferences())
        assertFalse(settings.sendEnabled)
        assertFalse(settings.mobileDataAllowed)
        settings.setSendEnabled(true)
        assertTrue(settings.sendEnabled)
        assertFalse(settings.mobileDataAllowed, "mobile data has its own switch")
        settings.setMobileDataAllowed(true)
        assertTrue(settings.mobileDataAllowed)
        settings.setSendEnabled(false)
        assertFalse(settings.sendEnabled)
    }

    @Test fun `dismissing the offer hides it for that book only and a second dismiss changes nothing`() {
        val settings = PreferencesDropboxSendSettings(InMemoryPreferences())
        assertFalse(settings.offerDismissed("a"))
        settings.dismissOffer("a")
        settings.dismissOffer("a")
        assertTrue(settings.offerDismissed("a"))
        assertFalse(settings.offerDismissed("b"))
        settings.dismissOffer("b")
        assertTrue(settings.offerDismissed("a"), "the first book stays dismissed")
        assertTrue(settings.offerDismissed("b"))
    }
}
