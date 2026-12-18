package com.retro99.reader.domain.usecase

import com.github.michaelbull.result.Ok
import com.github.michaelbull.result.get
import com.retro99.base.result.AppResult
import com.retro99.books.domain.BookFinish
import com.retro99.base.result.CompletableResult
import com.retro99.books.domain.BookLinksRepository
import com.retro99.database.api.sync.SyncOutboxEntry
import com.retro99.books.domain.model.BookType
import com.retro99.books.domain.model.links.BookLink
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.LinkDecision
import com.retro99.books.domain.model.links.LinkDecisionType
import com.retro99.reader.domain.ReaderSettingsRepository
import com.retro99.reader.domain.fakes.FakeBookDownloadManager
import com.retro99.reader.domain.fakes.FakeReaderRepository
import com.retro99.reader.domain.fakes.FakeRepositoryProvider
import com.retro99.reader.domain.fakes.FakeSyncOutboxDatabase
import com.retro99.reader.domain.fakes.serverPosition
import com.retro99.reader.domain.model.CurrentlyReadingDomainModel
import com.retro99.reader.domain.model.CustomReaderFontDomainModel
import com.retro99.reader.domain.model.ReaderSettingsDomainModel
import com.retro99.reader.domain.progress.RemotePositionStore
import com.retro99.server.api.ServerBook
import com.retro99.server.api.ServerBooksRepository
import com.retro99.server.api.ServerPosition
import com.retro99.server.api.ServerPositionLocalSource
import com.retro99.server.api.ServerType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The library list row, book details and the continue-reading card must show the same percent
 * for the same book. They all read the shared [RemotePositionStore]; these tests pin that they
 * do, so a book can never show one percent in the list and another on its details screen again.
 */
class BookProgressConsistencyTest {

    @Test
    fun `library list and book details show the same percent for the same book`() = runTest {
        // Given: no position on this device, so the remote value is the one shown
        val reader = FakeReaderRepository(serverId = SERVER_ID).apply {
            remote[BOOK_UUID] = serverPosition(BOOK_UUID, SERVER_ID, totalProgression = 0.79)
        }
        val fixture = fixture(reader)
        fixture.list.fetchRemoteProgress(fixture.list().first().get().orEmpty())
        assertEquals(79, fixture.listPercent())

        // When: the book is opened and the server has moved on since the library loaded
        reader.remote[BOOK_UUID] = serverPosition(BOOK_UUID, SERVER_ID, totalProgression = 0.88)
        val detailPercent = fixture.detailPercent()

        // Then: both surfaces show the same number, read from one source
        assertEquals(88, detailPercent)
        assertEquals(detailPercent, fixture.listPercent())
    }

    @Test
    fun `library list and book details carry when the shown position was read`() = runTest {
        val local = serverPosition(BOOK_UUID, SERVER_ID, totalProgression = 0.99, observedAt = "2026-10-20T10:00:00Z", timestamp = 5)
        val fixture = fixture(FakeReaderRepository(serverId = SERVER_ID), local = listOf(local))
        val expected = kotlin.time.Instant.parse("2026-10-20T10:00:00Z").toEpochMilliseconds()
        assertEquals(expected, fixture.list().first().get()?.single()?.progressInfo?.positionAtMillis)
        assertEquals(expected, fixture.detailPositionMillis())
    }

    @Test
    fun `library list and book details carry the copy's counted length`() = runTest {
        val local = serverPosition(BOOK_UUID, SERVER_ID, totalProgression = 0.985, observedAt = "2026-10-20T10:00:00Z", timestamp = 5)
        val length = com.retro99.books.domain.BookLength(words = 500_000)
        val fixture = fixture(FakeReaderRepository(serverId = SERVER_ID), local = listOf(local), lengths = mapOf(BOOK_UUID to length, "other" to com.retro99.books.domain.BookLength(words = 3)))
        assertEquals(length, fixture.list().first().get()?.single()?.progressInfo?.length)
        assertEquals(length, fixture.detailLength())
    }

    @Test
    fun `a failed fetch keeps every surface on the last known percent`() = runTest {
        val reader = FakeReaderRepository(serverId = SERVER_ID).apply {
            remote[BOOK_UUID] = serverPosition(BOOK_UUID, SERVER_ID, totalProgression = 0.88)
        }
        val fixture = fixture(reader)
        fixture.list.fetchRemoteProgress(fixture.list().first().get().orEmpty())
        assertEquals(88, fixture.listPercent())

        // When: the server can't be reached while the book is opened
        reader.remoteFails = true
        val detailPercent = fixture.detailPercent()

        // Then: nothing drops to zero and the surfaces still agree
        assertEquals(88, detailPercent)
        assertEquals(detailPercent, fixture.listPercent())
    }

