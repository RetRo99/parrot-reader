package com.retro99.books.domain.model

import com.retro99.server.api.ServerBook
import com.retro99.server.api.MediaResource

/**
 * Maps a ServerBook to BookDomainModel.
 * Returns LibraryBook if isLocal flag is true, otherwise StorytellerBook.
 */
fun ServerBook.toBookDomainModel(): BookDomainModel {
    return if (isLocal) {
        BookDomainModel.LibraryBook(
            uuid = uuid,
            serverId = serverId,
            serverType = serverType,
            title = title,
            description = description,
            coverUrl = coverUrl,
            // Several only when the reader typed them (WP6 edits); a file gives one.
            author = authors.joinToString(", ").ifEmpty { null },
            publicationDate = publicationDate,
            addedAt = createdAt.orEmpty(),
            lastOpenedAt = lastOpenedAt,
            mediaResources = mediaResources,
            isbn = isbn,
            series = seriesDomainModels(),
        )
    } else {
        BookDomainModel.StorytellerBook(
            uuid = uuid,
            serverId = serverId,
            serverType = serverType,
            title = title,
            description = description,
            coverUrl = coverUrl,
            id = 0L,
            language = language,
            createdAt = createdAt,
            updatedAt = null,
            publicationDate = publicationDate,
            rating = rating,
            suffix = null,
            subtitle = null,
            ebookCoverUrl = null,
            audiobookCoverUrl = null,
            authors = authors.map {
                PersonDomainModel(
                    uuid = it,
                    id = null,
                    name = it,
                    fileAs = null,
                    createdAt = null,
                    updatedAt = null,
                )
            },
            narrators = narrators.map {
                PersonDomainModel(
                    uuid = it,
                    id = null,
                    name = it,
                    fileAs = null,
                    createdAt = null,
                    updatedAt = null,
                )
            },
            creators = emptyList(),
            series = seriesDomainModels(),
            tags = tags.map { tagName ->
                TagDomainModel(
                    uuid = tagName,
                    name = tagName,
                    createdAt = null,
                    updatedAt = null,
                )
            },
            collections = emptyList(),
            status = null,
            // An ebook this platform cannot open (a PDF on Audiobookshelf before the PDF reader)
            // is left out, as an unopenable file always was.
            ebook = if (hasEbook && hasReadableEbookKind()) MediaFileDomainModel(
                uuid = "$uuid-ebook",
                filepath = mediaResources.firstOrNull { it.mediaType == "ebook" }?.localPath ?: ebookFilepath,
                missing = 1.takeIf { missingOnServer },
                createdAt = null,
                updatedAt = null,
                kind = ebookKind,
            ) else null,
            audiobook = if (hasAudiobook) MediaFileDomainModel(
                uuid = "$uuid-audiobook",
                filepath = mediaResources.firstOrNull { it.mediaType == "audiobook" }?.localPath ?: audiobookFilepath,
                missing = 1.takeIf { missingOnServer },
                createdAt = null,
                updatedAt = null,
            ) else null,
            readaloud = if (hasReadaloud) ReadaloudDomainModel(
                uuid = "$uuid-readaloud",
                filepath = mediaResources.firstOrNull { it.mediaType == "readaloud" }?.localPath ?: readaloudFilepath,
                missing = null,
                status = readaloudStatus,
                currentStage = readaloudStage,
                stageProgress = readaloudStageProgress,
                queuePosition = null,
                restartPending = null,
                createdAt = null,
                updatedAt = null,
            ) else null,
            libraryBookId = libraryBookId,
            contentHash = contentHash,
            contentHashAlgorithm = contentHashAlgorithm,
            remoteFileAvailability = remoteFileAvailability,
            remoteRevision = remoteRevision,
            mediaResources = mediaResources,
            isbn = isbn,
            asin = asin,
            audioDurationMs = audioDurationMs,
            lastOpenedAt = lastOpenedAt,
            mediaSizes = listOfNotNull(
                ebookFileSize?.let { size -> BookType.EBOOK to size },
                audiobookFileSize?.let { size -> BookType.AUDIOBOOK to size },
                readaloudFileSize?.let { size -> BookType.READALOUD to size },
            ).toMap(),
        )
    }
}

private fun ServerBook.seriesDomainModels(): List<SeriesDomainModel> = series.map { s ->
    SeriesDomainModel(
        uuid = s.id ?: s.name,
        name = s.name,
        featured = null,
        position = s.sequence?.toDouble(),
        createdAt = null,
        updatedAt = null,
    )
}

/** Null is an EPUB; any other value must name a kind this platform reads ('mobi' never does). */
internal fun ServerBook.hasReadableEbookKind(
    readableKinds: Set<BookKind> = ReaderCapabilities.readableKinds,
): Boolean = ebookKind == null || readableKinds.any { kind -> kind.value == ebookKind }
