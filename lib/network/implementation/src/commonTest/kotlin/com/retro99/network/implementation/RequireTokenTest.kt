package com.retro99.network.implementation

import com.retro99.server.api.ServerTokenProvider
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class RequireTokenTest {
    private class Tokens(val token: String?) : ServerTokenProvider {
        override suspend fun getToken(serverId: String) = token
        override suspend fun refreshToken(serverId: String) = token
    }

    @Test fun a_token_the_provider_has_is_used() = runTest {
        assertEquals("abc", Tokens("abc").requireToken("s"))
    }

    @Test fun no_token_means_no_request() = runTest {
        assertFailsWith<IllegalStateException> { Tokens(null).requireToken("s") }
    }
}
