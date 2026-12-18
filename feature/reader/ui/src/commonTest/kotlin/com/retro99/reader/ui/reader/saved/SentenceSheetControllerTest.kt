package com.retro99.reader.ui.reader.saved

import com.retro99.base.ui.translate.SentenceTranslator
import com.retro99.base.ui.translate.TranslationFailure
import com.retro99.base.ui.translate.TranslationResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

private class FakeTranslator(
    var have: MutableSet<String> = mutableSetOf(),
    var downloadResult: TranslationFailure? = null,
    var gate: CompletableDeferred<Unit>? = null,
    override val available: Boolean = true,
    private val languages: Set<String> = setOf("en", "de", "fr", "sl"),
) : SentenceTranslator {
    val downloads = mutableListOf<String>()
    override fun supports(language: String) = language in languages
    override fun modelSizeMb(language: String): Int? = 30
    override suspend fun downloaded() = have.toSet()
    override suspend fun download(language: String): TranslationFailure? {
        downloads += language
        gate?.await()
        if (downloadResult == null) have += language
        return downloadResult
    }
    override suspend fun delete(language: String) { have -= language }
    override suspend fun translate(text: String, from: String, to: String) = TranslationResult.Text("[$to] $text")
}

class SentenceSheetControllerTest {
    private fun TestScope.controller(translator: SentenceTranslator, shown: MutableList<SentenceSheetState?>, voices: Set<String> = setOf("en", "de")) =
        SentenceSheetController(translator, this, { it in voices }, { shown += it })

    private fun List<SentenceSheetState?>.phase() = last()!!.phase

    @Test fun `an unavailable browser pair never requests a model download`() = runTest {
        val shown = mutableListOf<SentenceSheetState?>()
        val translator = object : SentenceTranslator by FakeTranslator() {
            override suspend fun pairOffered(from: String, to: String) = false
        }
        controller(translator, shown).open("word", "en", "de")
        advanceUntilIdle()
        assertEquals(SentencePhase.Failed(TranslationFailure.Unsupported), shown.phase())
    }

    @Test fun `a missing model without a downloadable model returns a failure once`() = runTest {
        val shown = mutableListOf<SentenceSheetState?>()
        var attempts = 0
        val translator = object : SentenceTranslator by FakeTranslator(mutableSetOf("de")) {
            override suspend fun translate(text: String, from: String, to: String): TranslationResult {
                attempts++
                return TranslationResult.Failure(TranslationFailure.ModelMissing)
            }
        }
        controller(translator, shown).open("word", "en", "de")
        advanceUntilIdle()
        assertEquals(1, attempts)
        assertEquals(SentencePhase.Failed(TranslationFailure.ModelMissing), shown.phase())
    }

    @Test fun `a late native result for a previous selection cannot replace the new translation`() = runTest {
        val shown = mutableListOf<SentenceSheetState?>()
        val release = CompletableDeferred<Unit>()
        val translator = object : SentenceTranslator by FakeTranslator(mutableSetOf("de")) {
            override suspend fun translate(text: String, from: String, to: String): TranslationResult {
                if (text == "old") withContext(NonCancellable) { release.await() }
                return TranslationResult.Text(text.uppercase())
            }
        }
        val controller = controller(translator, shown)
        controller.open("old", "en", "de")
        runCurrent()
        controller.open("new", "en", "de")
        runCurrent()
        release.complete(Unit)
        advanceUntilIdle()
        assertEquals("new", shown.last()?.original)
        assertEquals("NEW", (shown.phase() as SentencePhase.Ready).translation)
    }

    @Test fun `a model that is there translates at once and says which voices exist`() = runTest {
        val shown = mutableListOf<SentenceSheetState?>()
        controller(FakeTranslator(mutableSetOf("de")), shown).open("Er geht nach Hause.", "de", "en")
        advanceUntilIdle()
        assertEquals(SentencePhase.Ready("[en] Er geht nach Hause.", originalVoice = true, translationVoice = true), shown.phase())
    }

    @Test fun `a missing model asks first with its size`() = runTest {
        val shown = mutableListOf<SentenceSheetState?>()
        controller(FakeTranslator(), shown).open("Hello.", "en", "de")
        advanceUntilIdle()
        assertEquals(SentencePhase.NeedsDownload(listOf("de"), 30), shown.phase())
    }

    @Test fun `two other languages ask for two models`() = runTest {
        val shown = mutableListOf<SentenceSheetState?>()
        controller(FakeTranslator(), shown).open("Bonjour.", "fr", "de")
        advanceUntilIdle()
        assertEquals(SentencePhase.NeedsDownload(listOf("fr", "de"), 60), shown.phase())
    }

    @Test fun `downloading then translates and shows each language on the way`() = runTest {
        val shown = mutableListOf<SentenceSheetState?>()
        val translator = FakeTranslator()
        val c = controller(translator, shown)
        c.open("Bonjour.", "fr", "de")
        advanceUntilIdle()
        c.download()
        advanceUntilIdle()
        assertEquals(listOf("fr", "de"), translator.downloads)
        assertEquals(listOf("fr", "de"), shown.filter { it?.phase is SentencePhase.Downloading }.map { (it!!.phase as SentencePhase.Downloading).language })
        assertIs<SentencePhase.Ready>(shown.phase())
    }

