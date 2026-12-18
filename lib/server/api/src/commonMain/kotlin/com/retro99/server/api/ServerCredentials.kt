package com.retro99.server.api

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/**
 * Credentials for authenticating with a server.
 */
@Serializable
data class ServerCredentials(
    val serverId: String,
    val username: String,
    val accessToken: String,
    val refreshToken: String? = null,
    val expiresAt: Long? = null,
    /** Installation ids from this sign-in, handed to [ServerRegistry.addServer]; never stored. */
    @Transient val serverInstanceIds: List<String> = emptyList(),
) {
    /** Never the tokens: a login (or a KOReader sync MD5 key) must not reach a log line or a crash report. */
    override fun toString(): String =
        "ServerCredentials(serverId=$serverId, username=$username, accessToken=***, refreshToken=${if (refreshToken == null) "null" else "***"}, expiresAt=$expiresAt)"
}

