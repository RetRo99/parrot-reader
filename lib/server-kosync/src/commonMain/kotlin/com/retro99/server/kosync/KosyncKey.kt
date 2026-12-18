package com.retro99.server.kosync

import okio.ByteString.Companion.encodeUtf8

/**
 * The key the kosync protocol sends instead of the password: the MD5 hex of the password's UTF-8 bytes
 * (KOReader `doRegister`/login do the same). It is as good as a password: it goes only into the
 * `x-auth-key` header and the register body, never a URL, a log line or an error message.
 */
fun kosyncKey(password: String): String = password.encodeUtf8().md5().hex()

/** A signed-in kosync user. [toString] hides the key, so an accidental print or log line cannot leak it. */
class KosyncAuth(val username: String, val key: String) {
    override fun toString(): String = "KosyncAuth(username=$username, key=***)"
}
