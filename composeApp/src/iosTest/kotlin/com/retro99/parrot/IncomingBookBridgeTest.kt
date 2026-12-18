package com.retro99.parrot

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppError
import com.retro99.books.domain.ImportedBookFile
import com.retro99.books.domain.StagedBookProtected
import com.retro99.translations.StringRes
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import resources.translations.books_import_failure_protected

class IncomingBookBridgeTest {

    private fun run(
        name: String,
        result: com.retro99.base.result.AppResult<ImportedBookFile>,
        imported: MutableList<String>,
        removed: MutableList<String>,
    ) = runBlocking {
        runIncomingImport(
            path = "/tmp/Incoming/x/$name",
            name = name,
            importFile = { imported += it; result },
            onImported = { },
            removeFolder = { removed += it },
        )
    }

    @Test
    fun `a readable file reaches the import and its folder is removed`() {
        val imported = mutableListOf<String>()
        val removed = mutableListOf<String>()
        val outcome = run("a.pdf", Ok(ImportedBookFile("id", "ebook")), imported, removed)
        assertEquals(IncomingOutcome.Imported, outcome)
        assertEquals(listOf("/tmp/Incoming/x/a.pdf"), imported)
        assertEquals(listOf("/tmp/Incoming/x/a.pdf"), removed)
    }

    @Test
    fun `an unreadable file is refused without an import and its folder is removed`() {
        val imported = mutableListOf<String>()
        val removed = mutableListOf<String>()
        val outcome = run("a.txt", Ok(ImportedBookFile("id", "ebook")), imported, removed)
        assertEquals(IncomingOutcome.NotReadable, outcome)
        assertEquals(emptyList(), imported)
        assertEquals(1, removed.size)
    }

    @Test
    fun `a failed import reports the failure and a protected one says so and both remove the folder`() {
        val removed = mutableListOf<String>()
        val failed = run("a.epub", Err(AppError.UnknownError(IllegalStateException("x"))), mutableListOf(), removed)
        val protected = run("b.pdf", Err(AppError.UnknownError(StagedBookProtected())), mutableListOf(), removed)
        assertEquals(IncomingOutcome.Failed, failed)
        assertEquals(IncomingOutcome.Refused(StringRes.books_import_failure_protected), protected)
        assertEquals(2, removed.size)
    }
}
