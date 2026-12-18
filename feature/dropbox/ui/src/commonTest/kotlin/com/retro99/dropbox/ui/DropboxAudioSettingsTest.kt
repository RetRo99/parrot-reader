package com.retro99.dropbox.ui

import com.retro99.translations.StringRes
import resources.translations.dropbox_card_sub
import resources.translations.dropbox_card_sub_write
import resources.translations.dropbox_card_sub_unknown
import com.retro99.server.dropbox.DropboxPhase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DropboxAudioSettingsTest {
    @Test fun `sharing off shows only the switch`() =
        assertEquals(DropboxAudioSettingsUi(showAllowRow = false, showMobileSwitch = false), dropboxAudioSettingsUi(sharingOn = false, needsWrite = false))

    @Test fun `sharing on adds the mobile data switch`() =
        assertTrue(dropboxAudioSettingsUi(sharingOn = true, needsWrite = false).showMobileSwitch)

    @Test fun `a token that cannot write adds the Allow saving row`() {
        assertTrue(dropboxAudioSettingsUi(sharingOn = false, needsWrite = true).showAllowRow)
        assertTrue(dropboxAudioSettingsUi(sharingOn = true, needsWrite = true).showAllowRow)
    }

    @Test fun `a token that can write has no Allow saving row`() =
        assertFalse(dropboxAudioSettingsUi(sharingOn = true, needsWrite = false).showAllowRow)

    @Test fun `the Libraries card stops saying read only once writing is allowed`() {
        assertEquals(StringRes.dropbox_card_sub_write, dropboxCardSub(canWrite = true, writeKnown = true))
        assertEquals(StringRes.dropbox_card_sub, dropboxCardSub(canWrite = false, writeKnown = true))
    }

    @Test fun `a token never checked for writing is not called read only`() {
        assertEquals(StringRes.dropbox_card_sub_unknown, dropboxCardSub(canWrite = false, writeKnown = false))
        assertEquals(StringRes.dropbox_card_sub, dropboxCardSub(canWrite = false, writeKnown = true))
    }

    @Test fun `the Prepared audio section shows only where a sender exists and the sign-in is not expired`() {
        assertTrue(dropboxAudioSectionShown(senderAvailable = true, phase = DropboxPhase.Idle))
        assertFalse(dropboxAudioSectionShown(senderAvailable = false, phase = DropboxPhase.Idle))
        assertFalse(dropboxAudioSectionShown(senderAvailable = true, phase = DropboxPhase.Reconnect))
    }
}
