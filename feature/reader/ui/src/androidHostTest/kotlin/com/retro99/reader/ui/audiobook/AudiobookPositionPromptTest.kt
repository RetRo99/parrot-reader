package com.retro99.reader.ui.audiobook

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppError
import com.retro99.base.result.CompletableResult
import com.retro99.reader.domain.model.PositionDomainModel
import com.retro99.reader.domain.model.ReadingProgressResult
import com.retro99.reader.domain.model.conflictDecision
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The audiobook player's side of spec examples 1, 7, 8, 9 and 11. */
class AudiobookPositionPromptTest {
    private val resolvedLocal = mutableListOf<ReadingProgressResult.Conflict>()
    private val resolvedRemote = mutableListOf<ReadingProgressResult.Conflict>()
    private var writeFails = false
    private var storedGeneration = 7L
    private var latestArrival: PositionDomainModel? = null
    private var currentPlace: PositionDomainModel? = null
    private fun answer(): CompletableResult = if (writeFails) Err(AppError.NotFoundError("failed")) else Ok(Unit)
    private fun newPrompt() = AudiobookPositionPrompt(
        resolveLocal = { resolvedLocal += it; answer() },
        resolveRemote = { resolvedRemote += it; answer() },
        withCurrentGeneration = { it.copy(localPosition = it.localPosition.copy(localGeneration = storedGeneration)) },
        remoteName = "Parrot Cloud",
        thisDeviceName = "This phone",
        latestArrival = { latestArrival },
        currentPlace = { currentPlace },
    )
    private val prompt = newPrompt()

    private fun place(minutes: Int, observedAt: String, seconds: Int = 0) = PositionDomainModel(
        bookUuid = "book", serverId = "server", timestamp = null, createdAt = null, updatedAt = null,
        locatorHref = "t1.mp3", locatorType = null, locatorTitle = null, locatorTarget = null,
        audioTimestampMs = minutes * 60_000L + seconds * 1000L, chapterIndex = 0, progression = null, totalChapters = 1,
        totalDurationMs = 600 * 60_000L, totalProgression = minutes / 600.0, position = null,
        bookTimeMs = minutes * 60_000L + seconds * 1000L, observedAt = observedAt,
    )

    private fun conflict(local: PositionDomainModel, remote: PositionDomainModel) =
        ReadingProgressResult.Conflict(local, remote, conflictDecision(local, remote))

    private val mine = place(540, "2026-10-01T10:00:00Z")
    private val behindAndNewer = place(18, "2026-10-01T11:00:00Z")

    @Test fun `examples 1 and 8, a later position further behind asks with the dialog`() {
        val start = prompt.open(conflict(mine, behindAndNewer))
        assertNotNull(prompt.state.value.conflict)
        assertNull(prompt.state.value.settleBar)
        assertEquals(mine, start)
    }

    @Test fun `example 7, 30 seconds back shows nothing`() {
        val near = place(539, "2026-10-01T11:00:00Z", seconds = 30)
        assertEquals(mine, prompt.open(conflict(mine, near)))
        assertNull(prompt.state.value.conflict)
        assertNull(prompt.state.value.settleBar)
    }

    @Test fun `this device newer and further keeps its place and shows the Kept your place bar`() {
        val newerMine = place(540, "2026-10-01T12:00:00Z")
        val start = prompt.open(conflict(newerMine, place(300, "2026-10-01T11:00:00Z")))
        assertFalse(prompt.state.value.settleBar!!.movedToOther)
        assertEquals(newerMine, start)
        assertNull(prompt.state.value.conflict)
    }

    @Test fun `the other newer and further moves there and shows the Moved to bar`() {
        val other = place(560, "2026-10-01T12:00:00Z")
        val start = prompt.open(conflict(mine, other))
        assertTrue(prompt.state.value.settleBar!!.movedToOther)
        assertEquals(other, start)
    }

    @Test fun `nothing is saved before the open decision, so Play during the open-time sync keeps the saved place`() {
        var decided = false
        val opening = AudiobookPositionPrompt(
            resolveLocal = { answer() }, resolveRemote = { answer() }, withCurrentGeneration = { it },
            remoteName = "Parrot Cloud", thisDeviceName = "This phone", isDecided = { decided },
        )
        assertFalse(opening.shouldSave(place(0, "2026-10-01T12:00:00Z", seconds = 5)))
        decided = true
        assertEquals(mine, opening.open(ReadingProgressResult.Resolved(mine)))
        assertFalse(opening.shouldSave(mine))
        assertTrue(opening.shouldSave(place(541, "2026-10-01T12:00:00Z")))
    }

