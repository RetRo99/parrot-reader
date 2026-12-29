package com.retro99.reader.ui.reader

import com.retro99.reader.ui.model.PositionUiModel
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RestoredPositionSaveGuardTest {
    private val position = PositionUiModel(
        createdAt = null, href = "chapter.xhtml", type = "application/xhtml+xml", title = "Chapter",
        progression = 0.2, position = 1, totalProgression = 0.4, chapterIndex = 0, totalChapters = 10,
    )
    private val guard = RestoredPositionSaveGuard()

    @Test fun `ordinary reading saves when no restoration is pending`() {
        assertTrue(guard.shouldSave(position, null))
    }
    @Test fun `a first open with no place saves nothing until the person moves`() {
        val cover = position.copy(href = "cover.xhtml", progression = 0.0, totalProgression = 0.0)
        guard.restored(null)
        repeat(3) { assertFalse(guard.shouldSave(cover, null)) }
        assertTrue(guard.shouldSave(cover.copy(progression = 0.1), null))
        assertTrue(guard.shouldSave(cover, null))
    }
    @Test fun `a restored place the reader cannot land on saves nothing where it opens`() {
        guard.restored(position.copy(href = "", progression = null, totalProgression = 0.5))
        assertFalse(guard.shouldSave(position.copy(href = "cover.xhtml", progression = 0.0, totalProgression = 0.0), null))
        assertTrue(guard.shouldSave(position.copy(href = "cover.xhtml", progression = 0.1, totalProgression = 0.0), null))
    }
    @Test fun `a chapter only place is the same place as that chapters start and any page turn saves`() {
        guard.restored(position.copy(progression = null, totalProgression = 0.5))
        assertFalse(guard.shouldSave(position.copy(progression = 0.0, totalProgression = 0.456), null))
        assertTrue(guard.shouldSave(position.copy(progression = 0.2, totalProgression = 0.47), null))
    }
    @Test fun `a chapter only place stays unsaved when the first page report names an element and no progression`() {
        // Device log 2026-12-11: the first report was progression null, total 0.5, selector #ebm_caption19 p; the next progression 0.0, total 0.456.
        guard.restored(position.copy(progression = null, totalProgression = 0.5, cssSelector = null))
        assertFalse(guard.shouldSave(position.copy(progression = null, totalProgression = 0.5, cssSelector = "#ebm_caption19 p"), null))
        assertFalse(guard.shouldSave(position.copy(progression = 0.0, totalProgression = 0.45625, cssSelector = "#ebm_caption19 p"), null))
        assertTrue(guard.shouldSave(position.copy(progression = 0.3, totalProgression = 0.5, cssSelector = "#p9"), null))
    }
    @Test fun `a chapter only place saves a report with no progression at another book total`() {
        guard.restored(position.copy(progression = null, totalProgression = 0.5, cssSelector = null))
        assertTrue(guard.shouldSave(position.copy(progression = null, totalProgression = 0.52, cssSelector = "#p12"), null))
    }
    @Test fun `a first open with no place saves the first place read aloud reports`() {
        guard.restored(null)
        guard.readAloudReported()
        assertTrue(guard.shouldSave(position, null))
    }
    @Test fun `restored locator and repeat callbacks do not become new reading`() {
        guard.restored(position)
        repeat(3) { assertFalse(guard.shouldSave(position, null)) }
    }
    @Test fun `closing at the selected position does not repost remote progress`() {
        guard.restored(position)
        assertFalse(guard.shouldSave(position, null))
    }
    @Test fun `metadata only changes do not count as new reading`() {
        guard.restored(position)
        assertFalse(guard.shouldSave(position.copy(title = "Other title", totalChapters = 11), null))
    }
    @Test fun `a page turn resumes normal saves even when returning to the restored page`() {
        guard.restored(position)
        assertTrue(guard.shouldSave(position.copy(progression = 0.3), null))
        assertTrue(guard.shouldSave(position, null))
    }
    @Test fun `different chapter at the same percentage is new reading`() {
        guard.restored(position)
        assertTrue(guard.shouldSave(position.copy(href = "other.xhtml"), null))
    }
    @Test fun `different selector at the same percentage is new reading`() {
        guard.restored(position.copy(cssSelector = "#one"))
        assertTrue(guard.shouldSave(position.copy(cssSelector = "#two"), null))
    }
    @Test fun `this devices own place named by another element after a relayout is not new reading`() {
        val own = RestoredPositionSaveGuard(ownDeviceId = { "me" })
        own.restored(position.copy(cssSelector = "#one", sourceDeviceId = "me"))
        assertFalse(own.shouldSave(position.copy(cssSelector = "#two"), null))
        assertFalse(own.shouldSave(position.copy(cssSelector = "#one"), null))
        assertTrue(own.shouldSave(position.copy(cssSelector = "#two", progression = 0.3), null))
    }
    @Test fun `this devices own place with no progression still counts a different element as new reading`() {
        val own = RestoredPositionSaveGuard(ownDeviceId = { "me" })
        own.restored(position.copy(progression = null, cssSelector = "#one", sourceDeviceId = "me"))
        assertTrue(own.shouldSave(position.copy(progression = null, cssSelector = "#two"), null))
    }
    @Test fun `a place another device wrote still counts a different element as new reading`() {
        val other = RestoredPositionSaveGuard(ownDeviceId = { "me" })
        other.restored(position.copy(cssSelector = "#one", sourceDeviceId = "phone"))
        assertTrue(other.shouldSave(position.copy(cssSelector = "#two"), null))
    }
    @Test fun `restored audio is not re-saved until playback or seeking advances`() {
        guard.restored(position.copy(audioTimestampMs = 100L))
        assertFalse(guard.shouldSave(position, 100L))
        assertTrue(guard.shouldSave(position, 101L))
    }
    @Test fun `zero audio is equivalent to an absent audio checkpoint`() {
        guard.restored(position)
        assertFalse(guard.shouldSave(position, 0L))
    }
    @Test fun `restoring text without observing narration does not erase its audio checkpoint`() {
        guard.restored(position.copy(audioTimestampMs = 100L))
        assertFalse(guard.shouldSave(position, null))
    }
    @Test fun `each new conflict choice resets the restoration guard`() {
        guard.restored(position)
        val chosen = position.copy(progression = 0.8)
        assertTrue(guard.shouldSave(chosen, null))
        guard.restored(chosen)
        assertFalse(guard.shouldSave(chosen, null))
    }

    // Round 5, item 1: a hidden close (and a hidden page report) saves a place only when it differs from the last written one
    // (or the stored one) and read aloud has reported progress since the restore.
    @Test fun `a hidden close writes nothing when the place is the restored one`() {
        guard.restored(position)
        guard.readAloudReported()
        assertFalse(guard.movedOnSinceLastWrite(position))
    }
    @Test fun `a hidden close writes when read aloud moved on`() {
        guard.restored(position)
        guard.readAloudReported()
        assertTrue(guard.movedOnSinceLastWrite(position.copy(progression = 0.3, totalProgression = 0.45)))
    }
    @Test fun `a hidden close writes a move back inside the chapter`() {
        guard.restored(position)
        guard.readAloudReported()
        assertTrue(guard.movedOnSinceLastWrite(position.copy(progression = 0.1, totalProgression = 0.3)))
    }
    @Test fun `a hidden close writes a move back to the chapter before`() {
        guard.restored(position)
        guard.readAloudReported()
        assertTrue(guard.movedOnSinceLastWrite(position.copy(href = "before.xhtml", progression = 0.9, totalProgression = 0.35, chapterIndex = -1)))
    }
    @Test fun `a hidden close of a book never opened writes the first read aloud place`() {
        guard.readAloudReported()
        assertTrue(guard.movedOnSinceLastWrite(position))
    }
    @Test fun `a hidden close writes nothing for the place it already wrote`() {
        val moved = position.copy(progression = 0.3, totalProgression = 0.45)
        guard.restored(position)
        guard.readAloudReported()
        guard.wrote(moved)
        assertFalse(guard.movedOnSinceLastWrite(moved))
        guard.readAloudReported() // round 6: a later place counts once read aloud reports it
        assertTrue(guard.movedOnSinceLastWrite(moved.copy(progression = 0.35, totalProgression = 0.47)))
    }
    @Test fun `a hidden close writes nothing for a reset to the chapter start that read aloud did not cause`() {
        guard.restored(position)
        assertFalse(guard.movedOnSinceLastWrite(position.copy(progression = 0.0, totalProgression = 0.38)))
        assertFalse(guard.movedOnSinceLastWrite(position.copy(progression = 0.5, totalProgression = 0.6)))
    }
    @Test fun `a hidden close of a book never opened writes nothing before read aloud reported`() {
        assertFalse(guard.movedOnSinceLastWrite(position))
    }
    @Test fun `a new restore needs read aloud to report again`() {
        guard.restored(position)
        guard.readAloudReported()
        guard.restored(position.copy(progression = 0.8, totalProgression = 0.9))
        assertFalse(guard.movedOnSinceLastWrite(position))
    }

    // Round 6, item 2: read aloud's report belongs to the place it reported; a later reset it did not report is never saved.
    @Test fun `a reset to the chapter start after read aloud progress is not saved`() {
        val deep = position.copy(progression = 0.6, totalProgression = 0.46)
        guard.restored(position)
        guard.readAloudReported(at = deep)
        assertFalse(guard.movedOnSinceLastWrite(position.copy(progression = 0.0, totalProgression = 0.4)))
        assertTrue(guard.movedOnSinceLastWrite(deep))
    }
    @Test fun `a reload during read aloud is not saved whatever place it reports`() {
        val deep = position.copy(progression = 0.6, totalProgression = 0.46)
        guard.restored(position)
        guard.readAloudReported(at = deep, chapterHref = position.href) // round 7: a report carries the chapter the voice reads
        assertFalse(guard.movedOnSinceLastWrite(position.copy(href = "other.xhtml", progression = 0.0, totalProgression = 0.1)))
        assertFalse(guard.movedOnSinceLastWrite(position))
    }
    @Test fun `the first place of a book never opened is read aloud's even when it was not known at the report`() {
        guard.readAloudReported(at = null)
        assertTrue(guard.movedOnSinceLastWrite(position))
        assertFalse(guard.movedOnSinceLastWrite(position.copy(progression = 0.0, totalProgression = 0.0)))
    }
    @Test fun `a move back that read aloud reported is saved`() {
        guard.restored(position)
        val back = position.copy(progression = 0.1, totalProgression = 0.3)
        guard.readAloudReported(at = back)
        assertTrue(guard.movedOnSinceLastWrite(back))
    }
    @Test fun `a place read aloud reported after the last one is saved and a reset is not`() {
        val first = position.copy(progression = 0.3, totalProgression = 0.45)
        val second = position.copy(progression = 0.35, totalProgression = 0.47)
        guard.restored(position)
        guard.readAloudReported(at = first)
        guard.readAloudReported(at = second)
        assertTrue(guard.movedOnSinceLastWrite(second))
        assertFalse(guard.movedOnSinceLastWrite(position.copy(progression = 0.0, totalProgression = 0.4)))
    }

    // Round 7, item e: read aloud reports a sentence first (the reader still shows the old page); the page turn it causes comes after.
    @Test fun `the page turn after the report that caused it is read aloud's place`() {
        val turned = position.copy(progression = 0.7, totalProgression = 0.5)
        guard.restored(position)
        guard.readAloudReported(at = position)
        assertTrue(guard.movedOnSinceLastWrite(turned))
        assertTrue(guard.movedOnSinceLastWrite(turned), "asked again at the close it is still the place")
    }

    @Test fun `a reset to the chapter start after a report is not read aloud's place`() {
        guard.restored(position)
        guard.readAloudReported(at = position)
        assertFalse(guard.movedOnSinceLastWrite(position.copy(progression = 0.0, totalProgression = 0.25)))
    }

    @Test fun `a chapter hand-over turn to the next chapter after the report is read aloud's place`() {
        val next = position.copy(href = "chapter-4.xhtml", progression = 0.0, totalProgression = 0.4)
        guard.restored(position)
        guard.readAloudReported(at = position, chapterHref = "chapter-4.xhtml")
        assertTrue(guard.movedOnSinceLastWrite(next))
    }

    // Round 8, item 3: the assertion round 7 dropped. A place the reader had before read aloud's last report is no turn it caused.
    @Test fun `a place read aloud reported before the last one is not saved again`() {
        val first = position.copy(progression = 0.3, totalProgression = 0.45)
        val second = position.copy(progression = 0.35, totalProgression = 0.47)
        guard.restored(position)
        guard.readAloudReported(at = first)
        guard.readAloudReported(at = second)
        assertFalse(guard.movedOnSinceLastWrite(first), "a reload to the earlier place was taken for read aloud's")
        assertTrue(guard.movedOnSinceLastWrite(second))
    }

    @Test fun `a reload to the restored place after read aloud moved on is not saved`() {
        val turned = position.copy(progression = 0.7, totalProgression = 0.5)
        guard.restored(position)
        guard.readAloudReported(at = position)
        assertTrue(guard.movedOnSinceLastWrite(turned))
        guard.wrote(turned)
        guard.readAloudReported(at = turned)
        assertFalse(guard.movedOnSinceLastWrite(position), "the reload to the restored place was saved over the place read aloud reached")
    }

    // Round 8, item 3: the chapter the report names can still be the one that ended when the hand-over starts the next.
    @Test fun `a hand-over turn to the next chapter is read aloud's place although the report still names the chapter that ended`() {
        val deep = position.copy(progression = 0.9, totalProgression = 0.48)
        val next = position.copy(href = "chapter-4.xhtml", progression = 0.0, totalProgression = 0.5, chapterIndex = position.chapterIndex!! + 1)
        guard.restored(position)
        guard.readAloudReported(at = deep, chapterHref = position.href)
        assertTrue(guard.movedOnSinceLastWrite(next))
    }

    @Test fun `a reload to a far chapter is not read aloud's place whatever the report names`() {
        val deep = position.copy(progression = 0.9, totalProgression = 0.48)
        val far = position.copy(href = "chapter-9.xhtml", progression = 0.0, totalProgression = 0.9, chapterIndex = position.chapterIndex!! + 6)
        guard.restored(position)
        guard.readAloudReported(at = deep, chapterHref = position.href)
        assertFalse(guard.movedOnSinceLastWrite(far))
    }

    // Round 8, item 4: the voice itself went back to the first sentences of the chapter: the first page is its place, not a reset.
    @Test fun `a move back to the first page that read aloud reported is saved`() {
        val deep = position.copy(progression = 0.6, totalProgression = 0.46)
        val firstPage = position.copy(progression = 0.0, totalProgression = 0.4)
        guard.restored(position)
        guard.readAloudReported(at = deep, chapterHref = position.href, nearChapterStart = true)
        assertTrue(guard.movedOnSinceLastWrite(firstPage), "the voice went back to the chapter's first sentences and its page was dropped as a reset")
    }

    @Test fun `a reset to the first page while the voice reads deeper in the chapter is not saved`() {
        val deep = position.copy(progression = 0.6, totalProgression = 0.46)
        guard.restored(position)
        guard.readAloudReported(at = deep, chapterHref = position.href, nearChapterStart = false)
        assertFalse(guard.movedOnSinceLastWrite(position.copy(progression = 0.0, totalProgression = 0.4)))
    }

    @Test fun `the first sentences of a chapter are near its start and the deeper ones are not`() {
        assertTrue(isNearChapterStart(sentenceIndex = 0, sentenceCount = 400))
        assertTrue(isNearChapterStart(sentenceIndex = 19, sentenceCount = 400))
        assertFalse(isNearChapterStart(sentenceIndex = 20, sentenceCount = 400))
        assertFalse(isNearChapterStart(sentenceIndex = 200, sentenceCount = 400))
        assertTrue(isNearChapterStart(sentenceIndex = 0, sentenceCount = 3))
        assertFalse(isNearChapterStart(sentenceIndex = 1, sentenceCount = 3))
        assertTrue(isNearChapterStart(sentenceIndex = 0, sentenceCount = 0), "a chapter whose size is not known yet: its first sentence is near the start")
        assertFalse(isNearChapterStart(sentenceIndex = 7, sentenceCount = 0))
    }
}
