package com.retro99.home.ui.home

import com.retro99.base.ui.compose.StatusBar
import com.retro99.base.ui.compose.StatusKind
import com.retro99.base.ui.compose.StatusText
import com.retro99.translations.StringRes
import resources.translations.home_cloud_note_sign_in
import resources.translations.home_cloud_note_sign_in_again
import resources.translations.home_cloud_note_sign_in_again_description
import resources.translations.home_cloud_note_sign_in_description
import resources.translations.status_sign_in
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CloudNoteStatusLineTest {
    @Test
    fun `signed out says so and offers sign in`() {
        val spec = cloudNoteStatusLine(HomeCloudNote.SignIn)
        assertEquals(StatusKind.Note, spec.kind)
        assertEquals(StatusText(StringRes.home_cloud_note_sign_in), spec.headline)
        assertEquals(StatusText(StringRes.status_sign_in), spec.fix?.label)
        assertEquals(CloudNoteAction.OpenCloud, spec.fix?.action)
        assertEquals(StatusText(StringRes.home_cloud_note_sign_in_description), spec.fix?.description)
    }

    @Test
    fun `an ended session says sign in again`() {
        val spec = cloudNoteStatusLine(HomeCloudNote.SignInAgain)
        assertEquals(StatusText(StringRes.home_cloud_note_sign_in_again), spec.headline)
        assertEquals(StatusText(StringRes.home_cloud_note_sign_in_again_description), spec.fix?.description)
    }

    @Test
    fun `the note has no bar and no second button`() {
        val spec = cloudNoteStatusLine(HomeCloudNote.SignIn)
        assertEquals(StatusBar.None, spec.bar)
        assertNull(spec.second)
    }
}
