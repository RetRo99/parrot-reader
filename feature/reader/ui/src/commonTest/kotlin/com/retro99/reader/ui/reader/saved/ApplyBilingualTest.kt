package com.retro99.reader.ui.reader.saved

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class SameLanguageTest {
    @kotlin.test.Test fun `a book already in the target language has nothing to translate`() {
        kotlin.test.assertTrue(sameLanguage("de-AT", "de"))
        kotlin.test.assertTrue(sameLanguage("en", "EN-gb"))
        kotlin.test.assertFalse(sameLanguage("en", "de"))
        kotlin.test.assertFalse(sameLanguage(null, "de"))
    }
}

class ApplyBilingualTest {
    @Test fun `turning on is tried again until read-aloud and the book language are ready`() = runTest {
        var ready = false
        val attempts = mutableListOf<Boolean>()
        val job = launch { applyBilingual(true) { on -> attempts += on; ready } }
        runCurrent()
        advanceTimeBy(1_600); runCurrent()
        assertEquals(true, job.isActive, "still waiting")
        ready = true
        advanceTimeBy(5_000); runCurrent()
        assertEquals(false, job.isActive, "it took once ready")
        assertEquals(true, attempts.size >= 3 && attempts.all { it })
    }

    @Test fun `turning on at once needs no retry`() = runTest {
        var attempts = 0
        applyBilingual(true) { attempts++; true }
        assertEquals(1, attempts)
    }

    @Test fun `turning off is one attempt even when nothing is ready`() = runTest {
        val attempts = mutableListOf<Boolean>()
        applyBilingual(false) { on -> attempts += on; false }
        assertEquals(listOf(false), attempts)
    }

    @Test fun `a newer mode ends the waiting`() = runTest {
        var attempts = 0
        val job = launch { applyBilingual(true) { attempts++; false } }
        runCurrent(); advanceTimeBy(2_000)
        job.cancel(); runCurrent()
        val seen = attempts
        advanceTimeBy(20_000); runCurrent()
        assertEquals(seen, attempts)
    }

    @Test fun `gives up for good when the book language never becomes known`() = runTest {
        var attempts = 0
        var took: Boolean? = null
        val job = launch { took = applyBilingual(true) { attempts++; false } }
        advanceTimeBy(300_000); runCurrent()
        assertEquals(false, job.isActive, "it must stop trying")
        assertEquals(false, took)
        assertEquals(true, attempts in 2..12, "bounded tries, was $attempts")
    }

    @Test fun `reports that it took`() = runTest {
        assertEquals(true, applyBilingual(true) { true })
        assertEquals(true, applyBilingual(false) { true })
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ListenControlsAvailabilityTest {
    @Test fun `the controls show when read-aloud is there at once`() = runTest {
        assertEquals(true, awaitReadsTranslations { true })
        assertEquals(false, awaitReadsTranslations { false })
    }

    @Test fun `the controls show when read-aloud becomes available later`() = runTest {
        var reads: Boolean? = null
        var got: Boolean? = null
        val job = launch { got = awaitReadsTranslations { reads } }
        runCurrent(); advanceTimeBy(1_200); runCurrent()
        assertEquals(true, job.isActive, "still looking for read-aloud")
        reads = true
        advanceTimeBy(5_000); runCurrent()
        assertEquals(true, got)
    }

    @Test fun `the controls stay hidden when there is never read-aloud`() = runTest {
        assertEquals(false, awaitReadsTranslations { null })
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class FollowLanguageModeTest {
    private val translator = com.retro99.reader.ui.tts.FakeSentenceTranslator()
    private val set = mutableListOf<List<Any?>>()
    private val hints = mutableListOf<com.retro99.reader.ui.tts.BilingualHint?>()
    private val setter = BilingualSetter { t, from, to, only -> set += listOf(t != null, from, to, only) }

    private fun TestScope.follow(
        mode: com.retro99.base.ui.translate.LanguageMode, bookLanguage: () -> String?, target: String = "de", controller: () -> BilingualSetter? = { setter },
    ) = launch { followLanguageMode(mode, translator, { target }, bookLanguage, controller, { hints += it }) }

    @Test fun `listen hands read-aloud the translation-only flag and bilingual does not`() = runTest {
        follow(com.retro99.base.ui.translate.LanguageMode.Listen, { "en" }).also { runCurrent() }.cancel()
        follow(com.retro99.base.ui.translate.LanguageMode.Bilingual, { "en" }).also { runCurrent() }.cancel()
        assertEquals(listOf<List<Any?>>(listOf(true, "en", "de", true), listOf(true, "en", "de", false)), set)
    }

    @Test fun `the same-language hint shows at once even while read-aloud is not there yet`() = runTest {
        val job = follow(com.retro99.base.ui.translate.LanguageMode.Listen, { "de" }, controller = { null })
        runCurrent()
        assertEquals(com.retro99.reader.ui.tts.BilingualHint.SameLanguage, hints.lastOrNull(), "hints: $hints")
        job.cancel()
    }

    @Test fun `the same-language hint shows once the book names its language`() = runTest {
        var language: String? = null
        val job = follow(com.retro99.base.ui.translate.LanguageMode.Bilingual, { language }, controller = { null })
        runCurrent(); advanceTimeBy(1_200); runCurrent()
        assertEquals(null, hints.lastOrNull())
        language = "de-AT"
        advanceTimeBy(5_000); runCurrent()
        assertEquals(com.retro99.reader.ui.tts.BilingualHint.SameLanguage, hints.lastOrNull(), "hints: $hints")
        job.cancel()
    }

    @Test fun `a book in another language gets no same-language hint and the sheet-only mode none either`() = runTest {
        follow(com.retro99.base.ui.translate.LanguageMode.Listen, { "en" }).also { runCurrent() }.cancel()
        follow(com.retro99.base.ui.translate.LanguageMode.Sheet, { "de" }).also { runCurrent() }.cancel()
        assertEquals(listOf<com.retro99.reader.ui.tts.BilingualHint?>(null, null), hints)
    }

    @Test fun `a book that never names its language says so after the wait`() = runTest {
        follow(com.retro99.base.ui.translate.LanguageMode.Listen, { null }).also { advanceUntilIdle() }
        assertEquals(com.retro99.reader.ui.tts.BilingualHint.NoLanguage, hints.lastOrNull(), "hints: $hints")
    }
}
