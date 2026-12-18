package com.retro99.books.ui.model

import androidx.compose.runtime.Composable
import com.retro99.books.domain.model.BookKind
import com.retro99.books.domain.model.DOCUMENT_MIME_TYPES
import com.retro99.books.domain.model.MOBI_MIME_TYPES
import com.retro99.books.domain.model.ReaderCapabilities
import com.retro99.books.domain.model.pickerExtensions
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import resources.translations.books_media_comic
import resources.translations.books_media_epub
import resources.translations.books_media_pdf

/** The kinds this platform's reader opens, named as the library names them: "EPUB, PDF, Comic". */
@Composable
fun readableKindsLabel(): String =
    ReaderCapabilities.readableKinds.map { kind -> stringResource(kind.labelRes) }.joinToString(", ")

/** [readableKindsLabel] outside composition. */
suspend fun readableKindsLabelNow(): String =
    ReaderCapabilities.readableKinds.map { kind -> getString(kind.labelRes) }.joinToString(", ")

/** Whether a file's name says it is a kind the reader opens (the import checks its content). */
fun isReadableFileName(name: String, kinds: Set<BookKind> = ReaderCapabilities.readableKinds): Boolean =
    name.substringAfterLast('.', "").lowercase() in pickerExtensions(kinds)

/**
 * [isReadableFileName], or a [mimeType] of a readable kind: what another app hands over can
 * have a name without an extension. application/octet-stream says nothing, so only the name counts.
 */
fun isReadableFile(name: String, mimeType: String?, kinds: Set<BookKind> = ReaderCapabilities.readableKinds): Boolean =
    isReadableFileName(name, kinds) || kinds.any { kind -> mimeType in kind.mimeTypes } ||
        (BookKind.EPUB in kinds && (mimeType in MOBI_MIME_TYPES || mimeType in DOCUMENT_MIME_TYPES))

private val BookKind.labelRes: StringResource
    get() = when (this) {
        BookKind.EPUB -> StringRes.books_media_epub
        BookKind.PDF -> StringRes.books_media_pdf
        BookKind.COMIC -> StringRes.books_media_comic
    }

/** Extensions only the system picker is given; a file's name still has to be a readable one elsewhere. */
internal expect val pickerOnlyExtensions: List<String>
