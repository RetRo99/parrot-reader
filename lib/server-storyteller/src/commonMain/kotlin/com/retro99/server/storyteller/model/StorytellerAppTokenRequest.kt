package com.retro99.server.storyteller.model

import kotlinx.serialization.Serializable

@Serializable
data class StorytellerAppTokenRequest(
    val token: String,
) {
    override fun toString(): String = "StorytellerAppTokenRequest(token=***)"
}
