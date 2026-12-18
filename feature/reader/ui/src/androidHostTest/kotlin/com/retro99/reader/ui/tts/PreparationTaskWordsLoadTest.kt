package com.retro99.reader.ui.tts

import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/** RA-19 review: iOS's "Preparing …" task words read from the app's real strings. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PreparationTaskWordsLoadTest {

    @Test
    fun `the real strings load and fill the chapter and the sentence numbers`() = runTest {
        val words = PreparationTaskWords.load()

        assertEquals("Preparing chapter audio", words.title(null))
        assertEquals("Preparing Chapter 3", words.title("Chapter 3"))
        assertEquals("Starting", words.starting)
        assertEquals("3 of 12 audio parts", words.progress(3, 12))
    }

    @Test
    fun `the English fallback says what the English strings say`() = runTest {
        val loaded = PreparationTaskWords.load()
        val fallback = PreparationTaskWords.ENGLISH

        assertEquals(loaded.title(null), fallback.title(null))
        assertEquals(loaded.title("Chapter 3"), fallback.title("Chapter 3"))
        assertEquals(loaded.starting, fallback.starting)
        assertEquals(loaded.progress(3, 12), fallback.progress(3, 12))
    }

    /** N2: iPhone's read-aloud range words come from these strings; its fallback (IosTtsController) says the same. */
    @Test
    fun `the chapter range words load from the strings Android uses`() = runTest {
        val words = ChapterRangeWords.load()

        assertEquals("Part One – Part Two", words.range("Part One", "Part Two"))
        assertEquals("Part One and 3 more", words.more("Part One", 3))
    }
}