    @Test
    fun `a remote position the user turned down is hidden on the list as on book details`() = runTest {
        // Given: the server has 79%, and this device kept its own place over exactly that snapshot
        val rejected = serverPosition(BOOK_UUID, SERVER_ID, totalProgression = 0.79, timestamp = 200L, remoteRevision = 9L)
        val reader = FakeReaderRepository(serverId = SERVER_ID).apply { remote[BOOK_UUID] = rejected }
        val fixture = fixture(reader, FakeSyncOutboxDatabase(mutableListOf(dismissal(rejected))))
        fixture.list.fetchRemoteProgress(fixture.list().first().get().orEmpty())

        // Then: neither surface shows the turned-down 79%
        assertEquals(null, fixture.detailPercent())
        assertEquals(null, fixture.listPercent())
    }

    // Seen on Parrot_A 2026-10-16: closing the player saved 58%, and book details fetched the
    // server's 57% (this device's own upload) before the urgent push landed: "Another device is at 57%".
    @Test
    fun `this device's older upload read back before its newer save is sent is not another device`() = runTest {
        val fixture = echoFixture(remoteAt = "2026-10-16T03:20:00Z", remote = 0.55, pending = true)
        assertEquals(false, fixture.showsOtherDevice())
    }

    // The server stores this device's upload slightly rounded (0.5797070069512545 for 0.579707006951255).
    @Test
    fun `this device's upload read back with rounding is not another device`() = runTest {
        val fixture = echoFixture(remoteAt = LOCAL_AT, remote = 0.5797070069512545, local = 0.579707006951255)
        assertEquals(false, fixture.showsOtherDevice())
    }

    @Test
    fun `another device's newer place still shows while this device has an unsent save`() = runTest {
        val further = echoFixture(remoteAt = "2026-10-16T03:40:00Z", remote = 0.70, pending = true)
        assertEquals(true, further.showsOtherDevice())
        val behind = echoFixture(remoteAt = "2026-10-16T03:40:00Z", remote = 0.40, pending = true)
        assertEquals(true, behind.showsOtherDevice())
    }

    @Test
    fun `an older place behind with nothing left to send still shows`() = runTest {
        val fixture = echoFixture(remoteAt = "2026-10-16T03:20:00Z", remote = 0.55, pending = false)
        assertEquals(true, fixture.showsOtherDevice())
    }

    // QA-BUG-0425: a chaptered single M4B said "Chapter 1 of 1" (it counted files).
    private fun audioPosition(file: Int, files: Int, bookTimeMs: Long) = serverPosition(BOOK_UUID, SERVER_ID, totalProgression = 0.5, audioMs = bookTimeMs, totalDurationMs = 840_000L)
        .copy(chapterIndex = file, totalChapters = files, bookTimeMs = bookTimeMs)

    private fun fourChapters() = listOf(
        com.retro99.server.api.audio.AudioChapter("One", 0, 200_000), com.retro99.server.api.audio.AudioChapter("Two", 200_000, 400_000),
        com.retro99.server.api.audio.AudioChapter("Three", 400_000, 600_000), com.retro99.server.api.audio.AudioChapter("Four", 600_000, 840_000),
    )

    @Test
    fun `book page counts the chapters of a single file audiobook not its files`() = runTest {
        val prefs = com.retro99.preferences.testing.InMemoryPreferences()
        com.retro99.reader.domain.audio.rememberChapters(prefs, SERVER_ID, BOOK_UUID, fourChapters())
        val fixture = fixture(FakeReaderRepository(serverId = SERVER_ID), local = listOf(audioPosition(0, 1, 450_000)), prefs = prefs)
        assertEquals(2 to 4, fixture.detailChapters())
    }

    @Test
    fun `book page says no chapter place for a single file with no chapters`() = runTest {
        val fixture = fixture(FakeReaderRepository(serverId = SERVER_ID), local = listOf(audioPosition(0, 1, 450_000)))
        assertEquals(null to null, fixture.detailChapters())
    }

