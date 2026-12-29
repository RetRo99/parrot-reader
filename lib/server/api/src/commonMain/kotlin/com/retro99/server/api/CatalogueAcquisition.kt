package com.retro99.server.api

import com.retro99.base.text.percentDecode

/**
 * Enough to find one file of one publication again later. It names the catalogue page that
 * lists the publication, never the file's own link: a download link can be signed and expire.
 *
 * [documentUrl] can hold a key in its path, so it stays on this device and out of logs.
 */
data class CatalogueAcquisitionLocator(
    val documentUrl: String,
    val publicationKey: String,
    val representationKey: String,
) {
    override fun toString() = "CatalogueAcquisitionLocator(redacted)"
}

/** Where a downloaded file's bytes go. Throwing from either call stops the download. */
interface CatalogueFileSink {
    /** Once, when the file's response has started: the size the catalogue declared, if any. */
    suspend fun start(declaredLength: Long?) {}

    /** The first [length] bytes of [buffer]. The buffer is reused. */
    suspend fun write(buffer: ByteArray, length: Int)
}

sealed interface CatalogueDownloadOutcome {
    data class Complete(
        val bytes: Long,
        val declaredLength: Long?,
        val audioExtension: String? = null,
    ) : CatalogueDownloadOutcome
    /** [declaredLength]: for [CatalogueDownloadFailure.TooLarge], the size the catalogue declared, when it did. */
    data class Failed(val kind: CatalogueDownloadFailure, val declaredLength: Long? = null) : CatalogueDownloadOutcome

    /** The sink threw; [cause] is its own exception. */
    class SinkFailed(val cause: Throwable) : CatalogueDownloadOutcome
}

enum class CatalogueDownloadFailure {
    /** The catalogue asks for account details (401 with a sign-in method Parrot supports). */
    SignInNeeded,

    /** The catalogue said no, or no longer lists this file. */
    Refused,

    /** Over the per-file ceiling. */
    TooLarge,

    /** Network trouble, a timeout, or fewer bytes than declared. */
    Connection,
}

/** One file of an audiobook that is several files. [locator] is what [CatalogueAcquisitionRepository.download] takes; [sizeBytes] is the size the listing gave, if it did. */
data class CatalogueTrack(val locator: CatalogueAcquisitionLocator, val sizeBytes: Long?) {
    override fun toString() = "CatalogueTrack(redacted)"
}

/** What a locator stands for: one file, or the tracks of one audiobook. */
sealed interface CatalogueTracksOutcome {
    /** The locator names one file: [CatalogueAcquisitionRepository.download] fetches it. */
    data object SingleFile : CatalogueTracksOutcome

    /** The locator names an audiobook of several files: [tracks], in the order they play, each fetched by its own locator. */
    data class Tracks(val tracks: List<CatalogueTrack>) : CatalogueTracksOutcome

    /** The catalogue could not say (or no longer lists the folder). */
    data class Failed(val kind: CatalogueDownloadFailure) : CatalogueTracksOutcome
}

/** A catalogue that can hand over book files. Implemented next to [ServerCatalogueRepository]. */
interface CatalogueAcquisitionRepository {
    /**
     * A locator for [choice] of [publication] as listed in [document], or null when that file
     * cannot be downloaded directly or does not belong to this catalogue session.
     */
    fun locate(
        document: CatalogueDocument,
        publication: CataloguePublication,
        choice: CatalogueFileChoice,
    ): CatalogueAcquisitionLocator?

    /**
     * Loads the listing page again, finds the file's current link and streams it to [sink].
     * Nothing is kept in memory and nothing is cached.
     */
    suspend fun download(locator: CatalogueAcquisitionLocator, sink: CatalogueFileSink): CatalogueDownloadOutcome

    /**
     * Whether [locator] is one file or an audiobook of several (a WebDAV folder of tracks), and
     * the tracks when it is. Looks the listing up again, like [download]. One file unless a
     * catalogue says otherwise.
     */
    suspend fun tracksOf(locator: CatalogueAcquisitionLocator): CatalogueTracksOutcome = CatalogueTracksOutcome.SingleFile
}

/** Suffix advertised by a file address, used only after its content has been checked. */
fun catalogueFileExtension(address: String): String? =
    percentDecode(address.substringBefore('#').substringBefore('?').substringAfterLast('/'))
        .substringAfterLast('.', "").lowercase().takeIf { it.isNotEmpty() }

/** The stable key of a publication inside one catalogue. */
val CataloguePublication.publicationKey: String get() = identity.value

/**
 * A key for one downloadable file of this publication that survives the link changing: its
 * media type and its place among the files of that type, in catalogue order. Null for a file
 * that is not a direct download.
 */
fun CataloguePublication.representationKeyOf(choice: CatalogueFileChoice): String? =
    representationKeys().firstOrNull { (candidate, _) -> candidate === choice || candidate == choice }?.second

fun CataloguePublication.choiceForRepresentation(representationKey: String): CatalogueFileChoice? =
    representationKeys().firstOrNull { (_, key) -> key == representationKey }?.first

private fun CataloguePublication.representationKeys(): List<Pair<CatalogueFileChoice, String>> {
    val seen = mutableMapOf<String, Int>()
    return acquisitionChoices
        .filter { choice -> choice.action is CatalogueAcquisitionAction.Download }
        .map { choice ->
            val type = choice.link.mediaType?.let { "${it.type}/${it.subtype}".lowercase() } ?: "unknown"
            val ordinal = (seen[type] ?: 0) + 1
            seen[type] = ordinal
            choice to "$type#$ordinal"
        }
}
