package com.retro99.catalogue.data

import com.github.michaelbull.result.getOrElse
import com.retro99.books.domain.DownloadedBookPreparer
import com.retro99.books.domain.model.BookKind
import com.retro99.books.domain.model.ebookConversionExtension
import com.retro99.catalogue.domain.AcquisitionFailureReason
import com.retro99.catalogue.domain.CatalogueAcquisitionLimits
import com.retro99.epub.api.EpubFileCheck
import com.retro99.epub.api.EpubFileChecker
import com.retro99.epub.api.EpubFileProblem
import com.retro99.server.api.CatalogueAcquisitionLocator
import com.retro99.server.api.CatalogueDownloadFailure
import com.retro99.server.api.CatalogueDownloadOutcome
import com.retro99.server.api.CatalogueFileSink
import com.retro99.server.api.CatalogueTrack
import com.retro99.server.api.CatalogueTracksOutcome
import kotlinx.coroutines.CancellationException

internal sealed interface DownloadStep {
    data class Downloaded(val bytes: Long, val declaredLength: Long?, val audioExtension: String? = null) : DownloadStep
    /** [neededBytes]: for a storage failure, the free space the download asked for, when known. */
    data class Failed(
        val reason: AcquisitionFailureReason,
        val bytes: Long,
        val declaredLength: Long?,
        val neededBytes: Long? = null,
    ) : DownloadStep
}

internal sealed interface CheckStep {
    data class Staged(
        val path: String,
        val contentHash: String,
        val sizeBytes: Long,
        val originalContentHash: String? = null,
    ) : CheckStep
    data class Failed(val reason: AcquisitionFailureReason) : CheckStep
}

/**
 * The two slow steps of one download: bytes to a staging file, then checking that file.
 * It holds no lock and writes nothing to the database; the queue does that around it.
 */
