package com.retro99.server.parrotcloud

import com.retro99.database.api.library.CopyFingerprintEntity
import com.retro99.database.api.library.LibraryBookEntity
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** QA-BUG-0678: a Dropbox twin is known by its file matching a Dropbox copy, not by its placeholder title. */
class DropboxTwinLinkTest {
    private fun book(title: String, hash: String? = "h1") =
        LibraryBookEntity("lib", title, addedAt = "2026-01-01", sourceContentHash = hash, sourceContentHashAlgorithm = "sha256")

    private fun print(server: String, hash: String = "h1") =
        CopyFingerprintEntity(server, "copy", "ebook", "sha256", hash, 1L, "2026-01-01")

    @Test
    fun `a twin with an edited title is still a twin when a Dropbox copy holds its file`() {
        assertTrue(isLinkedToDropboxCopy(book("My own title"), listOf(print("dbx")), setOf("dbx")))
    }

    @Test
    fun `a copy on another server or another file does not make a twin`() {
        assertFalse(isLinkedToDropboxCopy(book("Emma"), listOf(print("storyteller-1")), setOf("dbx")))
        assertFalse(isLinkedToDropboxCopy(book("Emma"), listOf(print("dbx", hash = "other")), setOf("dbx")))
        assertFalse(isLinkedToDropboxCopy(book("Emma", hash = null), listOf(print("dbx")), setOf("dbx")))
    }
}
