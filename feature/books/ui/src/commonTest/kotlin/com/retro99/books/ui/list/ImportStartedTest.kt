package com.retro99.books.ui.list

import com.retro99.translations.StringRes
import resources.translations.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A new import clears what the last one said, in the same state change that starts it (no race with its own refusal). */
class ImportStartedTest {
    private val said = BooksListViewState(
        isLoading = false,
        importRefusal = StringRes.read_text_empty,
        importSummary = ImportBatchSummary(1, 0, emptyList()),
        cloudBackupSnackbarBookCount = 2,
    )

    @Test
    fun `starting an import clears the refusal the summary and the cloud message and shows importing`() {
        val started = said.importStarted()
        assertTrue(started.isImporting)
        assertNull(started.importRefusal, "refusal kept")
        assertNull(started.importSummary, "summary kept")
        assertNull(started.cloudBackupSnackbarBookCount, "cloud message kept")
    }

    @Test
    fun `starting an import changes nothing else`() {
        assertEquals(said.copy(importRefusal = null, importSummary = null, cloudBackupSnackbarBookCount = null, isImporting = true), said.importStarted())
    }
}
