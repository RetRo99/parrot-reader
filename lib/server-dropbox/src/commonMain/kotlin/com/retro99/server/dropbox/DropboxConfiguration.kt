package com.retro99.server.dropbox

/**
 * The Dropbox app key. It is a public identifier under PKCE; empty means Dropbox is off.
 * [redirectUri] must be on the app console's list exactly: the phones' scheme, or the web's page.
 */
class DropboxConfiguration(val appKey: String, val redirectUri: String = DropboxOAuth.DEFAULT_REDIRECT_URI) {
    val isConfigured: Boolean get() = appKey.isNotBlank()

    companion object {
        const val APP_KEY_METADATA_KEY = "com.retro99.parrot.DROPBOX_APP_KEY"
    }
}

/**
 * Every failure carries a fixed message. Dropbox's response text, URLs, file names, ids and
 * tokens never go into one: a library says a lot about a person, and these reach crash reports.
 */
sealed class DropboxException(message: String) : Exception(message) {
    class NotConfigured : DropboxException("Dropbox has no app key")
    class ReconnectRequired : DropboxException("Dropbox needs to be reconnected")
    class RateLimited(val retryAfterMs: Long) : DropboxException("Dropbox rate limit")
    class CursorReset : DropboxException("Dropbox cursor reset")
    class PathNotFound : DropboxException("Dropbox path not found")
    class Forbidden : DropboxException("Dropbox forbidden")
    /** The token lacks a scope the call needs (`files.content.write` for writes). */
    class MissingScope : DropboxException("Dropbox scope missing")
    class InsufficientSpace : DropboxException("Dropbox is full")
    /** [with] is what is in the way ("file", "folder", ...) when Dropbox says. */
    class WriteConflict(val with: String? = null) : DropboxException("Dropbox write conflict")
    /** A write outside /Parrot/Prepared audio was asked for; nothing was sent. */
    class OutsidePrefix : DropboxException("Dropbox write outside Parrot's folder")
    class TooLarge : DropboxException("File too large for one Dropbox upload")
    class Network : DropboxException("Dropbox network error")
    /** A ranged read was answered with the whole file (or not at all): the server ignores Range. */
    class RangeUnsupported : DropboxException("Dropbox ignored the byte range")
    /** The shelf's cache could not be read or saved; the sync stops where it was. */
    class Storage : DropboxException("Dropbox shelf storage error")
    class Http(val status: Int, val tag: String? = null) :
        DropboxException("Dropbox HTTP $status${tag?.let { " $it" }.orEmpty()}")
}
