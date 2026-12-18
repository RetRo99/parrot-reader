package com.retro99.server.dropbox

import kotlin.test.Test
import kotlin.test.assertFalse

class DropboxSecretsTest {
    @Test fun a_token_grant_prints_no_token() {
        val text = DropboxTokenGrant("dbx-access-secret", "dbx-refresh-secret", 14400, "acct").toString()
        assertFalse(text.contains("dbx-access-secret"), text)
        assertFalse(text.contains("dbx-refresh-secret"), text)
    }
}
