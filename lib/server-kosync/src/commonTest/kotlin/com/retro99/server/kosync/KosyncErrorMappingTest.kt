package com.retro99.server.kosync

import com.retro99.base.result.AppError
import com.retro99.server.api.KosyncProblem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class KosyncErrorMappingTest {
    private val everyError: List<KosyncError> = listOf(
        KosyncError.Unauthorized,
        KosyncError.UserExists,
        KosyncError.RegistrationClosed,
        KosyncError.InvalidRequest(2003, "Invalid request"),
        KosyncError.Unreachable(522),
        KosyncError.Unreachable(null),
        KosyncError.Unreachable(null, isTimeout = true),
        KosyncError.Unreachable(null, isCertificate = true),
        KosyncError.ServerError(500, 1000, "Unknown server error"),
        KosyncError.BadServer(412, KosyncBadServer.AcceptRejected),
        KosyncError.BadServer(200, KosyncBadServer.NotKosync),
        KosyncError.BadServer(301, KosyncBadServer.Redirected, "https://sync.example.org"),
    )

    @Test
    fun `only a 401 means sign in again`() {
        for (error in everyError) {
            val mapped = error.toAppError()
            if (error == KosyncError.Unauthorized) {
                assertTrue(assertIs<AppError.AuthError>(mapped).isInvalidCredentials)
            } else {
                assertFalse(mapped is AppError.AuthError, "$error became $mapped")
            }
        }
    }

    @Test
    fun `an unreachable server is a network error with its kind`() {
        val down = assertIs<AppError.NetworkError>(KosyncError.Unreachable(522).toAppError())
        assertTrue(down.isConnectivity)
        assertFalse(down.isTimeout)
        assertTrue(down.message.orEmpty().contains("522"), down.message)

        val slow = assertIs<AppError.NetworkError>(KosyncError.Unreachable(null, isTimeout = true).toAppError())
        assertTrue(slow.isTimeout)
        assertFalse(slow.isConnectivity)
    }

    @Test
    fun `5xx answers read as the server having problems with the status`() {
        assertEquals(KosyncProblem.NotAnswering(522), KosyncError.Unreachable(522).toProblem())
        assertEquals(KosyncProblem.ServerError(500), KosyncError.ServerError(500, null, null).toProblem())
    }

    @Test
    fun `a certificate failure keeps its words through the sync run text`() {
        val text = KosyncError.Unreachable(null, isCertificate = true).describe()
        assertEquals(KosyncProblem.CertificateNotTrusted, troubleOf("KOReader sync: $text"))
        assertEquals(KosyncProblem.Unreachable, troubleOf("KOReader sync: server not reachable"))
    }

    @Test
    fun `a server that answered wrongly is an api error with its status`() {
        assertEquals(500, assertIs<AppError.ApiError>(KosyncError.ServerError(500, 1000, "x").toAppError()).code)
        assertEquals(412, assertIs<AppError.ApiError>(KosyncError.BadServer(412, KosyncBadServer.AcceptRejected).toAppError()).code)
        assertEquals(200, assertIs<AppError.ApiError>(KosyncError.BadServer(200, KosyncBadServer.NotKosync).toAppError()).code)
        assertEquals(403, assertIs<AppError.ApiError>(KosyncError.InvalidRequest(2003, "x").toAppError()).code)
        assertEquals(402, assertIs<AppError.ApiError>(KosyncError.UserExists.toAppError()).code)
        assertEquals(402, assertIs<AppError.ApiError>(KosyncError.RegistrationClosed.toAppError()).code)
    }

    @Test
    fun `a bad server says it is not a KOReader sync server`() {
        val text = KosyncError.BadServer(200, KosyncBadServer.NotKosync).toAppError().message.orEmpty()
        assertTrue(text.contains("KOReader", ignoreCase = true), text)
    }

    @Test
    fun `a redirect names where the server moved`() {
        val mapped = assertIs<AppError.ApiError>(KosyncError.BadServer(301, KosyncBadServer.Redirected, "https://sync.example.org/").toAppError())

        assertEquals(301, mapped.code)
        assertEquals("The server moved to https://sync.example.org/; update the address", mapped.message)
        assertTrue(KosyncError.BadServer(302, KosyncBadServer.Redirected, null).toAppError().message.orEmpty().contains("moved"))
    }
}
