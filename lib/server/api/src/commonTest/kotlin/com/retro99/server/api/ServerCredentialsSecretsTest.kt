package com.retro99.server.api

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ServerCredentialsSecretsTest {
    @Test fun toString_has_no_token() {
        val credentials = ServerCredentials(
            serverId = "kosync-1",
            username = "rok",
            accessToken = "5f4dcc3b5aa765d61d8327deb882cf99",
            refreshToken = "refresh-secret-123",
            expiresAt = 1L,
        )
        val text = credentials.toString()
        assertFalse(text.contains("5f4dcc3b5aa765d61d8327deb882cf99"), text)
        assertFalse(text.contains("refresh-secret-123"), text)
        assertTrue(text.contains("rok"), text)
        assertTrue(text.contains("kosync-1"), text)
    }

    @Test fun toString_of_a_credential_without_a_refresh_token_has_no_token() {
        val text = ServerCredentials("s", "u", "access-secret-456").toString()
        assertFalse(text.contains("access-secret-456"), text)
    }

    @Test fun equality_and_copy_still_see_the_token() {
        val a = ServerCredentials("s", "u", "one")
        assertTrue(a == a.copy())
        assertFalse(a == a.copy(accessToken = "two"))
    }

    @Test fun the_opds_account_already_hides_its_password() {
        assertFalse(OpdsAccountDetails("rok", "opds-secret-789").toString().contains("opds-secret-789"))
    }
}
