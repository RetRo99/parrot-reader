package com.retro99.reader.ui.tts

/**
 * Where prepared audio sits in the user's own Dropbox. Paths are plain ASCII (hashes only), so they
 * stay inside the write guard of lib/server-dropbox (`/Parrot/Prepared audio` and below).
 *
 * ```
 * /Parrot/Prepared audio/<book key>/book.json
 * /Parrot/Prepared audio/<book key>/<chapter hash>-<settings hash>.parrotaudio   (the archive)
 * /Parrot/Prepared audio/<book key>/<chapter hash>-<settings hash>.json          (its sidecar, written after)
 * ```
 *
 * Every function that builds a file path checks its inputs, so none can fall back to a folder; a delete
 * must go through [isFilePath], since the Run 1 guard itself allows deleting the root.
 */
internal object DropboxPreparedLayout {
    const val ROOT = "/Parrot/Prepared audio"
    const val ARCHIVE_EXTENSION = "parrotaudio"
    const val SIDECAR_EXTENSION = "json"
    const val BOOK_JSON = "book.json"

    private val KEY = Regex("[0-9a-f]{32}")
    private val HASH = Regex("[0-9a-f]{64}")
    private val FILE_NAME = Regex("(?:[0-9a-f]{64}-[0-9a-f]{64}\\.($ARCHIVE_EXTENSION|$SIDECAR_EXTENSION)|${Regex.escape(BOOK_JSON)})")

    /** The folder name for a book: the first 32 hex of Parrot's SHA-256 of the book file (`ContentHash`). */
    fun bookKey(fileSha256Hex: String): String {
        require(HASH.matches(fileSha256Hex)) { "not a SHA-256 in lower-case hex" }
        return fileSha256Hex.take(32)
    }

    fun bookFolder(bookKey: String): String {
        require(KEY.matches(bookKey)) { "bad book key" }
        return "$ROOT/$bookKey"
    }

    fun bookJsonPath(bookKey: String) = "${bookFolder(bookKey)}/$BOOK_JSON"

    fun archiveName(chapterHash: String, settingsHash: String) = fileName(chapterHash, settingsHash, ARCHIVE_EXTENSION)

    fun sidecarName(chapterHash: String, settingsHash: String) = fileName(chapterHash, settingsHash, SIDECAR_EXTENSION)

    fun archivePath(bookKey: String, chapterHash: String, settingsHash: String) =
        "${bookFolder(bookKey)}/${archiveName(chapterHash, settingsHash)}"

    fun sidecarPath(bookKey: String, chapterHash: String, settingsHash: String) =
        "${bookFolder(bookKey)}/${sidecarName(chapterHash, settingsHash)}"

    /** True only for exactly `<root>/<book key>/<one of the three file names>`; never the root or a book folder. */
    fun isFilePath(path: String): Boolean {
        val folder = path.substringBeforeLast('/', "")
        val name = path.substringAfterLast('/')
        return folder.startsWith("$ROOT/") && KEY.matches(folder.removePrefix("$ROOT/")) && FILE_NAME.matches(name)
    }

    private fun fileName(chapterHash: String, settingsHash: String, extension: String): String {
        require(HASH.matches(chapterHash) && HASH.matches(settingsHash)) { "bad hash" }
        return "$chapterHash-$settingsHash.$extension"
    }
}
