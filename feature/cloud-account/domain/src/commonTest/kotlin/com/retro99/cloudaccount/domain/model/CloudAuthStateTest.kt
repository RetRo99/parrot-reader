package com.retro99.cloudaccount.domain.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The web account menu's first line and avatar letter (Settings check, 2026-10-19). */
class CloudAuthStateTest {
    private val account = CloudAccount("cloud-user", " reader@example.com ")

    @Test
    fun signedInAndOfflineShowTheAccountAddress() {
        assertEquals("reader@example.com", CloudAuthState.SignedIn(account).signedInEmail)
        assertEquals("reader@example.com", CloudAuthState.RefreshUnavailable(account).signedInEmail)
    }

    @Test
    fun everyOtherStateOffersSignIn() {
        assertNull(CloudAuthState.SignedOut.signedInEmail)
        assertNull(CloudAuthState.RestoringSession.signedInEmail)
        assertNull(CloudAuthState.AwaitingEmailVerification("reader@example.com").signedInEmail)
        assertNull(CloudAuthState.ReauthenticationRequired(account).signedInEmail)
        assertNull(CloudAuthState.SignedIn(CloudAccount("cloud-user", null)).signedInEmail)
        assertNull(CloudAuthState.SignedIn(CloudAccount("cloud-user", " ")).signedInEmail)
    }

    @Test
    fun theAvatarLetterIsTheAddressFirstLetterInCapitals() {
        assertEquals("R", accountInitial("reader@example.com"))
        assertEquals("Ž", accountInitial("žiga@example.com"))
    }
}
