package com.retro99.server.audiobookshelf.model

import com.retro99.base.server.ServerAddress
import com.retro99.server.api.ServerBook
import com.retro99.server.api.ServerBookSeries
import com.retro99.server.api.ServerType
import com.retro99.server.api.audio.AudioChapter
import kotlin.math.roundToLong

fun AudiobookshelfLibraryItemApiModel.toDomain(
    serverId: String,
    baseUrl: String?,
): ServerBook {
    val metadata = media?.metadata
    val ebookFile = media?.ebookFile
    val hasAudiobook = media?.numAudioFiles?.let { it > 0 }
        ?: media?.audioFiles?.let { it.isNotEmpty() }
        ?: false
    val hasEbook = ebookFile?.ino != null || media?.ebookFileFormat != null

    // Kept as Audiobookshelf names it; readers that cannot open it skip the ebook.
    val ebookKind = (ebookFile?.ebookFormat ?: media?.ebookFileFormat)
        ?.lowercase()
        ?.takeIf { format -> format.isNotBlank() && format != "epub" }

    val ebookDownloadPath = ebookFile?.ino?.let { ino ->
        "/api/items/$id/file/$ino"
    }

    val downloadableAudioFiles = media?.audioFiles?.filter { audioFile -> audioFile.ino != null }
    val audiobookDownloadPaths = downloadableAudioFiles
        ?.joinToString("|") { audioFile -> "/api/items/$id/file/${audioFile.ino}" + audioFile.extensionQuery() }
        ?.takeIf { it.isNotEmpty() }

    // The server lists the item but its files are gone from its disk: nothing to download (QA-BUG-0188).
    val missingOnServer = isMissing == true

    return ServerBook(
        uuid = id,
        serverId = serverId,
        title = metadata?.title ?: "",
        description = metadata?.description,
        coverUrl = baseUrl?.let { ServerAddress.serverUrl(it, "/api/items/$id/cover") },
        authors = metadata?.authors.orEmpty().map { it.name }.ifEmpty { listOfNotNull(metadata?.authorName) },
        narrators = metadata?.narrators.orEmpty().ifEmpty { listOfNotNull(metadata?.narratorName) },
        series = metadata?.series.orEmpty().map { seriesItem ->
            ServerBookSeries(
                id = seriesItem.id,
                name = seriesItem.name,
                sequence = seriesItem.sequence?.toFloatOrNull(),
            )
        }.ifEmpty { seriesFromListName(metadata?.seriesName) },
        tags = media?.tags.orEmpty(),
        hasEbook = hasEbook,
        hasAudiobook = hasAudiobook,
        hasReadaloud = false,
        ebookFilepath = ebookDownloadPath.takeUnless { missingOnServer },
        audiobookFilepath = audiobookDownloadPaths.takeUnless { missingOnServer },
        missingOnServer = missingOnServer,
        ebookFileSize = ebookFile?.metadata?.size ?: ebookFile?.size,
        ebookKind = ebookKind,
        audiobookFileSize = media?.size,
        createdAt = addedAt?.toString(),
        lastOpenedAt = null,
        publicationDate = metadata?.publishedYear,
        isLocal = false,
        serverType = ServerType.Audiobookshelf,
        language = metadata?.language?.takeIf { value -> value.isNotBlank() },
        isbn = metadata?.isbn?.takeIf { value -> value.isNotBlank() },
        asin = metadata?.asin?.takeIf { value -> value.isNotBlank() },
        audioDurationMs = audioDurationMs(),
        audioTrackDurationsMs = downloadableAudioFiles?.trackDurationsMs(),
        audioChapters = media?.chapters.orEmpty().toAudioChapters(),
    )
}

/** The server's chapters (seconds on the book's timeline) in milliseconds; one without a start or end is left out. */
internal fun List<AudiobookshelfChapterApiModel>.toAudioChapters(): List<AudioChapter> = mapNotNull { chapter ->
    val start = chapter.start?.takeIf { it >= 0 } ?: return@mapNotNull null
    val end = chapter.end?.takeIf { it > start } ?: return@mapNotNull null
    AudioChapter(chapter.title.orEmpty(), (start * 1000).roundToLong(), (end * 1000).roundToLong())
}

/**
 * Each downloaded file's length, in the same order as the download paths (the player's
 * playlist). Null when any length is missing: a partial list would misplace every later file.
 */
internal fun List<AudiobookshelfAudioFileApiModel>.trackDurationsMs(): List<Long>? {
    if (isEmpty()) return null
    return map { file ->
        val seconds = file.duration?.takeIf { value -> value >= 0 } ?: return null
        (seconds * 1000).roundToLong()
    }
}

/** The item's total audio length: the media duration, or the sum of its audio files. */
internal fun AudiobookshelfLibraryItemApiModel.audioDurationMs(): Long? {
    val seconds = media?.duration?.takeIf { value -> value > 0 }
        ?: media?.audioFiles.orEmpty()
            .mapNotNull { file -> file.duration }
            .sum()
            .takeIf { sum -> sum > 0 }
        ?: return null
    return (seconds * 1000).toLong()
}

/**
 * The list view carries only `seriesName`, not the series array a single item has. Audiobookshelf
 * builds it as each series' "name #sequence" (just the name when it has no number) joined with ", ",
 * so a name can hold a comma. A number ends a series; what follows it, after ", ", starts the next.
 * Series left after the last number cannot be told from one name with commas, and are split at them.
 * No series id comes with it.
 */
internal fun seriesFromListName(seriesName: String?): List<ServerBookSeries> {
    val text = seriesName?.trim().orEmpty()
    val numbered = Regex("""(.+?) #(\S+?)(?:, |$)""")
    val parts = mutableListOf<Pair<String, String?>>()
    var rest = 0
    for (match in numbered.findAll(text)) {
        if (match.range.first != rest) break
        parts += match.groupValues[1] to match.groupValues[2]
        rest = match.range.last + 1
    }
    text.substring(rest).split(", ").forEach { name -> parts += name to null }
    return parts.mapNotNull { (name, sequence) ->
        val trimmed = name.trim()
        if (trimmed.isEmpty()) null else ServerBookSeries(id = null, name = trimmed, sequence = sequence?.toFloatOrNull())
    }
}

/**
 * `?ext=mp3` for the download path of a track whose extension the server tells (its file name, else its mime type), so the
 * downloader saves it as `01.mp3` and its fingerprint equals an import of the same file. Empty when the server does not say.
 */
private fun AudiobookshelfAudioFileApiModel.extensionQuery(): String {
    val fromName = (metadata?.ext ?: metadata?.filename?.substringAfterLast('.', ""))?.trimStart('.')?.lowercase()
    val extension = fromName?.takeIf { name -> name.length in 1..5 && name.all { c -> c in 'a'..'z' || c in '0'..'9' } }
        ?: AUDIO_MIME_EXTENSIONS[mimeType?.lowercase()]
    return extension?.let { "?ext=$it" }.orEmpty()
}

private val AUDIO_MIME_EXTENSIONS = mapOf(
    "audio/mpeg" to "mp3", "audio/mp3" to "mp3", "audio/mp4" to "m4a", "audio/x-m4a" to "m4a", "audio/m4a" to "m4a", "audio/x-m4b" to "m4b",
    "audio/aac" to "aac", "audio/ogg" to "ogg", "audio/opus" to "opus", "audio/flac" to "flac", "audio/x-flac" to "flac", "audio/wav" to "wav",
    "audio/x-wav" to "wav", "audio/webm" to "weba",
)