internal class AcquisitionWorker(
    private val source: AcquisitionFileSource,
    private val files: CatalogueStagingFiles,
    private val checker: EpubFileChecker,
    private val bookPreparer: Lazy<DownloadedBookPreparer>,
    private val maxBookBytes: Long = CatalogueAcquisitionLimits.MAX_AUDIOBOOK_BYTES,
) {
    private class NotEnoughSpace : Exception()
    private class OverBookLimit : Exception()

    /** One file, or the tracks of one audiobook (a folder): see [CatalogueTracksOutcome]. */
    suspend fun tracksOf(profileId: String, sourceId: String, locator: CatalogueAcquisitionLocator): CatalogueTracksOutcome =
        source.tracksOf(profileId, sourceId, locator)

    /**
     * Every track of an audiobook, each to its own file ([trackPartPath]), one after the other, each from zero unless an earlier try left it whole.
     * [held] says which track (locator and size) the file at each index holds: a file left at an index is skipped only if that same track is listed there now.
     * It is updated as the tracks go: an index leaves it when its fetch starts and comes back when that track arrived whole; an index not reached stays as it was.
     * The sizes the catalogue declared are checked against the free space first, all together.
     * Progress counts bytes over all the tracks; the total is known when every track has a size. The first track that
     * fails ends it: the files written so far stay for the caller to delete.
     */
    suspend fun downloadTracks(
        profileId: String,
        sourceId: String,
        tracks: List<CatalogueTrack>,
        partPath: String,
        held: MutableMap<Int, CatalogueTrack>,
        onProgress: suspend (bytes: Long, declaredLength: Long?) -> Unit,
    ): DownloadStep {
        val total = tracks.map { it.sizeBytes }.takeIf { sizes -> sizes.all { it != null } }?.sumOf { it!! }
        // The whole book must fit before the first track is fetched, as one file must (the sizes the listing knows, at least).
        val declared = tracks.sumOf { it.sizeBytes ?: 0L }
        if (declared > maxBookBytes) {
            return DownloadStep.Failed(AcquisitionFailureReason.TooLarge, 0, declared)
        }
        if (declared > 0 && !hasRoomFor(declared + MIN_FREE_BYTES)) {
            return DownloadStep.Failed(AcquisitionFailureReason.Storage, 0, total, neededBytes = declared + MIN_FREE_BYTES)
        }
        var done = 0L
        tracks.forEachIndexed { index, track ->
            val before = done
            val partFile = trackPartPath(partPath, index)
            // A track that arrived whole in an earlier try is not fetched again (QA-BUG-2115). Only a declared size can tell whole from cut short.
            val size = track.sizeBytes
            if (size != null && size > 0 && held[index] == track && files.size(partFile) == size) {
                done += size
                onProgress(done, total)
                return@forEachIndexed
            }
            held.remove(index)
            // Sizes the catalogue did not declare are caught while the bytes arrive, not after the track.
            when (val step = download(profileId, sourceId, track.locator, partFile, maxBytes = maxBookBytes - before) { bytes, _ -> onProgress(before + bytes, total) }) {
                // The size kept on a failed request is the book's, not this track's, so a retry still matches the listing (QA-BUG-2116).
                is DownloadStep.Failed -> return step.copy(
                    bytes = before + step.bytes,
                    declaredLength = if (step.reason == AcquisitionFailureReason.TooLarge) step.declaredLength else total,
                )
                is DownloadStep.Downloaded -> {
                    done += step.bytes
                    held[index] = track
                }
            }
        }
        return DownloadStep.Downloaded(done, total ?: done)
    }

    /** Always from zero: the file at [partPath] is emptied first. There is no range resume. */
    suspend fun download(
        profileId: String,
        sourceId: String,
        locator: CatalogueAcquisitionLocator,
        partPath: String,
        maxBytes: Long = Long.MAX_VALUE,
        onProgress: suspend (bytes: Long, declaredLength: Long?) -> Unit,
    ): DownloadStep {
        var bytes = 0L
        var declared: Long? = null
        fun failed(reason: AcquisitionFailureReason) = DownloadStep.Failed(reason, bytes, declared)

        // The whole file plus the margin, when the catalogue said how large the file is.
        fun outOfSpace() = DownloadStep.Failed(
            AcquisitionFailureReason.Storage,
            bytes,
            declared,
            neededBytes = declared?.let { length -> length + MIN_FREE_BYTES },
        )

        if (!hasRoomFor(MIN_FREE_BYTES)) return failed(AcquisitionFailureReason.Storage)
        val writer = try {
            files.openForWriting(partPath)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return failed(AcquisitionFailureReason.Storage)
        }
        var sinceSpaceCheck = 0L
        val sink = object : CatalogueFileSink {
            override suspend fun start(declaredLength: Long?) {
                declared = declaredLength
                if (declaredLength != null && !hasRoomFor(declaredLength + MIN_FREE_BYTES)) throw NotEnoughSpace()
                onProgress(0, declaredLength)
            }

            override suspend fun write(buffer: ByteArray, length: Int) {
                writer.write(buffer, length)
                bytes += length
                if (bytes > maxBytes) throw OverBookLimit()
                sinceSpaceCheck += length
                if (sinceSpaceCheck >= SPACE_CHECK_INTERVAL_BYTES) {
                    sinceSpaceCheck = 0
                    if (!hasRoomFor(MIN_FREE_BYTES)) throw NotEnoughSpace()
                }
                onProgress(bytes, declared)
            }
        }
        val outcome = try {
            source.download(profileId, sourceId, locator, sink)
        } finally {
            runCatching { writer.close() }
        }
        return when (outcome) {
            is CatalogueDownloadOutcome.Complete -> when {
                // A length that does not match what arrived is an incomplete file, whoever noticed.
                outcome.declaredLength != null && outcome.declaredLength != outcome.bytes ->
                    failed(AcquisitionFailureReason.Connection)
                outcome.bytes != bytes || files.size(partPath) != bytes -> failed(AcquisitionFailureReason.Storage)
                else -> DownloadStep.Downloaded(bytes, outcome.declaredLength, outcome.audioExtension)
            }
            is CatalogueDownloadOutcome.Failed -> {
                // A file refused for its declared size never reached the sink: this is the
                // only place that size arrives.
                if (outcome.kind == CatalogueDownloadFailure.TooLarge) declared = outcome.declaredLength ?: declared
                failed(reasonOf(outcome.kind))
            }
            // The disk is full, or the staging file could not be written.
            is CatalogueDownloadOutcome.SinkFailed ->
                when (outcome.cause) {
                    is NotEnoughSpace -> outOfSpace()
                    is OverBookLimit -> failed(AcquisitionFailureReason.TooLarge)
                    else -> failed(AcquisitionFailureReason.Storage)
                }
        }
    }

    /** Converts when needed, then checks the bytes and hashes the file the library will keep. */
    suspend fun checkAndStage(partPath: String, representationKey: String = "", audioExtension: String? = null): CheckStep {
        if (representationKey.startsWith("audio/")) return checkAndStageAudio(partPath, representationKey, audioExtension)
        val extension = ebookConversionExtension(representationKey.substringBefore('#'))
        val path = if (extension != null) {
            val epubPath = CatalogueStagingFiles.stagedPathFor(partPath)
            // The converter needs the extension. An absent title can fall back to the catalogue entry.
            bookPreparer.value.prepareDownloadedBook(partPath, epubPath, ".$extension")
                .getOrElse { return CheckStep.Failed(it.acquisitionFailureReason()) }
        } else {
            partPath
        }
        files.prepareForCheck(path)
        val kind = checker.readHead(path, BookKind.HEADER_BYTES)
            ?.let { head -> BookKind.detect(head.header, head.zipEntryNames) }
            ?.takeIf { it != BookKind.EPUB }
            ?: when (val check = checker.check(path)) {
                EpubFileCheck.Valid -> BookKind.EPUB
                EpubFileCheck.Protected -> return CheckStep.Failed(AcquisitionFailureReason.Protected)
                is EpubFileCheck.NotAnEpub -> return CheckStep.Failed(
                    if (check.problem == EpubFileProblem.Unreadable) AcquisitionFailureReason.Storage
                    else AcquisitionFailureReason.Invalid,
                )
            }
        val converted = path != partPath
        if (converted && kind != BookKind.EPUB) return CheckStep.Failed(AcquisitionFailureReason.Invalid)
        return try {
            val hash = files.sha256(path)
            val size = files.size(path)
            val stagedPath = CatalogueStagingFiles.stagedPathFor(partPath, kind)
            val originalHash = if (converted) files.sha256(partPath) else null
            if (converted) {
                files.delete(partPath)
            } else if (!files.rename(partPath, stagedPath)) {
                return CheckStep.Failed(AcquisitionFailureReason.Storage)
            }
            CheckStep.Staged(stagedPath, hash, size, originalHash)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            CheckStep.Failed(AcquisitionFailureReason.Storage)
        }
    }

    /**
     * A single-file audiobook (an m4b, an mp3...): its first bytes must be an audio container, and
     * a suffix compatible with those bytes keeps the same fingerprint as a local import.
     */
    private suspend fun checkAndStageAudio(partPath: String, representationKey: String, audioExtension: String?): CheckStep {
        val head = checker.readHead(partPath, BookKind.HEADER_BYTES)?.header
        // ID3v2 tags (cover art can make one megabytes; some taggers stack several) sit before the real audio:
        // skip them by their sizes and read only the bytes behind the last.
        val tagEnd = head?.let(::id3TagEnd)
        val extension = if (tagEnd != null) {
            var offset = tagEnd.toLong()
            var found: String? = null
            // More tags than this is not a tagger's doing: refuse it rather than guess mp3.
            for (tag in 0 until MAX_STACKED_ID3_TAGS) {
                val behind = if (offset + 12 <= head!!.size) head.copyOfRange(offset.toInt(), offset.toInt() + 12)
                else checker.readBytes(partPath, offset, 12)
                when {
                    // A read error: the media type the server declared is all there is to go by.
                    behind == null -> {
                        found = audioExtensionForMediaType(representationKey) ?: return CheckStep.Failed(AcquisitionFailureReason.Invalid)
                        break
                    }
                    // A tag points past the end of the file, or the file ends inside the next header: cut short.
                    behind.size < 10 -> return CheckStep.Failed(AcquisitionFailureReason.Invalid)
                }
                val next = id3TagEnd(behind!!)
                if (next == null) { found = audioExtensionOf(behind) ?: "mp3"; break }
                offset += next
            }
            found ?: return CheckStep.Failed(AcquisitionFailureReason.Invalid)
        } else {
            head?.let(::audioExtensionOf) ?: return CheckStep.Failed(AcquisitionFailureReason.Invalid)
        }
        return try {
            val hash = files.sha256(partPath)
            val size = files.size(partPath)
            // Keep the existing fingerprints for previously offered M4A and Ogg links.
            val suffix = when {
                extension == "m4b" && audioExtension == "mp4" -> "mp4"
                extension == "aiff" && audioExtension == "aif" -> "aif"
                else -> extension
            }
            val stagedPath = CatalogueStagingFiles.stagedAudioPathFor(partPath, suffix)
            if (!files.rename(partPath, stagedPath)) return CheckStep.Failed(AcquisitionFailureReason.Storage)
            CheckStep.Staged(stagedPath, hash, size)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            CheckStep.Failed(AcquisitionFailureReason.Storage)
        }
    }

    private suspend fun hasRoomFor(bytes: Long): Boolean {
        val free = files.freeSpaceBytes() ?: return true
        return free >= bytes
    }

    companion object {
        fun reasonOf(kind: CatalogueDownloadFailure): AcquisitionFailureReason = when (kind) {
            CatalogueDownloadFailure.SignInNeeded -> AcquisitionFailureReason.SignIn
            CatalogueDownloadFailure.Refused -> AcquisitionFailureReason.Refused
            CatalogueDownloadFailure.TooLarge -> AcquisitionFailureReason.TooLarge
            CatalogueDownloadFailure.Connection -> AcquisitionFailureReason.Connection
        }

        /** The staging name of track [index] (from 0) of the request that owns [partPath]: generated, never from the catalogue. */
        fun trackPartPath(partPath: String, index: Int): String =
            partPath.removeSuffix(CatalogueStagingFiles.PART_SUFFIX) + "-t" + (index + 1).toString().padStart(4, '0') + CatalogueStagingFiles.PART_SUFFIX

        /** How many ID3v2 tags in a row are skipped before the audio is taken as mp3. */
        const val MAX_STACKED_ID3_TAGS: Int = 64

        /** Space that must stay free besides the file itself. */
        const val MIN_FREE_BYTES: Long = 16L * 1024 * 1024

        /** Free space is looked at again each time this many bytes have been written. */
        const val SPACE_CHECK_INTERVAL_BYTES: Long = 4L * 1024 * 1024

    }
}

