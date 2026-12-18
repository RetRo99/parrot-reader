package com.retro99.server.audiobookshelf

import com.retro99.server.audiobookshelf.model.AudiobookshelfLoginRequest
import com.retro99.server.audiobookshelf.model.AudiobookshelfUserApiModel
import kotlin.test.Test
import kotlin.test.assertFalse

class AudiobookshelfSecretsTest {
    @Test fun a_login_request_prints_no_password() {
        assertFalse(AudiobookshelfLoginRequest("rok", "abs-password-secret").toString().contains("abs-password-secret"))
    }

    @Test fun a_user_prints_no_token() {
        assertFalse(AudiobookshelfUserApiModel(id = "1", username = "rok", token = "abs-token-secret").toString().contains("abs-token-secret"))
    }
}
