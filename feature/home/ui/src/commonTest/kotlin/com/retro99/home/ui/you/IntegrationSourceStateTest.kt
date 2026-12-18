package com.retro99.home.ui.you

import com.retro99.cloudaccount.domain.model.*
import com.retro99.saved.domain.readwise.*
import com.retro99.server.api.KosyncAccount
import com.retro99.server.api.KosyncProblem
import com.retro99.settings.ui.sources.SourceState
import com.retro99.sync.domain.*
import kotlin.test.Test
import kotlin.test.assertEquals

class IntegrationSourceStateTest {
    private val account = CloudAccount("test", null)
    @Test fun `cloud auth takes precedence over sync history`() {
        assertEquals(SourceState.SignedOut, cloudSourceState(CloudAuthState.SignedOut, SyncStatus.Completed(0, 0, 0, "today")))
        assertEquals(SourceState.SignedOut, cloudSourceState(CloudAuthState.ReauthenticationRequired(account), SyncStatus.Idle()))
        assertEquals(SourceState.SignedOut, cloudSourceState(CloudAuthState.AwaitingEmailVerification(""), SyncStatus.Idle()))
        assertEquals(SourceState.Offline, cloudSourceState(CloudAuthState.RefreshUnavailable(account), SyncStatus.Idle()))
        assertEquals(SourceState.Loading, cloudSourceState(CloudAuthState.RestoringSession, SyncStatus.Idle()))
    }
    @Test fun `cloud shows the global sync state even without saved changes`() {
        val auth = CloudAuthState.SignedIn(account)
        assertEquals(SourceState.Connected, cloudSourceState(auth, SyncStatus.Idle()))
        assertEquals(SourceState.Syncing, cloudSourceState(auth, SyncStatus.Running(SyncPhase.PREPARING)))
        assertEquals(SourceState.Failed, cloudSourceState(auth, SyncStatus.Failed("", 0, true)))
        assertEquals(SourceState.Offline, cloudSourceState(auth, SyncStatus.Offline(1)))
        assertEquals(SourceState.Off, cloudSourceState(auth, SyncStatus.Disabled))
    }
    @Test fun `readwise covers setup connection expiry sending and failure`() {
        val local = ReadwiseLocal(connected = true)
        assertEquals(SourceState.NotSetUp, readwiseSourceState(ReadwiseLocal(), ReadwiseSend.Idle))
        assertEquals(SourceState.Connected, readwiseSourceState(local, ReadwiseSend.Idle))
        assertEquals(SourceState.SignedOut, readwiseSourceState(local.copy(expired = true), ReadwiseSend.Idle))
        assertEquals(SourceState.Syncing, readwiseSourceState(local, ReadwiseSend.Sending(1, 2)))
        assertEquals(SourceState.Failed, readwiseSourceState(local, ReadwiseSend.Failed(0, 2, ReadwiseSend.Reason.Unavailable)))
        assertEquals(SourceState.Offline, readwiseSourceState(local, ReadwiseSend.Failed(0, 2, ReadwiseSend.Reason.Offline)))
    }
    @Test fun `koreader restored account without credentials says signed out`() {
        val restored = KosyncAccount("test", "", "", true, null, KosyncProblem.SavedLoginRefused)
        assertEquals(SourceState.SignedOut, kosyncSourceState(restored))
    }
    @Test fun `koreader covers every existing account row state`() {
        val account = KosyncAccount("test", "", "", true, null, null)
        assertEquals(SourceState.NotSetUp, kosyncSourceState(null))
        assertEquals(SourceState.Connected, kosyncSourceState(account))
        assertEquals(SourceState.Off, kosyncSourceState(account.copy(autoSync = false)))
        assertEquals(SourceState.Failed, kosyncSourceState(account.copy(trouble = KosyncProblem.Unreachable)))
    }
}