    @Test
    fun `book page keeps the file place of a several file audiobook with no chapters`() = runTest {
        val fixture = fixture(FakeReaderRepository(serverId = SERVER_ID), local = listOf(audioPosition(2, 5, 450_000)))
        assertEquals(2 to 5, fixture.detailChapters())
    }

    private fun echoFixture(remoteAt: String, remote: Double, local: Double = 0.58, pending: Boolean = false): Fixture {
        val reader = FakeReaderRepository(serverId = SERVER_ID).apply {
            this.remote[BOOK_UUID] = serverPosition(BOOK_UUID, SERVER_ID, totalProgression = remote, observedAt = remoteAt)
        }
        val unsent = SyncOutboxEntry(
            "m2", SERVER_ID, SyncOutboxEntry.ENTITY_TYPE_READING_POSITION, BOOK_UUID, "upsert", "{}",
            null, LOCAL_AT, 0, null, null,
        )
        return fixture(
            reader,
            FakeSyncOutboxDatabase(if (pending) mutableListOf(unsent) else mutableListOf()),
            listOf(serverPosition(BOOK_UUID, SERVER_ID, totalProgression = local, observedAt = LOCAL_AT)),
        )
    }

    private fun dismissal(rejected: ServerPosition) = SyncOutboxEntry(
        "m1", SERVER_ID, SyncOutboxEntry.ENTITY_TYPE_READING_POSITION, BOOK_UUID, "upsert",
        """{"dismissedRemotePosition":${Json.encodeToString(ServerPosition.serializer(), rejected)}}""",
        null, "2026-10-15T08:00:00Z", 0, null, null,
    )

    private fun fixture(
        reader: FakeReaderRepository,
        outbox: FakeSyncOutboxDatabase = FakeSyncOutboxDatabase(),
        local: List<ServerPosition> = emptyList(),
        lengths: Map<String, com.retro99.books.domain.BookLength> = emptyMap(),
        prefs: com.retro99.preferences.testing.InMemoryPreferences = com.retro99.preferences.testing.InMemoryPreferences(),
    ): Fixture {
        val book = serverBook()
        val provider = FakeRepositoryProvider(
            readers = listOf(reader),
            books = listOf(singleBookRepository(book)),
        )
        val positions = FakePositions(local)
        val store = RemotePositionStore(provider)
        val conflicts = GetReadingProgressWithConflictUseCase(
            provider, com.retro99.reader.domain.fakes.FakePositionDatabase(), outbox,
            com.retro99.sync.domain.ProgressAccountResolver { it }, com.retro99.reader.domain.usecase.PositionChoiceStore(com.retro99.preferences.testing.InMemoryPreferences())
        )
        val list = ObserveAllBooksWithProgressUseCase(
            repositoryProvider = provider,
            readerSettingsRepository = FakeReaderSettings(),
            positionLocalSource = positions,
            bookLinksRepository = FakeLinks(),
            remotePositionStore = store,
            getReadingProgressWithConflictUseCase = conflicts,
            bookDownloadManager = FakeBookDownloadManager(),
            bookLengthsRepository = com.retro99.reader.domain.fakes.FakeBookLengths(lengths),
        )
        val detail = ObserveBookWithProgressUseCase(
            repositoryProvider = provider,
            readerSettingsRepository = FakeReaderSettings(),
            positionLocalSource = positions,
            remotePositionStore = store,
            getReadingProgressWithConflictUseCase = conflicts,
            bookLengthsRepository = com.retro99.reader.domain.fakes.FakeBookLengths(lengths),
            preferences = prefs,
        )
        return Fixture(list, detail)
    }

    private inner class Fixture(
        val list: ObserveAllBooksWithProgressUseCase,
        private val detail: ObserveBookWithProgressUseCase,
    ) {
        suspend fun listPercent(): Int? = list().first().get()
            ?.firstOrNull { entry -> entry.book.uuid == BOOK_UUID }
            ?.progressInfo
            ?.let { BookFinish.shownPercent(it.displayProgression, it.length) }

        suspend fun detailPercent(): Int? = detail(SERVER_ID, BOOK_UUID).first().get()
            ?.progressInfo
            ?.let { BookFinish.shownPercent(it.displayProgression, it.length) }

        suspend fun detailChapters(): Pair<Int?, Int?> = detail(SERVER_ID, BOOK_UUID).first().get()?.progressInfo
            .let { it?.chapterIndex to it?.totalChapters }

        suspend fun detailLength() = detail(SERVER_ID, BOOK_UUID).first().get()?.progressInfo?.length

        suspend fun detailPositionMillis(): Long? = detail(SERVER_ID, BOOK_UUID).first().get()?.progressInfo?.positionAtMillis

        /** Both surfaces' "another device" state; they must agree. */
        suspend fun showsOtherDevice(): Boolean {
            val onDetail = detail(SERVER_ID, BOOK_UUID).first().get()?.progressInfo?.hasConflict == true
            val onList = list().first().get()?.firstOrNull { it.book.uuid == BOOK_UUID }?.progressInfo?.hasConflict == true
            assertEquals(onDetail, onList, "book details and the library list disagree")
            return onDetail
        }
    }

