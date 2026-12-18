package com.retro99.server.dropbox

import okio.ByteString.Companion.encodeUtf8

object DropboxBookIds {
    /** A book id that is stable for one account and file and holds neither a name nor a Dropbox id. */
    fun bookUuid(accountId: String, fileId: String): String =
        "$accountId:$fileId".encodeUtf8().sha256().hex().take(32)
}
