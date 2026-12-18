package com.retro99.server.parrotcloud

import com.retro99.server.api.SyncJson
import com.retro99.sync.domain.ProgressKind
import com.retro99.sync.domain.ProgressMutation
import com.retro99.sync.domain.ProgressPushResult
import com.retro99.sync.domain.ProgressSnapshot
import kotlinx.serialization.decodeFromString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** What the transport tells the engine about a Dropbox place the server refused or contested. */
class ParrotCloudDropboxRejectionTest {
    private val permanentReasons = listOf(
        "invalid_book_key", "position_required", "invalid_position", "invalid_source_device", "dropbox_position_limit",
    )

    @Test
    fun `the server's permanent Dropbox reasons are marked permanent`() {
        permanentReasons.forEach { reason ->
            val result = rejected(reason).toPushResult(dropbox())

            assertTrue(assertIs<ProgressPushResult.Rejected>(result).permanent, reason)
        }
    }

    @Test
    fun `any other Dropbox rejection is retried`() {
        listOf("rate_limited", "internal_error", null).forEach { reason ->
            val result = rejected(reason).toPushResult(dropbox())

            assertFalse(assertIs<ProgressPushResult.Rejected>(result).permanent, reason)
        }
    }

    @Test
    fun `a library write refused with the same words is still retried`() {
        permanentReasons.forEach { reason ->
            val result = rejected(reason).toPushResult(dropbox().copy(libraryBookId = "lib-1", remoteBookId = "lib-1"))

            assertFalse(assertIs<ProgressPushResult.Rejected>(result).permanent, reason)
        }
    }

    @Test
    fun `a rejection of a mutation that is no longer known is retried`() {
        val result = rejected("invalid_position").toPushResult(sent = null)

        assertFalse(assertIs<ProgressPushResult.Rejected>(result).permanent)
    }

    @Test
    fun `a Dropbox conflict answer decodes when the sent mutation is not found`() {
        val answer = SyncJson.decodeFromString<ParrotCloudMutationResponse>(
            """{"mutation_id":"m-1","status":"conflict","revision":9,"payload":$PULLED_PAYLOAD}""",
        )

        val result = answer.toPushResult(sent = null)

        val remote = assertIs<ProgressPushResult.Conflict>(result).remote
        assertEquals(KEY, remote.remoteBookId)
        assertEquals("9", remote.version)
    }

    private fun rejected(reason: String?) = ParrotCloudMutationResponse(
        mutationId = "m-1", status = "rejected", reason = reason,
    )

    private fun dropbox() = ProgressMutation(
        mutationId = "m-1", entityId = KEY, remoteBookId = KEY, libraryBookId = null, kind = ProgressKind.EBOOK,
        snapshot = ProgressSnapshot(
            timestamp = 1L, createdAt = null, updatedAt = null, locator = null, audioTimestampMs = null,
            chapterIndex = null, progression = 0.5, totalChapters = null, totalDurationMs = null,
            totalProgression = 0.5, position = null,
        ),
        baseVersion = null, observedAt = null,
    )

    private companion object {
        const val KEY = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
        const val PULLED_PAYLOAD =
            """{"book_key":"$KEY","position":{"timestamp":1,"progression":0.5,"totalProgression":0.5},"source_device":{"id":"d","name":"n"}}"""
    }
}
