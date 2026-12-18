package com.retro99.settings.ui.servers

import com.retro99.cloudaccount.domain.CloudPendingChangeKind
import com.retro99.cloudaccount.domain.CloudPendingChanges
import com.retro99.cloudaccount.domain.model.CloudAccount
import com.retro99.cloudaccount.domain.model.CloudAuthState
import com.retro99.base.server.ServerType
import com.retro99.auth.domain.usecase.BulkLogoutTarget
import kotlin.test.assertEquals
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BulkCloudPendingTest {
    private val checked = BulkCloudPending("account")
    private val onePendingBook = checked.copy(changes = CloudPendingChanges(
        uploadableByKind = mapOf(CloudPendingChangeKind.BOOKS to 1),
    ))
    private val onePendingNote = checked.copy(changes = CloudPendingChanges(
        uploadableByKind = mapOf(CloudPendingChangeKind.SAVED_ITEMS to 1),
    ))

    @Test
    fun newUnsyncedChangesNeedConsentEvenWhenTheCountMatches() {
        assertFalse(checked.covers(onePendingBook))
        assertFalse(onePendingBook.covers(onePendingNote))
        assertTrue(onePendingBook.covers(onePendingBook))
    }

    @Test
    fun anAccountSwitchNeedsFreshConsentAndCompletedSyncDoesNot() {
        assertFalse(checked.covers(checked.copy(accountId = "other")))
        assertTrue(onePendingBook.covers(checked))
    }

    @Test
    fun theSameCloudAccountInAnotherProfileNeedsFreshConsent() {
        val acknowledged = checked.copy(target = BulkLogoutTarget("first-profile", checked.accountId))
        val latest = checked.copy(target = BulkLogoutTarget("second-profile", checked.accountId))
        assertFalse(acknowledged.covers(latest))
    }

    @Test
    fun realCloudAuthWinsWhenTheServerListHasNotCaughtUpAndNeverDisplaysTheUuid() {
        val library = BulkSignOutAccount("Audiobookshelf", ServerType.Audiobookshelf)
        val staleRegistryCloud = BulkSignOutAccount("Parrot Cloud", ServerType.ParrotCloud, "stored-uuid")
        val auth = CloudAuthState.SignedIn(CloudAccount("account-uuid", null))
        val cloud = BulkSignOutAccount("Parrot Cloud", ServerType.ParrotCloud)

        assertEquals(listOf(cloud, library), authoritativeSignOutAccounts(auth, "Parrot Cloud", listOf(library)))
        assertEquals(listOf(cloud, library), authoritativeSignOutAccounts(auth, "Parrot Cloud", listOf(staleRegistryCloud, library)))
        assertEquals(listOf(library), authoritativeSignOutAccounts(CloudAuthState.SignedOut, "Parrot Cloud", listOf(staleRegistryCloud, library)))
    }
}
