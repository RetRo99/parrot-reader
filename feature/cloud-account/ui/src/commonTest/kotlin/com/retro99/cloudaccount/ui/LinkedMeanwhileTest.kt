package com.retro99.cloudaccount.ui

import com.retro99.cloudaccount.domain.model.CloudAccount
import com.retro99.cloudaccount.domain.model.CloudAuthState
import com.retro99.cloudaccount.domain.model.CloudProfileLink
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Dismissing Connect after the app-start auto-link made the link keeps the account. */
class LinkedMeanwhileTest {

    private val signedIn = CloudAuthState.SignedIn(CloudAccount(id = "cloud-a", email = null))

    private fun link(cloudUserId: String) = CloudProfileLink(localProfileId = "p", cloudUserId = cloudUserId, syncEnabled = false)

    @Test
    fun `a link to the signed in account made meanwhile closes the dialog`() {
        assertTrue(isLinkedMeanwhile(link("cloud-a"), signedIn))
    }

    @Test
    fun `no link still signs out as before`() {
        assertFalse(isLinkedMeanwhile(null, signedIn))
    }

    @Test
    fun `a link to another account still signs out`() {
        assertFalse(isLinkedMeanwhile(link("cloud-b"), signedIn))
    }

    @Test
    fun `signed out is never linked meanwhile`() {
        assertFalse(isLinkedMeanwhile(link("cloud-a"), CloudAuthState.SignedOut))
    }
}
