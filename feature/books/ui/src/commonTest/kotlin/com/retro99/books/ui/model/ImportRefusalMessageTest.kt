package com.retro99.books.ui.model

import com.retro99.base.result.AppError
import com.retro99.books.domain.ImportRefusal
import com.retro99.books.domain.StagedBookProtected
import com.retro99.books.domain.StagedBookRefused
import com.retro99.translations.StringRes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertNull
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

class ImportRefusalMessageTest {
    private fun refused(reason: ImportRefusal) = AppError.UnknownError(StagedBookRefused(reason))

    @Test
    fun `each refusal has its own message`() {
        assertEquals(StringRes.books_import_failure_protected, importRefusalMessage(AppError.UnknownError(StagedBookProtected())))
        assertEquals(StringRes.books_import_failure_other_kindle, importRefusalMessage(refused(ImportRefusal.OtherKindleFormat)))
        assertEquals(StringRes.books_import_failure_damaged, importRefusalMessage(refused(ImportRefusal.Damaged)))
        assertEquals(StringRes.books_import_failure_zip_no_book, importRefusalMessage(refused(ImportRefusal.ZipHasNoBook)))
        assertEquals(StringRes.books_import_failure_too_large, importRefusalMessage(refused(ImportRefusal.TooLarge)))
        assertEquals(StringRes.books_import_failure_converter, importRefusalMessage(refused(ImportRefusal.ConverterFailed)))
        assertEquals(StringRes.books_import_failure_unreadable, importRefusalMessage(refused(ImportRefusal.NotReadable)))
    }

    @Test
    fun `a refusal is an outcome and is not reported as an unexpected exception`() {
        assertFalse(AppError.UnknownError(StagedBookProtected()).shouldReportException)
        assertFalse(AppError.UnknownError(StagedBookProtected(passwordProtected = true)).shouldReportException)
        ImportRefusal.entries.forEach { assertFalse(refused(it).shouldReportException, it.name) }
        assertTrue(AppError.UnknownError(IllegalStateException("x")).shouldReportException)
    }

    @Test
    fun `any other failure has none`() {
        assertNull(importRefusalMessage(AppError.UnknownError(IllegalStateException("x"))))
    }

    @Test
    fun `a password PDF is called password protected and not DRM`() {
        assertEquals(StringRes.books_import_failure_password, importRefusalMessage(AppError.UnknownError(StagedBookProtected(passwordProtected = true))))
        assertEquals(StringRes.books_import_failure_protected, importRefusalMessage(AppError.UnknownError(StagedBookProtected())))
    }

    @Test
    fun `a failure that names no cause still says the file could not be added`() {
        assertEquals(StringRes.books_import_failure_generic, importFailureMessage(AppError.UnknownError(IllegalStateException("x"))))
        assertEquals(StringRes.books_import_failure_damaged, importFailureMessage(refused(ImportRefusal.Damaged)))
    }

    @Test
    fun `a book that was already on the shelf says so and a new one says nothing`() {
        assertEquals(StringRes.books_import_already_on_shelf, importNotice(ImportedBookFile("a", "ebook", alreadyOnShelf = true)))
        assertNull(importNotice(ImportedBookFile("a", "ebook")))
    }
}
