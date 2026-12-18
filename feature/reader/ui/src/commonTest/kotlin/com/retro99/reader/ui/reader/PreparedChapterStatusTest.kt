package com.retro99.reader.ui.reader

import com.retro99.reader.ui.tts.TtsChapterPreparationState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Design decision 6, the Contents list. Two rules the design states and this fixes here,
 * where they can be tested:
 *
 * - "Contents entries that point into the same file share one status", because prepared
 *   audio is stored per file: `chapter-3.xhtml#part-2` has the audio of
 *   `chapter-3.xhtml`, not audio of its own.
 * - The legend appears "only when at least one chapter is ready", so an empty list of
 *   ready chapters shows nothing rather than a promise about none.
 */
class PreparedChapterStatusTest {

    private val hrefs = listOf(
        "chapter-1.xhtml",
        "chapter-2.xhtml",
        "chapter-3.xhtml",
        "chapter-3.xhtml#part-2",
        "chapter-4.xhtml",
    )

    private fun statuses(
        ready: Set<String> = emptySet(),
        anotherVoice: Set<String> = emptySet(),
        preparation: TtsChapterPreparationState = TtsChapterPreparationState.Idle,
    ) = contentsChapterStatuses(
        hrefs = hrefs,
        readyHrefs = ready,
        anotherVoiceHrefs = anotherVoice,
        preparation = preparation,
    )

    // --- the headphones icon ----------------------------------------------------------

    @Test fun `a ready chapter is marked`() {
        val result = statuses(ready = setOf("chapter-1.xhtml"))
        assertEquals(PreparedChapterStatus.Ready(), result["chapter-1.xhtml"])
    }

    @Test fun `a complete chapter of another voice is ready and carries its secondary label`() {
        val result = statuses(
            ready = setOf("chapter-1.xhtml"),
            anotherVoice = setOf("chapter-1.xhtml"),
        )

        assertEquals(PreparedChapterStatus.Ready(anotherVoice = true), result["chapter-1.xhtml"])
    }

    @Test fun `a partial chapter of another voice stays partly ready - not ready`() {
        val result = contentsChapterStatuses(
            hrefs = hrefs,
            readyHrefs = emptySet(),
            anotherVoiceHrefs = setOf("chapter-1.xhtml"),
            preparation = TtsChapterPreparationState.Idle,
            partlyReadyPercents = mapOf("chapter-1.xhtml" to 37),
        )

        assertEquals(PreparedChapterStatus.PartlyReady(37), result["chapter-1.xhtml"])
    }

    @Test fun `a chapter with no audio is not in the map at all`() {
        assertNull(statuses(ready = setOf("chapter-1.xhtml"))["chapter-2.xhtml"])
    }

    @Test fun `two entries in the same file share one status`() {
        val result = statuses(ready = setOf("chapter-3.xhtml"))
        assertEquals(PreparedChapterStatus.Ready(), result["chapter-3.xhtml"])
        assertEquals(PreparedChapterStatus.Ready(), result["chapter-3.xhtml#part-2"])
    }

    @Test fun `a fragment entry alone still marks the whole file`() {
        // The audio was prepared for the file, whichever entry the user opened it from.
        val result = statuses(ready = setOf("chapter-3.xhtml#part-2"))
        assertEquals(PreparedChapterStatus.Ready(), result["chapter-3.xhtml"])
    }

    @Test fun `every ready chapter is marked - not only the first`() {
        val result = statuses(ready = setOf("chapter-1.xhtml", "chapter-4.xhtml"))
        assertEquals(
            listOf("chapter-1.xhtml", "chapter-4.xhtml"),
            result.filterValues { it is PreparedChapterStatus.Ready }.keys.sorted(),
        )
    }

    // --- "Preparing audio · <pct>" -----------------------------------------------------

    @Test fun `the chapter being prepared says how far it has got`() {
        val result = statuses(
            preparation = TtsChapterPreparationState.Running("chapter-4.xhtml", done = 42, total = 100),
        )
        assertEquals(PreparedChapterStatus.Preparing(42), result["chapter-4.xhtml"])
    }

    @Test fun `the percentage is whole`() {
        val result = statuses(
            preparation = TtsChapterPreparationState.Running("chapter-4.xhtml", done = 1, total = 300),
        )
        assertEquals(PreparedChapterStatus.Preparing(0), result["chapter-4.xhtml"])
    }

    @Test fun `preparing beats ready - because it is the newer truth`() {
        // A chapter being prepared again after a settings change is not "ready" now.
        val result = statuses(
            ready = setOf("chapter-4.xhtml"),
            preparation = TtsChapterPreparationState.Running("chapter-4.xhtml", done = 10, total = 100),
        )
        assertEquals(PreparedChapterStatus.Preparing(10), result["chapter-4.xhtml"])
    }

    @Test fun `a file being prepared shows it under its first entry only - RA-43`() {
        val result = statuses(
            preparation = TtsChapterPreparationState.Running("chapter-3.xhtml", done = 50, total = 100),
        )
        assertEquals(PreparedChapterStatus.Preparing(50), result["chapter-3.xhtml"])
        assertEquals(null, result["chapter-3.xhtml#part-2"])
    }

    @Test fun `a chapter preparing that is not in the contents marks nothing`() {
        val result = statuses(
            preparation = TtsChapterPreparationState.Running("chapter-99.xhtml", done = 50, total = 100),
        )
        assertTrue(result.isEmpty())
    }

    @Test fun `an empty chapter does not divide by zero`() {
        val result = statuses(
            preparation = TtsChapterPreparationState.Running("chapter-4.xhtml", done = 0, total = 0),
        )
        assertEquals(PreparedChapterStatus.Preparing(0), result["chapter-4.xhtml"])
    }

    @Test fun `a cancelling run still says it is preparing`() {
        val result = statuses(
            preparation = TtsChapterPreparationState.Running(
                "chapter-4.xhtml",
                done = 42,
                total = 100,
                isCancelling = true,
            ),
        )
        assertEquals(PreparedChapterStatus.Preparing(42), result["chapter-4.xhtml"])
    }

    @Test fun `a finished or failed run marks nothing by itself`() {
        assertTrue(statuses(preparation = TtsChapterPreparationState.Completed("chapter-4.xhtml")).isEmpty())
        assertTrue(statuses(preparation = TtsChapterPreparationState.Cancelled("chapter-4.xhtml")).isEmpty())
    }

    // --- the legend --------------------------------------------------------------------

    @Test fun `the legend shows once a chapter is ready`() {
        assertTrue(contentsShowsAudioLegend(statuses(ready = setOf("chapter-1.xhtml"))))
    }

    @Test fun `the legend stays away when nothing is ready`() {
        assertEquals(false, contentsShowsAudioLegend(statuses()))
    }

    @Test fun `a chapter only being prepared is not yet worth a legend`() {
        // The legend explains the headphones icon, and there is no icon yet.
        val result = statuses(
            preparation = TtsChapterPreparationState.Running("chapter-4.xhtml", done = 42, total = 100),
        )
        assertEquals(false, contentsShowsAudioLegend(result))
    }
}
