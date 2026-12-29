package com.retro99.catalogue.ui.publication

import com.retro99.catalogue.domain.CatalogueAcquisition
import com.retro99.catalogue.ui.browse.CatalogueSignInState
import com.retro99.catalogue.ui.browse.CatalogueBrowseContent
import com.retro99.catalogue.ui.browse.canAddToLibrary
import com.retro99.catalogue.ui.browse.display
import com.retro99.server.api.*
import com.retro99.translations.StringRes
import androidx.compose.runtime.Composable
import com.retro99.books.domain.model.BookKind
import com.retro99.books.domain.model.ebookConversionExtension
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import resources.translations.books_media_comic
import resources.translations.books_media_epub
import resources.translations.books_media_pdf
import resources.translations.catalogue_format_audiobook

data class BookFile(val publication: CataloguePublication, val choice: CatalogueFileChoice, val ordinal: Int, val label: String?, val openable: Boolean, val best: Boolean) {
    val size: Long? get() = choice.link.lengthBytes
    /** The media type the catalogue gives the file ("application/pdf"), null when it gives none. */
    val mediaType: String? get() = choice.link.mediaType?.let { "${it.type}/${it.subtype}" }
}

// The one table from a catalogue media type to the format the file sheet and the blocked card name.
private fun CatalogueMediaType.name() = "$type/$subtype".lowercase()

private fun String.mediaName() = substringBefore(';').trim().lowercase()

/** The library's word for a media type Parrot has one for (EPUB, PDF, Comic, audiobook); null for others. */
fun catalogueFormatWord(mediaType: String): StringResource? {
    val type = mediaType.mediaName()
    return when (BookKind.entries.firstOrNull { type in it.mimeTypes }) {
        BookKind.EPUB -> StringRes.books_media_epub
        BookKind.PDF -> StringRes.books_media_pdf
        BookKind.COMIC -> StringRes.books_media_comic
        null -> StringRes.catalogue_format_audiobook.takeIf { type.startsWith("audio/") }
    }
}

/** A format's own name, for types without a [catalogueFormatWord]: the usual one, else the subtype upper-cased. */
fun catalogueFormatName(mediaType: String): String = when (val type = mediaType.mediaName()) {
    "application/x-mobipocket-ebook" -> "MOBI"
    "application/vnd.amazon.ebook", "application/x-azw3" -> "Kindle (AZW3)"
    // Not "Comic": Parrot opens CBZ comics but not CBR ones.
    "application/vnd.comicbook-rar", "application/x-cbr" -> "CBR"
    "text/plain" -> "TXT"
    "text/html", "application/xhtml+xml" -> "HTML"
    else -> ebookConversionExtension(type)?.uppercase() ?: type.substringAfter('/').removePrefix("x-").removePrefix("vnd.").substringBefore('+').uppercase()
}

@Composable
fun catalogueFormat(mediaType: String): String = catalogueFormatWord(mediaType)?.let { stringResource(it) } ?: catalogueFormatName(mediaType)

data class BookFileGroup(val label: String?, val files: List<BookFile>)
data class BookBlocked(val reason: CatalogueUnavailableReason, val provider: String?, val providerLink: String?, val format: String?)

sealed interface BookMainAction {
    sealed interface FileAction : BookMainAction { val file: BookFile }
    data class Download(override val file: BookFile) : FileAction
    data class Preparing(override val file: BookFile) : FileAction
    data object CheckingFiles : BookMainAction
    data object NoDownload : BookMainAction
    data class Waiting(val otherDownloads: Int) : BookMainAction
    data class Downloading(val bytes: Long, val total: Long?) : BookMainAction
    data object Adding : BookMainAction
    data class Done(val libraryBookId: String, val audiobook: Boolean = false) : BookMainAction
    data class Blocked(val blocked: BookBlocked) : BookMainAction
    data class Failed(val acquisition: CatalogueAcquisition) : BookMainAction
}
sealed interface BookNavigation {
    data object CatalogueRoot : BookNavigation
    /** [audiobook]: the downloaded file is audio, so it opens in the player, not the reader. */
    data class Read(val libraryBookId: String, val audiobook: Boolean = false) : BookNavigation
}
data class CatalogueBookState(
    val catalogueName: String = "",
    val book: CataloguePublication? = null,
    val action: BookMainAction? = null,
    val groups: List<BookFileGroup> = emptyList(),
    val selectedOrdinal: Int? = null,
    val chooseFile: Boolean = false,
    val signIn: CatalogueSignInState? = null,
    val navigation: BookNavigation? = null,
    val closed: Boolean = false,
    val loadFailed: Boolean = false,
    val loadContent: CatalogueBrowseContent? = null,
    val canOpenSettings: Boolean = true,
    val localNetworkHost: String? = null,
) {
    val files get() = groups.flatMap { it.files }
    val selectedFile get() = files.firstOrNull { it.ordinal == selectedOrdinal }
}

fun bookFileGroups(publications: List<CataloguePublication>): List<BookFileGroup> {
    var ordinal = 0
    var bestGiven = false
    return publications.map { publication ->
        val choices = publication.acquisitionChoices
        val first = choices.firstOrNull { it.canAddToLibrary }
        val preferred = if (first?.link?.mediaType?.name()?.let(::ebookConversionExtension) != null) {
            choices.firstOrNull { it.canAddToLibrary && it.link.mediaType?.name() in BookKind.EPUB.mimeTypes } ?: first
        } else {
            first
        }
        BookFileGroup(publication.editionLabel.display()?.takeIf(String::isNotBlank), choices.map { choice ->
            val best = choice === preferred && !bestGiven
            if (best) bestGiven = true
            BookFile(publication, choice, ++ordinal, choice.link.title.display()?.takeIf(String::isNotBlank), choice.canAddToLibrary, best)
        })
    }
}

/** The classifier's reasons, across editions, in design §10 priority order. No sample download. */
fun bookBlocked(publications: List<CataloguePublication>): BookBlocked? {
    if (bookFileGroups(publications).any { group -> group.files.any { it.openable } }) return null
    val priority = listOf(CatalogueUnavailableReason.SampleOnly, CatalogueUnavailableReason.Sold, CatalogueUnavailableReason.Subscription, CatalogueUnavailableReason.Borrow, CatalogueUnavailableReason.Protected, CatalogueUnavailableReason.UnsupportedFormat)
    val candidates = publications.flatMap { p -> (listOf(p.acquisitionAction) + p.acquisitionChoices.map { it.action }).mapNotNull { action ->
        val reason = when (action) {
            is CatalogueAcquisitionAction.NotAvailable -> action.reason
            is CatalogueAcquisitionAction.OpenProviderPage -> action.reason
            else -> return@mapNotNull null
        }
        val link = (action as? CatalogueAcquisitionAction.OpenProviderPage)?.link
        BookBlocked(reason, p.acquisitionProviderName.display() ?: (if (reason == CatalogueUnavailableReason.Borrow) p.lender else p.seller).display(),
            link?.resolvedHref?.takeIf { reason != CatalogueUnavailableReason.Protected && reason != CatalogueUnavailableReason.UnsupportedFormat && (it.startsWith("https://") || it.startsWith("http://")) },
            p.unsupportedMediaType?.let { "${it.type}/${it.subtype}" })
    } }
    return candidates.minByOrNull { priority.indexOf(it.reason) }
        ?: BookBlocked(CatalogueUnavailableReason.UnsupportedFormat, null, null, null)
}
