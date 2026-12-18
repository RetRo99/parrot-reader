package com.retro99.cloudaccount.ui

import com.retro99.cloudaccount.domain.model.CloudAccount
import com.retro99.cloudaccount.domain.model.CloudAuthState
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** A profile-link conflict says SignedOut only when the session is really gone (QA-BUG-0083). */
class ConflictCleanupAuthStateTest {

    private val signedIn = CloudAuthState.SignedIn(CloudAccount(id = "other", email = null))

    @Test
    fun cleanupThatSucceededIsSignedOutWithoutAsking() = runTest {
        val state = authStateAfterConflictCleanup(cleanupFailed = false) { error("not asked") }

        assertEquals(CloudAuthState.SignedOut, state)
    }

    @Test
    fun cleanupThatFailedWithTheSessionStillLiveShowsTheAccount() = runTest {
        assertEquals(signedIn, authStateAfterConflictCleanup(cleanupFailed = true) { signedIn })
    }

    @Test
    fun cleanupThatFailedAfterTheSessionWasClearedIsSignedOut() = runTest {
        val state = authStateAfterConflictCleanup(cleanupFailed = true) { CloudAuthState.SignedOut }

        assertEquals(CloudAuthState.SignedOut, state)
    }
}