/** Where the audio starts behind a leading ID3v2 tag (header, size and any footer), or null when there is no valid tag. */
internal fun id3TagEnd(header: ByteArray): Int? {
    if (header.size < 10 || header[0] != 'I'.code.toByte() || header[1] != 'D'.code.toByte() || header[2] != '3'.code.toByte()) return null
    if ((6..9).any { header[it].toInt() and 0x80 != 0 }) return null // sizes are syncsafe: a high bit is garbage
    val size = (6..9).fold(0) { acc, i -> (acc shl 7) or header[i].toInt() }
    // Only v2.4 has a footer (its size field excludes header and footer); in v2.3 that flag bit means something else.
    return 10 + size + if (header[3].toInt() == 4 && header[5].toInt() and 0x10 != 0) 10 else 0
}

/** The staged extension of the audio container [header] starts, or null when it is none Parrot plays. */
internal fun audioExtensionOf(header: ByteArray): String? {
    id3TagEnd(header)?.let { end ->
        if (end + 4 <= header.size) return audioExtensionOf(header.copyOfRange(end, header.size)) ?: "mp3"
    }
    fun at(offset: Int, text: String) = header.size >= offset + text.length && text.indices.all { header[offset + it] == text[it].code.toByte() }
    return when {
        at(0, "ID3") -> "mp3"
        // MPEG audio frame sync; ADTS AAC shares it with layer bits 00.
        header.size >= 2 && header[0] == 0xFF.toByte() && (header[1].toInt() and 0xE0) == 0xE0 ->
            if ((header[1].toInt() and 0x06) == 0) "aac" else "mp3"
        at(4, "ftyp") -> "m4b"
        at(0, "OggS") -> "ogg"
        at(0, "fLaC") -> "flac"
        at(0, "RIFF") && at(8, "WAVE") -> "wav"
        at(0, "FORM") && (at(8, "AIFF") || at(8, "AIFC")) -> "aiff"
        else -> null
    }
}

/**
 * The extension a server-declared audio media type (a representation key such as `audio/mp4#1`, parameters
 * allowed) stands for; mp3 when it says nothing more, null for a format Parrot cannot import (webm, wma).
 */
internal fun audioExtensionForMediaType(representationKey: String): String? = when (representationKey.substringBefore('#').substringBefore(';').trim().lowercase()) {
    "audio/flac", "audio/x-flac" -> "flac"
    "audio/mp4", "audio/x-m4b", "audio/x-m4a", "audio/m4b", "audio/m4a" -> "m4b"
    "audio/ogg", "audio/x-ogg", "audio/opus", "audio/x-opus", "audio/vorbis" -> "ogg"
    "audio/aac", "audio/x-aac", "audio/aacp" -> "aac"
    "audio/wav", "audio/x-wav", "audio/vnd.wave", "audio/wave" -> "wav"
    "audio/aiff", "audio/x-aiff" -> "aiff"
    "audio/webm", "audio/x-ms-wma", "audio/wma", "audio/x-matroska" -> null
    else -> "mp3"
}