    @Test fun `a failed download says why and keeps the languages for Try again`() = runTest {
        val shown = mutableListOf<SentenceSheetState?>()
        val translator = FakeTranslator(downloadResult = TranslationFailure.Offline)
        val c = controller(translator, shown)
        c.open("Hello.", "en", "de")
        advanceUntilIdle()
        c.download()
        advanceUntilIdle()
        assertEquals(SentencePhase.Failed(TranslationFailure.Offline, listOf("de")), shown.phase())
        translator.downloadResult = null
        c.download()
        advanceUntilIdle()
        assertIs<SentencePhase.Ready>(shown.phase())
    }

    @Test fun `a download that is still running keeps showing Downloading until the engine finishes`() = runTest {
        val shown = mutableListOf<SentenceSheetState?>()
        val gate = CompletableDeferred<Unit>()
        val c = controller(FakeTranslator(gate = gate), shown)
        c.open("Hello.", "en", "de")
        advanceUntilIdle()
        c.download()
        advanceUntilIdle()
        assertIs<SentencePhase.Downloading>(shown.phase())
        gate.complete(Unit)
        advanceUntilIdle()
        assertIs<SentencePhase.Ready>(shown.phase())
    }

    @Test fun `on a metered connection the download asks about mobile data`() = runTest {
        val shown = mutableListOf<SentenceSheetState?>()
        val c = SentenceSheetController(FakeTranslator(), this, { true }, { shown += it }, isMetered = { true }, answers = com.retro99.base.network.MobileDataAnswers())
        c.open("Hello.", "en", "de")
        advanceUntilIdle()
        assertEquals(SentencePhase.NeedsDownload(listOf("de"), 30, metered = true), shown.phase())
    }

    @Test fun `on Wi-Fi the download asks the plain question`() = runTest {
        val shown = mutableListOf<SentenceSheetState?>()
        val c = SentenceSheetController(FakeTranslator(), this, { true }, { shown += it }, isMetered = { false }, answers = com.retro99.base.network.MobileDataAnswers())
        c.open("Hello.", "en", "de")
        advanceUntilIdle()
        assertEquals(SentencePhase.NeedsDownload(listOf("de"), 30, metered = false), shown.phase())
    }

    @Test fun `after Download now on mobile data the next sentence does not ask again this app run`() = runTest {
        val shown = mutableListOf<SentenceSheetState?>()
        val translator = FakeTranslator()
        val c = SentenceSheetController(translator, this, { true }, { shown += it }, isMetered = { true }, answers = com.retro99.base.network.MobileDataAnswers())
        c.open("Hello.", "en", "de")
        advanceUntilIdle()
        c.download()
        advanceUntilIdle()
        translator.have.clear()
        c.open("Hello again.", "en", "de")
        advanceUntilIdle()
        assertEquals(false, (shown.phase() as SentencePhase.NeedsDownload).metered)
    }

    @Test fun `a book without a language has nothing to translate from`() = runTest {
        val shown = mutableListOf<SentenceSheetState?>()
        controller(FakeTranslator(), shown).open("Hello.", null, "de")
        advanceUntilIdle()
        assertEquals(SentencePhase.NoBookLanguage, shown.phase())
    }

    @Test fun `a book already in the target language says so`() = runTest {
        val shown = mutableListOf<SentenceSheetState?>()
        controller(FakeTranslator(), shown).open("Hello.", "en-GB", "en")
        advanceUntilIdle()
        assertEquals(SentencePhase.SameLanguage, shown.phase())
    }

    @Test fun `a language the engine does not know is unsupported`() = runTest {
        val shown = mutableListOf<SentenceSheetState?>()
        controller(FakeTranslator(), shown).open("Hello.", "en", "xx")
        advanceUntilIdle()
        assertEquals(SentencePhase.Failed(TranslationFailure.Unsupported), shown.phase())
    }

    @Test fun `a blank sentence opens nothing`() = runTest {
        val shown = mutableListOf<SentenceSheetState?>()
        controller(FakeTranslator(), shown).open("   ", "en", "de")
        advanceUntilIdle()
        assertEquals(emptyList(), shown)
    }

    @Test fun `closing clears the sheet and a late result does not bring it back`() = runTest {
        val shown = mutableListOf<SentenceSheetState?>()
        val c = controller(FakeTranslator(mutableSetOf("de")), shown)
        c.open("Hello.", "en", "de")
        c.close()
        advanceUntilIdle()
        assertNull(shown.last())
    }

    @Test fun `no voice for the translation is reported so the sheet can say how to get one`() = runTest {
        val shown = mutableListOf<SentenceSheetState?>()
        controller(FakeTranslator(mutableSetOf("sl")), shown, voices = setOf("en")).open("Hello.", "en", "sl")
        advanceUntilIdle()
        assertEquals(SentencePhase.Ready("[sl] Hello.", originalVoice = true, translationVoice = false), shown.phase())
    }
}
