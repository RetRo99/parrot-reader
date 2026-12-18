package com.retro99.books.ui.model

import com.retro99.base.result.AppError
import com.retro99.books.domain.ImportRefusal
import com.retro99.books.domain.StagedBookProtected
import com.retro99.books.domain.StagedBookRefused
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.StringResource
import com.retro99.books.domain.ImportedBookFile
import resources.translations.books_import_already_on_shelf
import resources.translations.books_import_failure_converter
import resources.translations.books_import_failure_generic
import resources.translations.books_import_failure_password
import resources.translations.books_import_failure_damaged
import resources.translations.books_import_failure_other_kindle
import resources.translations.books_import_failure_protected
import resources.translations.books_import_failure_too_large
import resources.translations.books_import_failure_unreadable
import resources.translations.books_import_failure_zip_no_book

/** What to tell the reader when an import failed with [error]; null when it says nothing about the file. */
fun importRefusalMessage(error: AppError): StringResource? = when (val cause = (error as? AppError.UnknownError)?.throwable) {
    is StagedBookProtected -> if (cause.passwordProtected) StringRes.books_import_failure_password else StringRes.books_import_failure_protected
    is StagedBookRefused -> when (cause.reason) {
        ImportRefusal.OtherKindleFormat -> StringRes.books_import_failure_other_kindle
        ImportRefusal.Damaged -> StringRes.books_import_failure_damaged
        ImportRefusal.ZipHasNoBook -> StringRes.books_import_failure_zip_no_book
        ImportRefusal.TooLarge -> StringRes.books_import_failure_too_large
        ImportRefusal.ConverterFailed -> StringRes.books_import_failure_converter
        ImportRefusal.NotReadable -> StringRes.books_import_failure_unreadable
    }
    else -> null
}

/** What to tell the reader of a picked file that failed: its own reason, else that it could not be added. */
fun importFailureMessage(error: AppError): StringResource = importRefusalMessage(error) ?: StringRes.books_import_failure_generic

/** What to tell the reader of a picked file that went in: only that the book was already there. */
fun importNotice(imported: ImportedBookFile): StringResource? =
    if (imported.alreadyOnShelf) StringRes.books_import_already_on_shelf else null
