package com.retro99.server.storyteller

import com.retro99.server.storyteller.model.StorytellerAppTokenRequest
import com.retro99.server.storyteller.model.StorytellerTokenResponse
import kotlin.test.Test
import kotlin.test.assertFalse

class StorytellerSecretsTest {
    @Test fun a_token_response_prints_no_token() {
        assertFalse(StorytellerTokenResponse(accessToken = "st-access-secret").toString().contains("st-access-secret"))
    }

    @Test fun an_app_token_request_prints_no_token() {
        assertFalse(StorytellerAppTokenRequest("st-app-secret").toString().contains("st-app-secret"))
    }
}
