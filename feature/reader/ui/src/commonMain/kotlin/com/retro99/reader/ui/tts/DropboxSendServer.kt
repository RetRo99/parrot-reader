package com.retro99.reader.ui.tts

/**
 * The Dropbox server a send, and the account it is recorded under, both come from: the first one whose token is usable,
 * else the first, so its reconnect state is still reported. One function for the sink and the access check, so they never disagree.
 */
internal suspend fun <S> pickSendServer(servers: List<S>, needsReconnect: suspend (S) -> Boolean): S? =
    servers.firstOrNull { !needsReconnect(it) } ?: servers.firstOrNull()

/** The account a send is recorded under; a server saved without one falls back to its own id (logged), so the send is still recorded. */
internal fun sendAccountOf(serverId: String, instanceIds: List<String>, log: (String) -> Unit): String =
    instanceIds.firstOrNull { it.isNotBlank() } ?: serverId.also { log("Dropbox server has no account id") }

/**
 * The server every Dropbox call of a send goes to: the one the last access check chose while it is still enabled, so a
 * server that needs a reconnect mid-send fails the send (retried later) rather than moving the rest of it to another account.
 */
internal suspend fun sinkServerId(pinned: String?, enabledIds: List<String>, pick: suspend () -> String?): String? =
    pinned?.takeIf { it in enabledIds } ?: pick()
