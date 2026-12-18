package com.retro99.reader.ui.navigator

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.base.server.PARROT_CLOUD_SERVER_ID
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.cloudaccount.domain.model.CloudAccount
import com.retro99.cloudaccount.domain.model.CloudAuthState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Finding 3: only a real sign-out or the book really gone stops read aloud and clears its place. */
class ReadAloudBookLeftLibraryTest {

    private val account = CloudAccount(id = "a", email = null)
    private val notFound: AppResult<String> = Err(AppError.NotFoundError("gone"))
    private val found: AppResult<String> = Ok("book")

    private suspend fun left(
        book: Flow<AppResult<String>>,
        lookAgain: AppResult<String> = notFound,
        cloudAuth: Flow<CloudAuthState> = emptyFlow(),
        serverId: String = PARROT_CLOUD_SERVER_ID,
    ): Int = bookLeftLibrary(serverId, book, { lookAgain }, cloudAuth).toList().size

    @Test
    fun `an expired sign-in is not leaving the library`() = runTest {
        assertEquals(0, left(flowOf(found, Err(AppError.AuthError("Server unavailable or not authenticated")), found)))
    }

    @Test
    fun `a network error is not leaving the library`() = runTest {
        assertEquals(0, left(flowOf(found, Err(AppError.NetworkError(RuntimeException("offline"), isConnectivity = true)))))
    }

    @Test
    fun `a not-found that a second look does not confirm is not leaving the library`() = runTest {
        assertEquals(0, left(flowOf(found, notFound, found), lookAgain = found))
    }

    @Test
    fun `the book really gone from the device is leaving the library`() = runTest {
        assertEquals(1, left(flowOf(found, notFound), lookAgain = notFound))
    }

    @Test
    fun `a real Parrot Cloud sign-out is leaving the library - an expired one is not`() = runTest {
        val signedOut = flowOf(CloudAuthState.SignedIn(account), CloudAuthState.SignedOut)
        assertEquals(1, left(flowOf(found), cloudAuth = signedOut))

        val expired = flowOf(CloudAuthState.SignedIn(account), CloudAuthState.ReauthenticationRequired(account))
        assertEquals(0, left(flowOf(found), cloudAuth = expired))

        val neverSignedIn = flowOf(CloudAuthState.RestoringSession, CloudAuthState.SignedOut)
        assertEquals(0, left(flowOf(found), cloudAuth = neverSignedIn))
    }

    // ---- round 3 (run readaloud-place-keeping-fix3, finding 5) ----

    @Test
    fun `the second not-found look comes at least 30 s after the first`() = runTest {
        var lookedAt = -1L
        val gone = bookLeftLibrary(PARROT_CLOUD_SERVER_ID, flowOf(found, notFound), { lookedAt = currentTime; notFound }, emptyFlow())
            .toList().size
        assertEquals(1, gone)
        assertTrue(lookedAt >= 30_000, "looked again after ${lookedAt} ms")
    }

    @Test
    fun `a book found again before the second look has not left the library`() = runTest {
        // A sync rewrite: gone for a moment, back in the next refresh.
        assertEquals(0, left(flowOf(found, notFound, found), lookAgain = found))
    }

    @Test
    fun `a Parrot Cloud sign-out leaves local and other servers' books alone`() = runTest {
        val signedOut = flowOf(CloudAuthState.SignedIn(account), CloudAuthState.SignedOut)
        assertEquals(0, left(flowOf(found), cloudAuth = signedOut, serverId = LOCAL_SERVER_ID))
        assertEquals(0, left(flowOf(found), cloudAuth = signedOut, serverId = "storyteller-1"))
        assertEquals(1, left(flowOf(found), cloudAuth = signedOut, serverId = PARROT_CLOUD_SERVER_ID))
    }
}
