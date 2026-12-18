package com.retro99.reader.ui.playback.auto

import com.github.michaelbull.result.Ok
import com.retro99.books.domain.model.BookType
import com.retro99.reader.domain.model.ReaderSettingsDomainModel
import com.retro99.reader.ui.navigator.ReadAloudBook
import com.retro99.reader.ui.publication.EpubPublication
import com.retro99.reader.ui.tts.TtsVoice
import com.retro99.reader.ui.tts.TtsVoicePreparationStateHolder
import com.retro99.server.api.AuthenticatedRepositoryProvider
import com.retro99.server.api.ServerBook
import com.retro99.server.api.ServerBooksRepository
import com.retro99.server.api.ServerReaderRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CarReadAloudOfflineStartTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun `opening a downloaded server ebook reads its synced local place without touching the network`() = runTest {
        val server = "offline-server"
        val uuid = "ebook"
        val file = folder.newFile("book.epub")
        val item = ServerBook(uuid, server, "Downloaded", null, null, emptyList(), emptyList(), emptyList(), emptyList(),
            hasEbook = true, hasAudiobook = false, hasReadaloud = false)
        val books = mockk<ServerBooksRepository> { every { getBook(uuid) } returns flowOf(Ok(item)) }
        val reader = mockk<ServerReaderRepository> {
            coEvery { getPosition(uuid) } throws IllegalStateException("Downloaded playback contacted the server")
            coEvery { getLocalPosition(uuid) } returns Ok(null)
        }
        val provider = mockk<AuthenticatedRepositoryProvider> {
            coEvery { getBooksRepository(server) } returns books
            coEvery { getReaderRepository(server) } returns reader
        }
        val epub = mockk<EpubPublication>(relaxed = true) {
            every { language } returns "en"
            every { publication.readingOrder } returns emptyList()
        }
        val voice = TtsVoice("installed", "Installed", "en")
        val factory = CarReadAloudFactory(
            provider,
            publicationService = mockk { coEvery { openPublication(file.path, server, uuid, BookType.EBOOK) } returns Ok(epub) },
            ebookFiles = mockk { every { getCachedEbookPath(uuid, BookType.EBOOK) } returns file.path },
            getSettings = mockk { every { this@mockk.invoke() } returns flowOf(ReaderSettingsDomainModel()) },
            engine = mockk(), synthesizer = mockk {
                coEvery { awaitReady(any()) } returns true
                every { defaultVoice() } returns voice
                every { availableVoices() } returns listOf(voice)
            },
            systemSynthesizer = mockk { every { voiceInventoryChanges } returns emptyFlow() },
            placeStore = mockk {
                every { book(server, uuid, any(), any(), BookType.EBOOK, any()) } returns
                    ReadAloudBook(uuid, server, BookType.EBOOK, { item.title }, { null }, language = "en")
            },
            preparation = TtsVoicePreparationStateHolder(), saveProgress = mockk(), propagate = mockk(),
        )
        factory.prepare(server, uuid)
        coVerify(exactly = 1) { reader.getLocalPosition(uuid) }
        coVerify(exactly = 0) { reader.getPosition(any()) }
    }
}
