package com.retro99.reader.ui.reader.saved

import com.retro99.base.ui.translate.NoSentenceTranslator
import com.retro99.reader.ui.tts.FakeSentenceTranslator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class WarmTranslatorTest {
    @Test fun `a known value is returned at once`() = runTest {
        assertEquals("de", awaitKnown { "de" })
    }

    @Test fun `a value that shows up later is returned`() = runTest {
        var language: String? = null
        var got: String? = null
        val job = launch { got = awaitKnown { language } }
        runCurrent(); advanceTimeBy(1_200); runCurrent()
        language = "en"
        advanceTimeBy(5_000); runCurrent()
        assertEquals(false, job.isActive)
        assertEquals("en", got)
    }

    @Test fun `a value that never shows up ends the wait with null`() = runTest {
        var looks = 0
        val got = awaitKnown<String> { looks++; null }
        assertNull(got)
        assertEquals(true, looks in 2..12, "looks: $looks")
    }

    @Test fun `the translator is warmed for the book's language and the target`() = runTest {
        val translator = FakeSentenceTranslator()
        warmTranslator(translator, { "en-GB" }, "de")
        assertEquals(listOf("en" to "de"), translator.warmed)
    }

    @Test fun `the translator is warmed once the book's language becomes known`() = runTest {
        val translator = FakeSentenceTranslator()
        var language: String? = null
        val job = launch { warmTranslator(translator, { language }, "sl") }
        runCurrent(); advanceTimeBy(700); runCurrent()
        assertEquals(emptyList(), translator.warmed)
        language = "de"
        advanceTimeBy(5_000); runCurrent()
        assertEquals(listOf("de" to "sl"), translator.warmed)
        job.cancel()
    }

    @Test fun `nothing is warmed when the book never names its language`() = runTest {
        val translator = FakeSentenceTranslator()
        warmTranslator(translator, { null }, "de")
        assertEquals(emptyList(), translator.warmed)
    }

    @Test fun `nothing is warmed for the same language or without an engine`() = runTest {
        val translator = FakeSentenceTranslator()
        warmTranslator(translator, { "de" }, "de")
        assertEquals(emptyList(), translator.warmed)
        warmTranslator(NoSentenceTranslator, { "en" }, "de") // must simply return
    }

    @Test fun `a warmed translator is closed when the warm-up is cancelled`() = runTest {
        val translator = FakeSentenceTranslator()
        val job = launch { warmTranslator(translator, { "en" }, "de") }
        runCurrent()
        assertEquals(1, translator.warmed.size)
        job.cancel(); runCurrent()
        assertEquals(1, translator.closed)
    }

    @Test fun `a warmed translator is closed when bilingual is not on within the grace time`() = runTest {
        val translator = FakeSentenceTranslator()
        launch { warmTranslator(translator, { "en" }, "de", keepMs = 1_000) }
        runCurrent(); advanceTimeBy(900); runCurrent()
        assertEquals(0, translator.closed)
        advanceTimeBy(200); runCurrent()
        assertEquals(1, translator.closed)
    }

    @Test fun `a translator bilingual is using is not closed by the warm-up`() = runTest {
        val translator = FakeSentenceTranslator()
        val job = launch { warmTranslator(translator, { "en" }, "de", keepMs = 1_000, inUse = { true }) }
        runCurrent(); advanceTimeBy(2_000); runCurrent(); job.cancel(); runCurrent()
        assertEquals(0, translator.closed)
    }
}
