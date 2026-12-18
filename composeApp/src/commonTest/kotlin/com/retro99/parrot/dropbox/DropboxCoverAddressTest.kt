package com.retro99.parrot.dropbox

import kotlin.test.Test
import kotlin.test.assertEquals

/** The shelf loads a Dropbox cover by this address: a phone's file, or the web's address in the browser's book store. */
class DropboxCoverAddressTest {
    @Test
    fun `a phone's cover file gets a file address as today`() {
        assertEquals("file:///data/covers/b1.png", dropboxCoverAddress("/data/covers/b1.png"))
        assertEquals("file:///data/covers/b1.png", dropboxCoverAddress("file:///data/covers/b1.png"))
    }

    @Test
    fun `a web cover address is kept as it is`() {
        assertEquals("http://localhost:8771/books/abc/cover.jpg", dropboxCoverAddress("http://localhost:8771/books/abc/cover.jpg"))
        assertEquals("https://parrot.example/books/dropbox-covers/b1", dropboxCoverAddress("https://parrot.example/books/dropbox-covers/b1"))
    }
}
