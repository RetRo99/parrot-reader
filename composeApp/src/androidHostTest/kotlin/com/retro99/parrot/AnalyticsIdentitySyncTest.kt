package com.retro99.parrot

import com.retro99.analytics.api.InstallTraits
import com.retro99.analytics.testing.RecordingAnalytics
import com.retro99.cloudaccount.domain.model.CloudAccount
import com.retro99.cloudaccount.domain.model.CloudAuthState
import com.retro99.database.api.library.LibrarySummary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AnalyticsIdentitySyncTest {

    private val account = CloudAccount(id = "6f1c2b9e-0000-4000-8000-000000000001", email = "reader@example.com")

    @Test
    fun `the analytics user is the Parrot Cloud account id and never its email`() {
        assertEquals(account.id, analyticsUserId(CloudAuthState.SignedIn(account)))
        assertEquals(account.id, analyticsUserId(CloudAuthState.ReauthenticationRequired(account)))
        assertEquals(account.id, analyticsUserId(CloudAuthState.RefreshUnavailable(account)))
        assertNull(analyticsUserId(CloudAuthState.SignedOut))
        assertNull(analyticsUserId(CloudAuthState.AwaitingEmailVerification("reader@example.com")))
        assertNull(analyticsUserId(CloudAuthState.SignedIn(CloudAccount(id = " ", email = "reader@example.com"))))
    }

    @Test
    fun `sign-in sets the user once and sign-out clears it`() = runTest {
        val analytics = RecordingAnalytics()
        val auth = MutableStateFlow<CloudAuthState>(CloudAuthState.RestoringSession)
        backgroundScope.syncAnalyticsUserId(analytics, auth)
        runCurrent()
        assertEquals(emptyList(), analytics.userIds, "nothing is decided while the session is restored")

        auth.value = CloudAuthState.SignedIn(account)
        runCurrent()
        auth.value = CloudAuthState.RefreshUnavailable(account)
        runCurrent()
        auth.value = CloudAuthState.SignedOut
        runCurrent()

        assertEquals(listOf(account.id, null), analytics.userIds)
    }

    @Test
    fun `a signed-out start tells analytics there is no user`() = runTest {
        val analytics = RecordingAnalytics()
        backgroundScope.syncAnalyticsUserId(analytics, MutableStateFlow(CloudAuthState.SignedOut))
        runCurrent()
        assertEquals(listOf<String?>(null), analytics.userIds)
    }

    @Test
    fun `traits are sent once they settle and only when they change`() = runTest {
        val analytics = RecordingAnalytics()
        val auth = MutableStateFlow<CloudAuthState>(CloudAuthState.SignedOut)
        val types = MutableStateFlow(setOf("storyteller"))
        val tts = MutableStateFlow(false)
        val library = MutableStateFlow(LibrarySummary(bookCount = 0, mediaTypes = emptySet()))
        backgroundScope.syncInstallTraits(analytics, installTraits(auth, types, tts, library), settleMs = 100)

        library.value = LibrarySummary(bookCount = 3, mediaTypes = setOf("ebook"))
        advanceTimeBy(50)
        library.value = LibrarySummary(bookCount = 7, mediaTypes = setOf("ebook", "readaloud"))
        advanceTimeBy(200)

        assertEquals(
            listOf(
                InstallTraits(
                    hasCloudAccount = false,
                    serverTypes = setOf("storyteller"),
                    libraryBookCount = 7,
                    hasEbooks = true,
                    hasAudiobooks = true,
                    ttsEnabled = false,
                ),
            ),
            analytics.installTraits,
        )

        auth.value = CloudAuthState.SignedIn(account)
        tts.value = true
        advanceTimeBy(200)
        // The same facts again send nothing.
        auth.value = CloudAuthState.RefreshUnavailable(account)
        advanceTimeBy(200)

        assertEquals(2, analytics.installTraits.size)
        val last = analytics.installTraits.last()
        assertEquals(true, last.hasCloudAccount)
        assertEquals(true, last.ttsEnabled)
    }

    @Test
    fun `an audiobook-only library has no ebooks`() = runTest {
        val analytics = RecordingAnalytics()
        backgroundScope.syncInstallTraits(
            analytics,
            installTraits(
                authStates = MutableStateFlow(CloudAuthState.SignedOut),
                serverTypes = MutableStateFlow(emptySet()),
                ttsEnabled = MutableStateFlow(false),
                library = MutableStateFlow(LibrarySummary(bookCount = 1, mediaTypes = setOf("audiobook"))),
            ),
            settleMs = 100,
        )
        advanceTimeBy(200)

        val traits = analytics.installTraits.single()
        assertEquals(false, traits.hasEbooks)
        assertEquals(true, traits.hasAudiobooks)
    }
}