    @Test fun `nothing is saved while the dialog is up`() {
        prompt.open(conflict(mine, behindAndNewer))
        assertFalse(prompt.shouldSave(place(541, "2026-10-01T12:00:00Z")))
    }

    @Test fun `the dialog's choices are written through the resolve use case`() = runTest {
        val result = conflict(mine, behindAndNewer)
        prompt.open(result)
        assertEquals(behindAndNewer, prompt.choose(useLocal = false))
        assertEquals(listOf(result), resolvedRemote)
        assertNull(prompt.state.value.conflict)
        assertFalse(prompt.shouldSave(behindAndNewer))
        assertTrue(prompt.shouldSave(place(20, "2026-10-01T12:00:00Z")))

        val again = newPrompt()
        again.open(result)
        assertEquals(mine, again.choose(useLocal = true))
        assertEquals(listOf(result), resolvedLocal)
    }

    @Test fun `a failed write keeps the dialog open with an error and saves nothing`() = runTest {
        prompt.open(conflict(mine, behindAndNewer))
        writeFails = true
        assertNull(prompt.choose(useLocal = false))
        assertNotNull(prompt.state.value.conflict)
        assertTrue(prompt.state.value.error)
        assertFalse(prompt.state.value.isResolving)
        assertFalse(prompt.shouldSave(place(541, "2026-10-01T12:00:00Z")))
    }

    @Test fun `example 11, closing without moving saves nothing, moving does`() {
        val other = place(560, "2026-10-01T12:00:00Z")
        prompt.open(conflict(mine, other))
        prompt.restored(other)
        assertFalse(prompt.shouldSave(place(560, "2026-10-01T13:00:00Z")))
        assertTrue(prompt.shouldSave(place(561, "2026-10-01T13:00:00Z")))
        assertTrue(prompt.shouldSave(place(560, "2026-10-01T13:00:00Z")))
    }

    @Test fun `example 9 while playing, a position further behind shows the bar and Use goes there`() = runTest {
        prompt.open(ReadingProgressResult.Resolved(mine))
        prompt.arrived(mine, behindAndNewer)
        val bar = assertNotNull(prompt.state.value.settleBar)
        assertFalse(bar.movedToOther)
        assertEquals(behindAndNewer, bar.candidates.remotePosition)
        // Playing on is saved as usual while the bar is up.
        assertTrue(prompt.shouldSave(place(541, "2026-10-01T12:00:00Z")))
        // Use 18 min: written with the stored row's current generation; the place to seek to comes back.
        assertEquals(behindAndNewer, prompt.choose(useLocal = false, shown = prompt.state.value.settleBar))
        assertEquals(7L, resolvedRemote.single().localPosition.localGeneration)
        assertTrue(prompt.state.value.settleBar!!.movedToOther)
    }

    @Test fun `switch and undo from a startup notice use the latest saved generation`() = runTest {
        val newerMine = mine.copy(observedAt = "2026-10-01T12:00:00Z", localGeneration = 3L)
        prompt.open(conflict(newerMine, behindAndNewer))
        assertEquals(behindAndNewer, prompt.choose(useLocal = false, shown = prompt.state.value.settleBar))
        assertEquals(7L, resolvedRemote.single().localPosition.localGeneration)

        storedGeneration = 9L
        assertEquals(newerMine.audioTimestampMs, prompt.choose(useLocal = true, shown = prompt.state.value.settleBar)?.audioTimestampMs)
        assertEquals(9L, resolvedLocal.single().localPosition.localGeneration)
    }

    @Test fun `a tap on a replaced notice cannot apply a place the user never saw`() = runTest {
        prompt.open(ReadingProgressResult.Resolved(mine))
        prompt.arrived(mine, behindAndNewer)
        val shown = assertNotNull(prompt.state.value.settleBar)
        val newer = place(80, "2026-10-01T13:00:00Z")
        prompt.arrived(mine, newer)

        assertNull(prompt.choose(useLocal = false, shown = shown))
        assertTrue(resolvedRemote.isEmpty())
        assertEquals(newer, prompt.state.value.settleBar?.candidates?.remotePosition)
    }

