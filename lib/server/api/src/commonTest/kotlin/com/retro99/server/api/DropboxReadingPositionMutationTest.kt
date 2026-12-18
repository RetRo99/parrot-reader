package com.retro99.server.api

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DropboxReadingPositionMutationTest {
    @Test
    fun `a book key is exactly 32 lowercase hex`() {
        assertTrue("a1b2c3d4e5f60718293a4b5c6d7e8f90".isBookKey())
        assertFalse("A1B2C3D4E5F60718293A4B5C6D7E8F90".isBookKey())
        assertFalse("a1b2c3d4e5f60718293a4b5c6d7e8f9".isBookKey())
        assertFalse("a1b2c3d4e5f60718293a4b5c6d7e8f900".isBookKey())
        assertFalse("11111111-1111-4111-8111-111111111111".isBookKey())
        assertFalse("a1b2c3d4e5f60718293a4b5c6d7e8f9\n".isBookKey())
    }

    @Test
    fun `the payload is stored under book_key and no library payload decodes it`() {
        val mutation = DropboxReadingPositionMutation(
            bookKey = KEY,
            position = place(),
            sourceDevice = SourceDeviceIdentity("device-1", "Pixel 9"),
        )

        val text = SyncJson.encodeToString(mutation)

        assertTrue("\"book_key\":\"$KEY\"" in text)
        assertEquals(mutation, SyncJson.decodeFromString<DropboxReadingPositionMutation>(text))
        assertFailsWith<kotlinx.serialization.SerializationException> {
            SyncJson.decodeFromString<LocalReadingPositionMutation>(text)
        }
    }

    @Test
    fun `a library payload does not decode as a Dropbox payload`() {
        val library = SyncJson.encodeToString(LocalReadingPositionMutation(bookUuid = "b", position = place()))

        assertFailsWith<kotlinx.serialization.SerializationException> {
            SyncJson.decodeFromString<DropboxReadingPositionMutation>(library)
        }
    }

    private fun place() = ServerPosition(
        bookUuid = KEY, serverId = "dropbox-device", timestamp = 1L, createdAt = null, updatedAt = null,
        locatorHref = "c.xhtml", locatorType = null, locatorTitle = null, locatorTarget = null,
        audioTimestampMs = null, chapterIndex = null, progression = 0.5, totalChapters = null,
        totalDurationMs = null, totalProgression = 0.5, position = null,
    )

    private companion object {
        const val KEY = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
    }
}
