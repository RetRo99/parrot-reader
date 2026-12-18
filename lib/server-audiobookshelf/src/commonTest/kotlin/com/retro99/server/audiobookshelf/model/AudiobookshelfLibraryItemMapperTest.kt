package com.retro99.server.audiobookshelf.model

import com.retro99.server.api.ServerBookSeries
import com.retro99.server.api.audio.AudioChapter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AudiobookshelfLibraryItemMapperTest {

    @Test
    fun `toDomain maps the identifiers and language used to suggest links`() {
        // Given
        val cases = listOf(
            metadata(isbn = "9780261102217", asin = "B007978NPG", language = "English") to
                Triple("9780261102217", "B007978NPG", "English"),
            metadata(isbn = " ", asin = "", language = null) to Triple(null, null, null),
            metadata(isbn = null, asin = null, language = "de") to Triple(null, null, "de"),
        )

        cases.forEach { (metadata, expected) ->
            // When
            val book = AudiobookshelfLibraryItemApiModel(
                id = "item-1",
                media = AudiobookshelfMediaApiModel(metadata = metadata),
            ).toDomain(serverId = "abs-1", baseUrl = "http://example.com")

            // Then
            assertEquals(expected, Triple(book.isbn, book.asin, book.language), "for $metadata")
        }
    }

    @Test
    fun `an item whose files are missing on the server offers no download and says so`() {
        // QA-BUG-0188
        fun item(missing: Boolean?) = AudiobookshelfLibraryItemApiModel(
            id = "item-1",
            isMissing = missing,
            media = AudiobookshelfMediaApiModel(
                numAudioFiles = 1,
                audioFiles = listOf(AudiobookshelfAudioFileApiModel(ino = "9", duration = 60.0)),
            ),
        ).toDomain(serverId = "abs-1", baseUrl = null)

        val missing = item(true)
        assertEquals(true, missing.missingOnServer)
        assertNull(missing.audiobookFilepath)
        assertNull(missing.ebookFilepath)

        val present = item(null)
        assertEquals(false, present.missingOnServer)
        assertEquals("/api/items/item-1/file/9", present.audiobookFilepath)
    }

    @Test
    fun `an audio file's extension rides on its download path from its file name or its mime type`() {
        // QA-BUG-0592: the downloader keeps it, so the saved track and an import of the same file hash alike.
        val book = AudiobookshelfLibraryItemApiModel(
            id = "item-1",
            media = AudiobookshelfMediaApiModel(
                numAudioFiles = 4,
                audioFiles = listOf(
                    AudiobookshelfAudioFileApiModel(ino = "1", metadata = AudiobookshelfFileMetadataApiModel(filename = "01.MP3", ext = ".mp3")),
                    AudiobookshelfAudioFileApiModel(ino = "2", metadata = AudiobookshelfFileMetadataApiModel(filename = "two.m4a")),
                    AudiobookshelfAudioFileApiModel(ino = "3", mimeType = "audio/mpeg"),
                    AudiobookshelfAudioFileApiModel(ino = "4"),
                ),
            ),
        ).toDomain(serverId = "abs-1", baseUrl = null)

        assertEquals(
            "/api/items/item-1/file/1?ext=mp3|/api/items/item-1/file/2?ext=m4a|/api/items/item-1/file/3?ext=mp3|/api/items/item-1/file/4",
            book.audiobookFilepath,
        )
    }

    @Test
    fun `a single item's authors and narrators lists reach the book`() {
        // /api/items/{id} has lists, not the list view's authorName and narratorName
        val book = AudiobookshelfLibraryItemApiModel(
            id = "item-1",
            media = AudiobookshelfMediaApiModel(
                metadata = AudiobookshelfBookMetadataApiModel(
                    title = "Pocahontas",
                    authors = listOf(AudiobookshelfNamedApiModel("Charles Dudley Warner")),
                    narrators = listOf("Reader One"),
                ),
            ),
        ).toDomain(serverId = "abs-1", baseUrl = null)

        assertEquals(listOf("Charles Dudley Warner"), book.authors)
        assertEquals(listOf("Reader One"), book.narrators)
    }

    @Test
    fun `the audiobook's length comes from its duration - or its audio files`() {
        // Given
        val withDuration = AudiobookshelfMediaApiModel(duration = 3_600.5)
        val withFiles = AudiobookshelfMediaApiModel(
            audioFiles = listOf(
                AudiobookshelfAudioFileApiModel(duration = 1_800.0),
                AudiobookshelfAudioFileApiModel(duration = 1_200.0),
            ),
        )

        // When
        val lengths = listOf(withDuration, withFiles, AudiobookshelfMediaApiModel()).map { media ->
            AudiobookshelfLibraryItemApiModel(id = "item-1", media = media)
                .toDomain(serverId = "abs-1", baseUrl = null)
                .audioDurationMs
        }

        // Then
        assertEquals(listOf(3_600_500L, 3_000_000L, null), lengths)
    }

    @Test
    fun `each audio file's length is cached in milliseconds - in playlist order`() {
        // Given
        val media = AudiobookshelfMediaApiModel(
            audioFiles = listOf(
                AudiobookshelfAudioFileApiModel(ino = "1", duration = 600.5),
                AudiobookshelfAudioFileApiModel(ino = "2", duration = 900.0),
            ),
        )

        // When
        val book = AudiobookshelfLibraryItemApiModel(id = "item-1", media = media)
            .toDomain(serverId = "abs-1", baseUrl = null)

        // Then
        assertEquals(listOf(600_500L, 900_000L), book.audioTrackDurationsMs)
    }

    @Test
    fun `missing file lengths leave the per-file lengths unknown`() {
        // Given
        val cases = listOf(
            AudiobookshelfMediaApiModel(),
            AudiobookshelfMediaApiModel(
                audioFiles = listOf(
                    AudiobookshelfAudioFileApiModel(ino = "1", duration = 600.5),
                    AudiobookshelfAudioFileApiModel(ino = "2", duration = null),
                ),
            ),
        )

        cases.forEach { media ->
            // When
            val book = AudiobookshelfLibraryItemApiModel(id = "item-1", media = media)
                .toDomain(serverId = "abs-1", baseUrl = null)

            // Then
            assertNull(book.audioTrackDurationsMs, "for $media")
        }
    }

    @Test
    fun `files the app can't download aren't counted`() {
        // Given
        val media = AudiobookshelfMediaApiModel(
            audioFiles = listOf(
                AudiobookshelfAudioFileApiModel(ino = "1", duration = 600.0),
                AudiobookshelfAudioFileApiModel(ino = null, duration = 100.0),
                AudiobookshelfAudioFileApiModel(ino = "3", duration = 300.0),
            ),
        )

        // When
        val book = AudiobookshelfLibraryItemApiModel(id = "item-1", media = media)
            .toDomain(serverId = "abs-1", baseUrl = null)

        // Then
        assertEquals(listOf(600_000L, 300_000L), book.audioTrackDurationsMs)
    }

    @Test
    fun `the ebook's format becomes its kind - an EPUB has none`() {
        fun kindOf(fileFormat: String?, mediaFormat: String? = null) = AudiobookshelfLibraryItemApiModel(
            id = "item-1",
            media = AudiobookshelfMediaApiModel(
                ebookFile = AudiobookshelfEbookFileApiModel(ino = "9", ebookFormat = fileFormat),
                ebookFileFormat = mediaFormat,
            ),
        ).toDomain(serverId = "abs-1", baseUrl = null).ebookKind

        assertEquals("pdf", kindOf("pdf"))
        assertEquals("cbz", kindOf("CBZ"))
        assertNull(kindOf("epub"))
        assertEquals("pdf", kindOf(null, mediaFormat = "pdf"))
        assertNull(kindOf(null))
    }

    private fun metadata(isbn: String?, asin: String?, language: String?) =
        AudiobookshelfBookMetadataApiModel(
            title = "The Hobbit",
            isbn = isbn,
            asin = asin,
            language = language,
        )

    @Test
    fun `the list view's series name gives the book its series and number`() {
        assertEquals(listOf(ServerBookSeries(null, "Queue Saga", 2f)), seriesFromListName("Queue Saga #2"))
        assertEquals(
            listOf(ServerBookSeries(null, "A", 1f), ServerBookSeries(null, "B C", 2.5f)),
            seriesFromListName("A #1, B C #2.5"),
        )
        assertEquals(listOf(ServerBookSeries(null, "Unnumbered", null)), seriesFromListName("Unnumbered"))
        assertEquals(emptyList(), seriesFromListName(null))
        assertEquals(emptyList(), seriesFromListName(" "))
    }

    @Test
    fun `a series name with a comma stays one series`() {
        assertEquals(listOf(ServerBookSeries(null, "Dune, Book 1", 2f)), seriesFromListName("Dune, Book 1 #2"))
        assertEquals(
            listOf(ServerBookSeries(null, "A", 1f), ServerBookSeries(null, "Wars, Part Two", 3f)),
            seriesFromListName("A #1, Wars, Part Two #3"),
        )
    }

    @Test
    fun `an unnumbered series after the numbered ones is still split`() {
        assertEquals(
            listOf(ServerBookSeries(null, "A", 1f), ServerBookSeries(null, "B", null), ServerBookSeries(null, "C", null)),
            seriesFromListName("A #1, B, C"),
        )
    }

    @Test
    fun `an item with a series array keeps its ids and ignores the name`() {
        val book = AudiobookshelfLibraryItemApiModel(
            id = "item-1",
            media = AudiobookshelfMediaApiModel(
                metadata = AudiobookshelfBookMetadataApiModel(
                    title = "T",
                    seriesName = "Other #9",
                    series = listOf(AudiobookshelfSeriesItemApiModel(id = "s1", name = "Real", sequence = "3")),
                ),
            ),
        ).toDomain(serverId = "abs-1", baseUrl = null)
        assertEquals(listOf(ServerBookSeries("s1", "Real", 3f)), book.series)
    }

    @Test
    fun `a list item with only a series name still has the series`() {
        val book = AudiobookshelfLibraryItemApiModel(
            id = "item-1",
            media = AudiobookshelfMediaApiModel(metadata = AudiobookshelfBookMetadataApiModel(title = "T", seriesName = "Queue Saga #2")),
        ).toDomain(serverId = "abs-1", baseUrl = null)
        assertEquals(listOf(ServerBookSeries(null, "Queue Saga", 2f)), book.series)
    }

    @Test
    fun `the server's chapters reach the book in milliseconds and half given ones are left out`() {
        val book = AudiobookshelfLibraryItemApiModel(
            id = "item-1",
            media = AudiobookshelfMediaApiModel(
                chapters = listOf(
                    AudiobookshelfChapterApiModel(id = 0.0, start = 0.0, end = 61.5, title = "One"),
                    AudiobookshelfChapterApiModel(id = 1.0, start = 61.5, end = 130.0, title = null),
                    AudiobookshelfChapterApiModel(id = 2.0, start = 130.0, end = null, title = "No end"),
                    AudiobookshelfChapterApiModel(id = 3.0, start = 200.0, end = 100.0, title = "Backwards"),
                ),
            ),
        ).toDomain(serverId = "abs-1", baseUrl = null)
        assertEquals(
            listOf(AudioChapter("One", 0, 61_500), AudioChapter("", 61_500, 130_000)),
            book.audioChapters,
        )
    }
}