    @Test fun `a failed undo offers the new cloud place from the actual current place`() = runTest {
        prompt.open(ReadingProgressResult.Resolved(mine))
        prompt.arrived(mine, behindAndNewer)
        assertEquals(behindAndNewer, prompt.choose(useLocal = false, shown = prompt.state.value.settleBar))
        currentPlace = behindAndNewer
        latestArrival = place(80, "2026-10-01T13:00:00Z")
        writeFails = true

        assertNull(prompt.choose(useLocal = true, shown = prompt.state.value.settleBar))
        val fresh = assertNotNull(prompt.state.value.settleBar)
        assertFalse(fresh.movedToOther)
        assertEquals(currentPlace, fresh.candidates.localPosition)
        assertEquals(latestArrival, fresh.candidates.remotePosition)
    }

    @Test fun `a transient failure keeps undo visible until a newer revision matches the current place`() = runTest {
        prompt.open(ReadingProgressResult.Resolved(mine))
        prompt.arrived(mine, behindAndNewer)
        assertEquals(behindAndNewer, prompt.choose(useLocal = false, shown = prompt.state.value.settleBar))
        val undo = assertNotNull(prompt.state.value.settleBar)
        currentPlace = behindAndNewer
        latestArrival = behindAndNewer
        writeFails = true

        assertNull(prompt.choose(useLocal = true, shown = prompt.state.value.settleBar))
        assertEquals(undo, prompt.state.value.settleBar)
        latestArrival = behindAndNewer.copy(remoteRevision = 11L)
        assertNull(prompt.choose(useLocal = true, shown = prompt.state.value.settleBar))
        assertNull(prompt.state.value.settleBar)
    }

    @Test fun `an arrival at the same place, or while the dialog is up, shows nothing`() {
        prompt.open(ReadingProgressResult.Resolved(mine))
        prompt.arrived(mine, place(540, "2026-10-01T11:00:00Z", seconds = 30))
        assertNull(prompt.state.value.settleBar)
        val asking = newPrompt()
        asking.open(conflict(mine, behindAndNewer))
        asking.arrived(mine, place(5, "2026-10-01T12:00:00Z"))
        assertNull(asking.state.value.settleBar)
        assertEquals(behindAndNewer, asking.state.value.conflict?.candidates?.remotePosition)
    }

    @Test fun `the bar goes away on dismiss`() {
        prompt.open(ReadingProgressResult.Resolved(mine))
        prompt.arrived(mine, behindAndNewer)
        prompt.dismissBar()
        assertNull(prompt.state.value.settleBar)
    }

    @Test fun `a close with nothing played since the last save saves nothing`() {
        val atPause = place(10, "2026-10-01T10:00:00Z")
        assertTrue(prompt.shouldSave(atPause))
        assertFalse(prompt.shouldSave(atPause.copy(audioTimestampMs = (atPause.audioTimestampMs ?: 0L) + 1000)))
    }

    @Test fun `a close after 30 seconds of playing saves`() {
        val atPause = place(10, "2026-10-01T10:00:00Z")
        assertTrue(prompt.shouldSave(atPause))
        assertTrue(prompt.shouldSave(place(10, "2026-10-01T10:01:00Z", seconds = 30)))
    }

    @Test fun `a pause just after a routine save still moves the linked copies, once, and never for the opened place`() {
        prompt.open(ReadingProgressResult.Resolved(mine))
        assertFalse(prompt.shouldPropagate(mine))
        val newTrack = mine.copy(chapterIndex = 1, audioTimestampMs = 0L)
        assertTrue(prompt.shouldSave(newTrack))
        val pausedAt = newTrack.copy(audioTimestampMs = 500L)
        assertFalse(prompt.shouldSave(pausedAt))
        assertTrue(prompt.shouldPropagate(pausedAt))
        assertFalse(prompt.shouldPropagate(pausedAt))
    }

    @Test fun `another track saves even at the same offset`() {
        val atPause = place(10, "2026-10-01T10:00:00Z")
        assertTrue(prompt.shouldSave(atPause))
        assertTrue(prompt.shouldSave(atPause.copy(chapterIndex = 1)))
    }
}
