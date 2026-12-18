package com.retro99.server.api

import kotlinx.serialization.Serializable
import kotlin.test.Test
import kotlin.test.assertEquals

class SyncJsonTest {
    @Serializable
    private data class Row(val id: String, val percent: Int = 0, val kind: Kind = Kind.Book)

    private enum class Kind { Book, Audio }

    @Test
    fun `sync payloads keep the byte form the twelve copies wrote`() {
        assertEquals("""{"id":"a","percent":0,"kind":"Book"}""", SyncJson.encodeToString(Row.serializer(), Row("a")))
        // Unknown fields are skipped; an unknown enum value or a null falls back to the default.
        assertEquals(Row("b"), SyncJson.decodeFromString(Row.serializer(), """{"id":"b","percent":null,"kind":"Comic","extra":1}"""))
    }
}
