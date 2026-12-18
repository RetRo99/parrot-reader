package com.retro99.server.api

import com.retro99.database.api.books.PositionRecord
import kotlin.test.Test
import kotlin.test.assertEquals

class ServerPositionMappingTest {

    private val stored = PositionRecord(
        bookUuid = "book-1",
        libraryBookId = "lib-1",
        localGeneration = 7L,
        remoteRevision = 12L,
        timestamp = 1_700_000_000_000L,
        createdAt = "2026-10-01T10:00:00Z",
        updatedAt = "2026-10-02T11:00:00Z",
        locatorHref = "chapter3.xhtml",
        locatorType = "application/xhtml+xml",
        locatorTitle = "Chapter 3",
        locatorTarget = 4,
        cssSelector = "#p12",
        audioTimestampMs = 65_000L,
        chapterIndex = 2,
        progression = 0.25,
        totalChapters = 10,
        totalDurationMs = 3_600_000L,
        totalProgression = 0.4,
        position = 120,
        origin = PositionOrigin.Manual.value,
        observedAt = "2026-10-02T10:59:00Z",
        textAnchor = TextAnchor(before = "the words", after = "after it").toJson(),
        bookTimeMs = 1_265_000L,
        ebookLocationRaw = "epubcfi(/6/8)",
        sourceDeviceId = "device-1",
        deviceName = "Pixel",
    )

    @Test
    fun `a stored position keeps every field through a server position and back`() {
        val server = stored.toServerPosition(serverId = "server-1")

        assertEquals("server-1", server.serverId)
        assertEquals(stored, server.toPositionEntity(remoteRevision = 12L, localGeneration = 7L))
    }

    @Test
    fun `the server position can carry another book id`() {
        assertEquals("other", stored.toServerPosition(bookUuid = "other").bookUuid)
    }

    @Test
    fun `the reading position outbox payload keeps its stored shape`() {
        val mutation = LocalReadingPositionMutation(
            bookUuid = "book-1",
            position = stored.toServerPosition(serverId = "server-1"),
            sourceDevice = SourceDeviceIdentity(id = "device-1", name = "Pixel"),
        )

        // Queued rows from older builds and Parrot Cloud's outbox mapper read this exact JSON.
        val expected = """{"bookUuid":"book-1","position":{"bookUuid":"book-1","serverId":"server-1",""" +
            """"libraryBookId":"lib-1","timestamp":1700000000000,"createdAt":"2026-10-01T10:00:00Z",""" +
            """"updatedAt":"2026-10-02T11:00:00Z","locatorHref":"chapter3.xhtml",""" +
            """"locatorType":"application/xhtml+xml","locatorTitle":"Chapter 3","locatorTarget":4,""" +
            """"audioTimestampMs":65000,"chapterIndex":2,"progression":0.25,"totalChapters":10,""" +
            """"totalDurationMs":3600000,"totalProgression":0.4,"position":120,"cssSelector":"#p12",""" +
            """"remoteRevision":12,"bookTimeMs":1265000},""" +
            """"sourceDevice":{"id":"device-1","name":"Pixel"}}"""
        assertEquals(expected, SyncJson.encodeToString(LocalReadingPositionMutation.serializer(), mutation))
        assertEquals(mutation.copy(position = mutation.position.copy(
            origin = PositionOrigin.User,
            observedAt = null,
            textAnchor = null,
            ebookLocationRaw = null,
            deviceName = null,
            sourceDeviceId = null,
            localGeneration = 0L,
        )), SyncJson.decodeFromString(LocalReadingPositionMutation.serializer(), expected))
    }
}
