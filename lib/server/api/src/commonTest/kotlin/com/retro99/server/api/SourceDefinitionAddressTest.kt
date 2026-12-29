package com.retro99.server.api

import com.retro99.base.server.ServerAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SourceDefinitionAddressTest {
    @Test
    fun everyTrailingSlashIsDroppedAsServerAddressDoesAndTheRowNameIsTheSame() {
        for (typed in listOf("https://Host.example.org/books///", "https://host.example.org:443/books/", "host.example.org/books//")) {
            assertEquals("https://host.example.org/books", SourceDefinition.canonicalUrl(typed), typed)
            assertTrue(ServerAddress.sameServer(typed.let { if ("://" in it) it else "https://$it" }, "https://host.example.org/books"), typed)
            assertEquals(
                SourceDefinition.nameOf(ServerType.Audiobookshelf, "https://host.example.org/books", emptyList(), ByteArray(16) { it.toByte() }),
                SourceDefinition.nameOf(ServerType.Audiobookshelf, typed, emptyList(), ByteArray(16) { it.toByte() }),
                typed,
            )
        }
    }
}
