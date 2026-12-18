package com.retro99.reader.ui.tts

import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.model.TocItemUiModel
import com.retro99.reader.ui.navigator.ChapterTextSource
import com.retro99.reader.ui.navigator.ReadAloudBook
import com.retro99.reader.ui.navigator.ReadAloudSentencePlace
import com.retro99.reader.ui.playback.ListeningSession
import com.retro99.reader.ui.playback.ListeningSource
import com.retro99.reader.ui.playback.auto.CarReadAloudChapter
import com.retro99.reader.ui.playback.auto.CarReadAloudSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class CarReadAloudSessionTest {
    @Test
    fun `cold car selection stays silent until play and reads on through pause and chapter change`() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val directory = createTestDirectory("car-live-speech")
        val media = FakeReadAloudMediaSession()
        val player = FakeTtsEnginePlayer().apply { reportsPlaybackItself = true }
        val provider = FakeTtsEnginePlayerProvider(player)
        val engine = TtsReadAloudEngine(
            synthesizer = FakeTtsSynthesizer(), audioGenerator = FakeSentenceAudioSource(directory),
            mediaSession = media, playerProvider = provider, mainContext = StandardTestDispatcher(testScheduler),
        )
        val places = mutableListOf<ReadAloudSentencePlace>()
        val synced = mutableListOf<String>()
        val order = listOf("one.xhtml", "two.xhtml")
        val loadNextChapter = CompletableDeferred<Unit>()
        val source = object : ChapterTextSource {
            override fun chapterHrefs() = order
            override suspend fun chapterSource(chapterHref: String) = error("Unused")
            override suspend fun sentenceTexts(chapterHref: String) = error("Unused")
            override suspend fun readAloudSentences(chapterHref: String): List<TtsSentence> {
                if (chapterHref == order.last()) loadNextChapter.await()
                return listOf(TtsSentence(0, "s0", "First sentence of $chapterHref."), TtsSentence(1, "s1", "Second sentence of $chapterHref."))
            }
        }
        var released = 0
        val session = CarReadAloudSession(
            engine, ReadAloudBook("book", "server", BookType.EBOOK, { "A book" }, { null }, language = "en",
                saveSentencePlace = { places += it }), "A book", null, order.map { TocItemUiModel(it, it) },
            source, CarReadAloudChapter(order.first(), source.readAloudSentences(order.first()), 1), "system-en", 1f, 1f,
            saveProgress = { place, _, _, _ -> synced += place.href }, closePublication = { released++ },
        )
        try {
            assertNull(engine.currentSentence.value)
            assertTrue(player.items.isEmpty())
            assertTrue(session.play())
            runCurrent()
            assertTrue(session.ownsEngine)
            assertEquals("Second sentence of one.xhtml.", engine.currentSentence.value?.text)
            assertEquals(listOf("one.xhtml"), synced)
            assertEquals("one.xhtml", media.prepared.last())
            session.pause()
            assertFalse(engine.isSessionRunning.value)
            session.play()
            runCurrent()
            assertEquals("Second sentence of one.xhtml.", engine.currentSentence.value?.text)
            player.finishCurrentItem()
            runCurrent()
            val listening = ListeningSession("server", "book", BookType.EBOOK, ListeningSource.ReadAloud)
            assertTrue(engine.setListeningRate(listening, 1.25f))
            loadNextChapter.complete(Unit)
            runCurrent()

            assertEquals("First sentence of two.xhtml.", engine.currentSentence.value?.text)
            assertEquals(1.25f, engine.sessionRate)
            assertEquals(listOf("one.xhtml", "two.xhtml"), synced)
            assertEquals("two.xhtml", media.prepared.last())
            assertTrue(places.all { it.closed })
            assertEquals(0, provider.localPlayersCreated)
            // Closing a superseded car item must leave a freshly opened phone player's engine alone.
            engine.setPlaybackInfo(engine.playbackInfo!!.copy(bookTitle = "Phone"))
            session.close()
            session.close()
            runCurrent()
            assertEquals(1, released)
            assertEquals("Phone", engine.playbackInfo?.bookTitle)
        } finally {
            session.close()
            engine.close()
            Dispatchers.resetMain()
            directory.deleteTestTree()
        }
    }
}
