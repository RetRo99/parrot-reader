package com.retro99.books.ui.detail

import com.retro99.base.formatByteSize
import com.retro99.base.server.ServerType
import com.retro99.base.result.AppError
import com.retro99.books.domain.model.BookHome
import com.retro99.books.domain.model.BookProgressInfoDomainModel
import com.retro99.books.domain.model.BookType
import com.retro99.books.domain.BookFileTransfer
import com.retro99.books.domain.CloudContentNotice
import com.retro99.books.domain.model.toBookDomainModel
import com.retro99.server.api.ServerBook
import com.retro99.books.ui.model.BookUiModel
import com.retro99.books.ui.model.MediaResourceUiModel
import com.retro99.books.ui.model.toUiModel
import com.retro99.reader.domain.model.DownloadState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BookDetailPresentationTest {
    @Test
    fun `readalong is the first download regardless of size or incoming order`() {
        val ebook = media(BookType.EBOOK)
        val readalong = media(BookType.READALOUD).copy(size = 1_288_490_189L)
        assertEquals(listOf(readalong, ebook), detailActionMedia(listOf(ebook, readalong)))
        assertEquals("1.2 GB", formatByteSize(readalong.size!!))
    }

    @Test
    fun `ebook and audiobook downloads put text first`() {
        val ebook = media(BookType.EBOOK)
        val audio = media(BookType.AUDIOBOOK)
        assertEquals(listOf(ebook, audio), detailActionMedia(listOf(audio, ebook)))
    }

    @Test
    fun `local format opens first and missing narration remains offered`() {
        val ebook = media(BookType.EBOOK).copy(state = DownloadState.Cached, canOpen = true)
        val readalong = media(BookType.READALOUD)
        assertEquals(listOf(ebook, readalong), detailActionMedia(listOf(ebook, readalong)))
        val downloading = readalong.copy(state = DownloadState.Downloading(0.3f))
        assertEquals(listOf(ebook, downloading), detailActionMedia(listOf(ebook, downloading)))
    }

    @Test
    fun `downloaded audiobook keeps missing text available`() {
        val audio = media(BookType.AUDIOBOOK).copy(state = DownloadState.Cached, canOpen = true)
        val ebook = media(BookType.EBOOK)
        assertEquals(listOf(audio, ebook), detailActionMedia(listOf(ebook, audio)))
    }

    @Test
    fun `downloaded readalong supports both reading and listening without another download`() {
        val readalong = media(BookType.READALOUD).copy(state = DownloadState.Cached, canOpen = true)
        assertEquals(listOf(readalong, readalong), detailActionMedia(listOf(readalong)))
        assertEquals(listOf(readalong, readalong),
            detailActionMedia(listOf(media(BookType.EBOOK), readalong)))
    }

    @Test
    fun `preparing and unavailable formats do not displace a usable download`() {
        val ebook = media(BookType.EBOOK)
        val preparing = media(BookType.READALOUD).copy(preparing = true, canDownload = false)
        assertEquals(listOf(ebook), detailActionMedia(listOf(ebook, preparing)))
        assertEquals(listOf(ebook), detailActionMedia(listOf(ebook,
            preparing.copy(preparing = false))))
    }

    @Test
    fun `comma separated tags become individual trimmed chips`() {
        assertEquals(listOf("Novela", "Fantástico"),
            detailTags(listOf("Novela, Fantástico", "", " Novela ")))
    }

    @Test
    fun `known chapter and duration reach detail progress unchanged`() {
        val ui = BookProgressInfoDomainModel("book", 0.72, null, true, false, false,
            chapterIndex = 4, totalChapters = 10, totalDurationMs = 3_600_000L,
            bookTimeMs = 2_592_000L).toUiModel()
        assertEquals(72, ui.progressPercent)
        assertEquals(4, ui.chapterIndex)
        assertEquals(10, ui.totalChapters)
        assertEquals(3_600_000L, ui.totalDurationMs)
        assertEquals(2_592_000L, ui.bookTimeMs)
    }

    private fun media(type: BookType) = DetailMedia(type, DownloadState.Idle, 3_145_728L,
        canOpen = false, canDownload = true, canRemove = false,
        awaitingUpload = false, preparing = false)

    @Test
    fun `download permission and remove permission respect each cloud availability`() {
        // Given
        val cases = listOf("None", "UploadPending", "Uploading", "UploadFailed", "Available")
        cases.forEach { availability ->
            listOf(false, true).forEach { onDevice ->
                val resource = resource(availability, onDevice)
                val book = book(listOf(resource))
                val state = BookDetailViewState(
                    book = book,
                    ebookDownloadState = if (onDevice) DownloadState.Cached else DownloadState.Idle,
                    libraryMediaActions = mapOf(BookType.EBOOK to resource.libraryActions(true)),
                    removableDownloadTypes = if (onDevice && availability == "Available")
                        setOf(BookType.EBOOK) else emptySet(),
                )
                // When
                val media = state.detailMedia().single()
                // Then
                assertEquals(onDevice, media.canOpen)
                assertEquals(!onDevice && availability == "Available", media.canDownload)
                assertEquals(onDevice && availability == "Available", media.canRemove)
                assertEquals(availability in setOf("UploadPending", "Uploading"),
                    media.awaitingUpload)
            }
        }
    }

    @Test
    fun `primary format size is not the sum of all downloads`() {
        // Given
        val ebook = resource("Available", false)
        val readalong = resource("Available", false).copy(mediaType = "readaloud", size = 178L)
        val state = BookDetailViewState(
            book = book(listOf(ebook, readalong)),
            libraryMediaActions = mapOf(
                BookType.EBOOK to ebook.libraryActions(true),
                BookType.READALOUD to readalong.libraryActions(true),
            ),
        )
        // When
        val media = state.detailMedia()
        // Then
        assertEquals(listOf(BookType.EBOOK, BookType.READALOUD), media.map { item -> item.type })
        assertEquals(4L, media.first().size)
        assertEquals(178L, media.last().size)
    }

    @Test
    fun `sub one percent domain conflict is preserved`() {
        // Given
        val domain = BookProgressInfoDomainModel("book", 0.42, 0.421, false, false, false)
        // When
        val ui = domain.toUiModel()
        // Then
        assertTrue(ui.hasConflict)
        assertFalse(domain.copy(remoteProgression = 0.42).toUiModel().hasConflict)
    }

    @Test
    fun `description cleanup and placeholder dates stay supported`() {
        // Given / When / Then
        assertEquals("Hello & goodbye.\n\nNext", plainTextDescription(
            "<p>Hello &amp; <b>goodbye</b>.</p><p>Next</p>",
        ))
        assertEquals(null, formatPublicationDate("0101-01-01"))
        assertEquals("2021", formatPublicationDate("2021-05-04T00:00:00Z"))
    }

    @Test
    fun `description entities and style blocks become text`() {
        // Given / When / Then
        assertEquals("It’s long — café…", plainTextDescription("<p>It&#8217;s long &mdash; caf&eacute;&hellip;</p>"))
        assertEquals("Shown", plainTextDescription("<style>p { color: red; }</style><p>Shown</p><script>x()</script>"))
        assertEquals("Intro\n\n\u2022 One\n\u2022 Two", plainTextDescription("<p>Intro</p><ul><li>One</li><li>Two</li></ul>"))
    }

    @Test
    fun `plain description keeps its line breaks`() {
        // Given / When / Then
        assertEquals("First line\nSecond\n\nNext & last", plainTextDescription("First line\nSecond\n\nNext & last"))
        assertEquals("Sizes S<M and L.\nSecond line", plainTextDescription("Sizes S<M and L.\nSecond line"))
    }

    @Test
    fun `all simultaneous transfers are visible without duplicate completed status`() {
        // Given
        val ebook = transfer("ebook", "upload", "transferring")
        val narration = transfer("readaloud", "upload", "pending")
        val failed = transfer("audiobook", "download", "failed")
        // When
        val visible = visibleDetailTransfers(listOf(ebook, narration, failed,
            ebook.copy(transferId = "old", state = "completed"),
            ebook.copy(transferId = "cancelled", state = "cancelled")))
        // Then
        assertEquals(listOf(ebook, narration, failed), visible)
    }

    @Test
    fun `a failed chapter audio upload is not shown as the book failing`() {
        // Given
        val chapterAudio = transfer("tts_prepared_audio", "upload", "failed")
        // When
        val visible = visibleDetailTransfers(listOf(chapterAudio))
        // Then
        assertEquals(emptyList(), visible)
    }

    @Test
    fun `preparing narration cannot open or download and metadata reaches the UI`() {
        // Given
        val server = ServerBook(
            uuid = "server-book",
            serverId = "storyteller",
            title = "Book",
            description = null,
            coverUrl = null,
            authors = emptyList(),
            narrators = listOf("Narrator"),
            series = emptyList(),
            tags = emptyList(),
            hasEbook = true,
            hasAudiobook = false,
            hasReadaloud = true,
            ebookFilepath = "/ebook.epub",
            readaloudFilepath = "/readalong.epub",
            ebookFileSize = 4L,
            language = "en",
            rating = 4.3f,
            audioDurationMs = 60000L,
            readaloudStatus = "processing",
            readaloudStage = "alignment",
            readaloudStageProgress = 0.35,
        )
        val ui = server.toBookDomainModel().toUiModel()
        // When
        val media = BookDetailViewState(book = ui,
            readaloudDownloadState = DownloadState.Cached).detailMedia()
        // Then
        assertTrue(media.last().preparing)
        assertFalse(media.last().canOpen)
        assertFalse(media.last().canDownload)
        assertEquals(listOf("Narrator"), ui.narrators)
        assertEquals("en", ui.language)
        assertEquals(4.3f, ui.rating)
        assertEquals(60000L, ui.audioDurationMs)
        assertEquals(4L, ui.mediaSizes[BookType.EBOOK])
        assertFalse((ui as BookUiModel.StorytellerBook).copy(narrationStatus = "ready")
            .narrationIsPreparing())
    }

    @Test
    fun `the web streams an Audiobookshelf audiobook and nothing else`() {
        val audiobook = ServerBook(
            uuid = "abs-book", serverId = "abs", title = "Book", description = null, coverUrl = null,
            authors = emptyList(), narrators = emptyList(), series = emptyList(), tags = emptyList(),
            hasEbook = false, hasAudiobook = true, hasReadaloud = false,
            audiobookFilepath = "/api/items/abs-book/file/1|/api/items/abs-book/file/2",
        ).toBookDomainModel().toUiModel() as BookUiModel.StorytellerBook
        val abs = audiobook.copy(serverType = ServerType.Audiobookshelf)
        assertTrue(abs.streamsAudiobook(web = true))
        assertFalse(abs.streamsAudiobook(web = false))
        assertFalse(audiobook.copy(serverType = ServerType.Storyteller).streamsAudiobook(web = true))
        assertFalse(abs.copy(audiobookFilepath = null).streamsAudiobook(web = true))
    }

    @Test
    fun `a streamed audiobook still needs the library's permission to open`() {
        val resource = resource("Available", onDevice = true).copy(mediaType = "audiobook")
        val book = book(listOf(resource)).copy(serverType = ServerType.Audiobookshelf)
        val allowed = BookDetailViewState(
            book = book,
            libraryMediaActions = mapOf(BookType.AUDIOBOOK to resource.libraryActions(true)),
        )
        assertTrue(allowed.detailMedia(web = true).single().canOpen)
        val forbidden = allowed.copy(
            libraryMediaActions = mapOf(BookType.AUDIOBOOK to resource.libraryActions(true).copy(open = false)),
        )
        assertFalse(forbidden.detailMedia(web = true).single().canOpen)
    }

    @Test
    fun `comparison preserves the pending format and listen entry mode`() {
        // Given
        val state = BookDetailViewState(pendingOpenBookType = BookType.READALOUD,
            pendingListenMode = true)
        // When
        val comparing = state.beginPositionComparison()
        val returned = comparing.returnFromPositionComparison()
        // Then
        assertTrue(comparing.comparingLinkedPositions)
        assertEquals(BookType.READALOUD, comparing.pendingOpenBookType)
        assertTrue(comparing.pendingListenMode)
        assertEquals(state, returned)
    }

    private fun transfer(media: String, direction: String, state: String) = BookFileTransfer(
        transferId = "$media-$direction",
        serverId = "parrot-cloud",
        libraryBookId = "book",
        direction = direction,
        mediaType = media,
        state = state,
        bytesTransferred = 45L,
        totalBytes = 100L,
        attemptCount = 1,
        lastError = null,
    )

    private fun resource(availability: String, onDevice: Boolean) = MediaResourceUiModel(
        mediaType = "ebook",
        localPath = if (onDevice) "/library/file.epub" else null,
        remoteAvailability = availability,
        size = 4L,
        contentHash = null,
        contentHashAlgorithm = null,
    )

    @Test
    fun `phone summary names a single format and counts only downloaded formats`() {
        // Given
        val single = BookDetailViewState(
            book = book(listOf(resource("Available", true))),
            ebookDownloadState = DownloadState.Cached,
        ).detailMedia()
        // When / Then
        assertEquals(PhoneMediaSummary(BookType.EBOOK, 1, 4L), phoneMediaSummary(single))
        val multiple = single + single.single().copy(type = BookType.READALOUD, size = 178L)
        assertEquals(PhoneMediaSummary(null, 2, 182L), phoneMediaSummary(multiple))
        val downloading = multiple.last().copy(state = DownloadState.Downloading(0.45f))
        assertEquals(PhoneMediaSummary(BookType.EBOOK, 1, 4L),
            phoneMediaSummary(single + downloading))
        assertEquals(null, phoneMediaSummary(single.map { item -> item.copy(size = null) }).size)
    }

    @Test
    fun `dismissing the last notice of a book with no copy leaves the page - other books stay`() {
        val notice = CloudContentNotice("n1", "book", "takedown", "2026-10-15")
        val bare = BookDetailViewState(book = book(emptyList()), cloudContentNotices = listOf(notice))
        assertTrue(bare.leavesWithNotice("n1"))
        assertFalse(bare.copy(cloudContentNotices = listOf(notice, notice.copy(id = "n2"))).leavesWithNotice("n1"))
        assertFalse(bare.copy(book = book(listOf(resource("Available", true)))).leavesWithNotice("n1"))
    }

    @Test
    fun `a shown book that stops existing leaves the page - other failures stay`() {
        val shown = BookDetailViewState(book = book(emptyList()))
        assertTrue(shown.leavesOnLoadFailure(AppError.NotFoundError("gone")))
        assertFalse(shown.leavesOnLoadFailure(AppError.ApiError(500)))
        assertFalse(BookDetailViewState().leavesOnLoadFailure(AppError.NotFoundError("never shown")))
    }

    private fun book(resources: List<MediaResourceUiModel>) = BookUiModel.LibraryBook(
        uuid = "book",
        serverId = "local",
        serverType = null,
        title = "Book",
        description = null,
        coverUrl = null,
        author = null,
        publicationDate = null,
        addedAt = "2026-10-01",
        lastOpenedAt = null,
        home = BookHome.ThisDevice,
        mediaResources = resources,
    )

    @Test
    fun `the missing-on-server note shows only when no copy on the phone opens`() {
        val book = ServerBook(
            uuid = "book-1", serverId = "server-1", title = "Pride", description = null, coverUrl = null,
            authors = emptyList(), narrators = emptyList(), series = emptyList(), tags = emptyList(),
            hasEbook = true, hasAudiobook = false, hasReadaloud = false,
            serverType = ServerType.Audiobookshelf, missingOnServer = true,
        ).toBookDomainModel().toUiModel()
        val notDownloaded = media(BookType.EBOOK)
        val downloaded = notDownloaded.copy(state = DownloadState.Cached, canOpen = true)

        assertTrue(showsMissingOnServerNote(book, listOf(notDownloaded)))
        // A copy downloaded earlier still opens: the server's flag is not about the phone's file.
        assertFalse(showsMissingOnServerNote(book, listOf(downloaded)))
        assertFalse(showsMissingOnServerNote(null, listOf(notDownloaded)))
    }

    @Test
    fun `a book the server no longer has offers no download`() {
        // QA-BUG-0313: the note says the files are gone, so the Download button must not sit beside it
        val book = ServerBook(
            uuid = "book-1", serverId = "server-1", title = "Alice", description = null, coverUrl = null,
            authors = emptyList(), narrators = emptyList(), series = emptyList(), tags = emptyList(),
            hasEbook = true, hasAudiobook = false, hasReadaloud = false, ebookFilepath = "/ebook.epub",
            serverType = ServerType.Audiobookshelf, missingOnServer = true,
        ).toBookDomainModel().toUiModel()

        val media = BookDetailViewState(book = book).detailMedia().single()

        assertFalse(media.canDownload)
        assertTrue(showsMissingOnServerNote(book, listOf(media)))
    }

    // QA-BUG-0422: a server book whose file cannot be fetched had a greyed Download and no word why.
    private fun serverAudiobook(missingOnServer: Boolean = false, filepath: String? = null) = ServerBook(
        uuid = "book-1", serverId = "server-1", title = "Pocahontas", description = null, coverUrl = null,
        authors = emptyList(), narrators = emptyList(), series = emptyList(), tags = emptyList(),
        hasEbook = false, hasAudiobook = true, hasReadaloud = false, audiobookFilepath = filepath,
        serverType = ServerType.Audiobookshelf, missingOnServer = missingOnServer,
    ).toBookDomainModel().toUiModel()

    @Test
    fun `a server audiobook that cannot be fetched says so and offers a retry`() {
        val book = serverAudiobook()
        val media = BookDetailViewState(book = book).detailMedia(web = false)
        assertFalse(media.single().canDownload)
        assertTrue(showsDownloadUnavailableNote(book, media))
    }

    @Test
    fun `the unavailable note is not shown when the file can be fetched or opened or the server says it is gone`() {
        val fetchable = serverAudiobook(filepath = "/audio.m4b")
        assertFalse(showsDownloadUnavailableNote(fetchable, BookDetailViewState(book = fetchable).detailMedia(web = false)))
        val gone = serverAudiobook(missingOnServer = true)
        assertFalse(showsDownloadUnavailableNote(gone, BookDetailViewState(book = gone).detailMedia(web = false)))
        val onPhone = serverAudiobook()
        assertFalse(showsDownloadUnavailableNote(onPhone, listOf(media(BookType.AUDIOBOOK).copy(state = DownloadState.Cached, canOpen = true, canDownload = false))))
        assertFalse(showsDownloadUnavailableNote(null, emptyList()))
    }
}
