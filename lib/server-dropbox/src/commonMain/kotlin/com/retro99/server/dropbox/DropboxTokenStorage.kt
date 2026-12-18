package com.retro99.server.dropbox

/** How this platform keeps the refresh token at rest. */
interface DropboxTokenStorage {
    suspend fun seal(token: String): String

    /** Null when [stored] cannot be opened here (another browser's copy, a wiped key): no usable sign-in. */
    suspend fun open(stored: String): String?

    /** The phones: stored as given, in their own encrypted settings. */
    object Plain : DropboxTokenStorage {
        override suspend fun seal(token: String) = token
        override suspend fun open(stored: String) = stored
    }
}
