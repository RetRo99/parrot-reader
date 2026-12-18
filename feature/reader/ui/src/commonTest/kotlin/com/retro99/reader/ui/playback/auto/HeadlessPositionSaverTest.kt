package com.retro99.reader.ui.playback.auto

import com.retro99.reader.domain.model.PositionDomainModel
import com.retro99.reader.ui.reader.NarrationFilePlace
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HeadlessPositionSaverTest {

    private val saved = mutableListOf<PositionDomainModel>()
    private val propagated = mutableListOf<PositionDomainModel>()
    private val errors = mutableListOf<String>()
    private val narrationFiles = mutableListOf<String>()
    private var saveSucceeds = true
    private var propagationEnabled = true

    private val saver = HeadlessPositionSaver(
        save = { position ->
            saved += position
            saveSucceeds
        },
        // Stands in for PropagateToLinkedCopiesUseCase, which checks the setting itself.
        propagate = { position -> if (propagationEnabled) propagated += position },
        observedAt = { OBSERVED_AT },
        onError = { _, message -> errors += message },
        rememberNarrationFile = { narrationFiles += it },
    )

    @Test
    fun `the final save propagates once and is stamped with the observation time`() = runTest {
        // Given
        val position = position(audioMs = 42_000)

        // When
        saver.save(position, HeadlessSaveReason.Close)

        // Then
        assertEquals(listOf(position), saved)
        assertEquals(listOf(position.copy(observedAt = OBSERVED_AT)), propagated)
    }

    @Test
    fun `a pause propagates once`() = runTest {
        // Given
        val position = position(audioMs = 7_000)

        // When
        saver.save(position, HeadlessSaveReason.Pause)

        // Then
        assertEquals(1, saved.size)
        assertEquals(1, propagated.size)
    }

    @Test
    fun `periodic and chapter-end saves don't propagate`() = runTest {
        // Given
        val position = position(audioMs = 1_000)

        // When
        saver.save(position, HeadlessSaveReason.Periodic)
        saver.save(position(audioMs = 40_000), HeadlessSaveReason.ChapterEnd)

        // Then
        assertEquals(2, saved.size)
        assertTrue(propagated.isEmpty())
    }

    @Test
    fun `nothing propagates with the setting off`() = runTest {
        // Given
        propagationEnabled = false

        // When
        saver.save(position(audioMs = 1_000), HeadlessSaveReason.Pause)
        saver.save(position(audioMs = 5_000), HeadlessSaveReason.Close)

        // Then
        assertEquals(2, saved.size)
        assertTrue(propagated.isEmpty())
    }

    @Test
    fun `a failed save doesn't propagate`() = runTest {
        // Given
        saveSucceeds = false

        // When
        saver.save(position(audioMs = 1_000), HeadlessSaveReason.Close)

        // Then
        assertTrue(propagated.isEmpty())
    }

    @Test
    fun `a failing propagation is logged and never thrown`() = runTest {
        // Given
        val failing = HeadlessPositionSaver(
            save = { _ -> true },
            propagate = { _ -> error("boom") },
            observedAt = { OBSERVED_AT },
            onError = { _, message -> errors += message },
        )

        // When
        failing.save(position(audioMs = 1_000), HeadlessSaveReason.Close)

        // Then
        assertEquals(1, errors.size)
    }

    @Test
    fun `a paused session saves nothing every 30 seconds`() = runTest {
        // Given
        saver.save(position(audioMs = 7_000), HeadlessSaveReason.Pause)

        // When
        saver.save(position(audioMs = 7_000), HeadlessSaveReason.Periodic)
        saver.save(position(audioMs = 7_000), HeadlessSaveReason.Close)

        // Then
        assertEquals(1, saved.size)
        assertEquals(1, propagated.size)
    }

    @Test
    fun `a pause right after a periodic save still moves the linked copies`() = runTest {
        // Given
        saver.save(position(audioMs = 7_000), HeadlessSaveReason.Periodic)

        // When
        saver.save(position(audioMs = 7_000), HeadlessSaveReason.Pause)

        // Then
        assertEquals(1, saved.size)
        assertEquals(listOf(position(audioMs = 7_000).copy(observedAt = OBSERVED_AT)), propagated)
    }

    @Test
    fun `a playing session saves every 30 seconds`() = runTest {
        // When
        saver.save(position(audioMs = 7_000), HeadlessSaveReason.Periodic)
        saver.save(position(audioMs = 37_000), HeadlessSaveReason.Periodic)

        // Then
        assertEquals(2, saved.size)
    }

    @Test
    fun `a switch between narration files at the same offset still saves the new file`() = runTest {
        val first = position(audioMs = 500).copy(observedAt = "2026-10-01T09:59:00Z")
        val second = position(audioMs = 500)
        saver.save(first, HeadlessSaveReason.Periodic, "amber.m4a")
        saver.save(second, HeadlessSaveReason.Pause, "blue.m4a")
        saver.save(second, HeadlessSaveReason.Close, "blue.m4a")

        assertEquals(listOf(first, second.copy(observedAt = OBSERVED_AT)), saved)
        assertEquals(2, narrationFiles.size)
        val hint = narrationFiles.last()
        assertEquals("blue.m4a", NarrationFilePlace.fileForLocalSave(hint, "ch1.xhtml", 500, saved.last().observedAt, "phone", "phone"))
        assertNull(NarrationFilePlace.fileForLocalSave(hint, "ch1.xhtml", 500, first.observedAt, "phone", "phone"))
        assertNull(NarrationFilePlace.fileForLocalSave(hint, "ch1.xhtml", 500, saved.last().observedAt, "other-device", "phone"))
    }

    @Test
    fun `a failed save does not replace the local narration file`() = runTest {
        val position = position(audioMs = 500)
        saver.save(position, HeadlessSaveReason.Periodic, "amber.m4a")
        saveSucceeds = false
        saver.save(position, HeadlessSaveReason.Pause, "blue.m4a")

        assertEquals(listOf(NarrationFilePlace.encode("ch1.xhtml", 500, "amber.m4a", OBSERVED_AT)), narrationFiles)
    }

    private fun position(audioMs: Long) = PositionDomainModel(
        bookUuid = "book",
        serverId = "server",
        timestamp = 1L,
        createdAt = null,
        updatedAt = null,
        locatorHref = "ch1.xhtml",
        locatorType = "application/xhtml+xml",
        locatorTitle = null,
        locatorTarget = null,
        audioTimestampMs = audioMs,
        chapterIndex = null,
        progression = null,
        totalChapters = null,
        totalDurationMs = null,
        totalProgression = null,
        position = null,
    )

    private companion object {
        const val OBSERVED_AT = "2026-10-01T10:00:00Z"
    }
}
