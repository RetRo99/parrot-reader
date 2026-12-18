package com.retro99.books.ui.list

import com.retro99.translations.StringRes
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import resources.translations.books_import_failure_damaged
import kotlin.test.Test
import kotlin.test.assertEquals

/** QA-BUG-0192: several picked books import one after another, with one importing state and one summary. */
class ImportBatchTest {
    private val damaged = StringRes.books_import_failure_damaged

    @Test
    fun `a mix of good bad and duplicate files gives one summary`() = runTest {
        val shelf = mutableSetOf<String>()
        var summary: ImportBatchSummary? = null

        runImportBatch(
            files = listOf("a.epub", "bad.epub", "a.epub", "b.epub"),
            nameOf = { it },
            importOne = { name ->
                when {
                    name == "bad.epub" -> ImportOutcome.Failed(damaged)
                    shelf.add(name) -> ImportOutcome.Added
                    else -> ImportOutcome.AlreadyOnShelf
                }
            },
            onStart = {},
            onFinished = { summary = it },
        )

        assertEquals(ImportBatchSummary(added = 2, alreadyOnShelf = 1, failed = listOf("bad.epub" to damaged)), summary)
        assertEquals(setOf("a.epub", "b.epub"), shelf)
    }

    @Test
    fun `the importing state holds from the first file to after the last`() = runTest {
        val log = mutableListOf<String>()

        runImportBatch(
            files = listOf("a", "b", "c"),
            nameOf = { it },
            importOne = { name -> log += "import $name"; ImportOutcome.Added },
            onStart = { log += "start" },
            onFinished = { log += "finished" },
        )

        assertEquals(listOf("start", "import a", "import b", "import c", "finished"), log)
    }

    @Test
    fun `files import one at a time`() = runTest {
        var running = 0
        var most = 0

        runImportBatch(
            files = listOf("a", "b", "c"),
            nameOf = { it },
            importOne = {
                running++
                most = maxOf(most, running)
                delay(10)
                running--
                ImportOutcome.Added
            },
            onStart = {},
            onFinished = {},
        )

        assertEquals(1, most)
    }

    @Test
    fun `the same file twice gives one book`() = runTest {
        val books = mutableSetOf<String>()
        var summary: ImportBatchSummary? = null

        runImportBatch(
            files = listOf("same.epub", "same.epub"),
            nameOf = { it },
            importOne = { name -> delay(5); if (books.add(name)) ImportOutcome.Added else ImportOutcome.AlreadyOnShelf },
            onStart = {},
            onFinished = { summary = it },
        )

        assertEquals(1, books.size)
        assertEquals(ImportBatchSummary(added = 1, alreadyOnShelf = 1, failed = emptyList()), summary)
    }
}