    private fun serverBook() = ServerBook(
        uuid = BOOK_UUID,
        serverId = SERVER_ID,
        title = "Book",
        description = null,
        coverUrl = null,
        authors = emptyList(),
        narrators = emptyList(),
        series = emptyList(),
        tags = emptyList(),
        hasEbook = true,
        hasAudiobook = false,
        hasReadaloud = false,
        serverType = ServerType.Storyteller,
    )

    private fun singleBookRepository(book: ServerBook) = object : ServerBooksRepository {
        override val serverId: String = book.serverId
        override fun getBooks(): Flow<AppResult<List<ServerBook>>> = flowOf(Ok(listOf(book)))
        override fun getBook(uuid: String): Flow<AppResult<ServerBook>> = flowOf(Ok(book))
        override suspend fun saveBook(book: ServerBook): CompletableResult = Ok(Unit)
        override suspend fun searchBooks(query: String): AppResult<List<ServerBook>> = Ok(listOf(book))
    }

    private class FakePositions(private val local: List<ServerPosition> = emptyList()) : ServerPositionLocalSource {
        override suspend fun getPosition(bookUuid: String): AppResult<ServerPosition?> = Ok(null)
        override suspend fun savePosition(position: ServerPosition): CompletableResult = Ok(Unit)
        override suspend fun savePositionWithSync(
            position: ServerPosition,
            remoteAccountId: String,
        ): CompletableResult = Ok(Unit)
        override suspend fun getAllPositions(): AppResult<List<ServerPosition>> = Ok(local)
        override suspend fun deletePosition(bookUuid: String): CompletableResult = Ok(Unit)
        override fun observePosition(bookUuid: String): Flow<ServerPosition?> = emptyFlow()
        override fun observeAllPositions(): Flow<List<ServerPosition>> = flowOf(local)
    }

    private class FakeLinks : BookLinksRepository {
        override fun observeLinks(): Flow<List<BookLink>> = flowOf(emptyList())
        override fun observeDecisions(): Flow<Map<String, LinkDecision>> = flowOf(emptyMap())
        override suspend fun link(first: CopyKey, second: CopyKey): AppResult<BookLink> =
            error("not used")
        override suspend fun unlink(copy: CopyKey, blockSuggestions: Boolean): CompletableResult = error("not used")
        override suspend fun decide(
            first: CopyKey,
            second: CopyKey,
            decision: LinkDecisionType,
        ): CompletableResult = error("not used")
    }

    private class FakeReaderSettings : ReaderSettingsRepository {
        override suspend fun prepareEbook(
            bookUuid: String,
            ebookFilePath: String,
            bookType: BookType,
        ): AppResult<String> = error("not used")
        override fun getReaderSettings(): Flow<ReaderSettingsDomainModel> = emptyFlow()
        override suspend fun saveReaderSettings(settings: ReaderSettingsDomainModel) = Ok(Unit)
        override fun getCustomFonts(): Flow<List<CustomReaderFontDomainModel>> = emptyFlow()
        override suspend fun saveCustomFonts(fonts: List<CustomReaderFontDomainModel>) = Ok(Unit)
        override suspend fun isEbookCached(bookUuid: String, bookType: BookType): Boolean = false
        override suspend fun deleteEbookCache(bookUuid: String, bookType: BookType) = false
        override fun getCurrentlyReading(): CurrentlyReadingDomainModel? = null
        override fun observeCurrentlyReading(): Flow<CurrentlyReadingDomainModel?> =
            flowOf(null)
        override fun setCurrentlyReading(currentlyReading: CurrentlyReadingDomainModel) = Unit
        override fun clearCurrentlyReading() = Unit
    }

    private companion object {
        const val SERVER_ID = "st-1"
        const val BOOK_UUID = "book-1"
        const val LOCAL_AT = "2026-10-16T03:28:00Z"
    }
}
