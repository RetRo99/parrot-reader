package com.retro99.books.ui.list

import androidx.compose.runtime.Composable
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import resources.translations.books_import_summary_added
import resources.translations.books_import_summary_added_one
import resources.translations.books_import_summary_already
import resources.translations.books_import_summary_failed

/** What one picked file came to (QA-BUG-0192). */
internal sealed interface ImportOutcome {
    data object Added : ImportOutcome
    data object AlreadyOnShelf : ImportOutcome
    data class Failed(val reason: StringResource) : ImportOutcome
}

/** The whole pick in one line of facts: how many went in, how many were there already, which failed and why. */
data class ImportBatchSummary(
    val added: Int,
    val alreadyOnShelf: Int,
    val failed: List<Pair<String, StringResource>>,
)

/**
 * Imports [files] one after another, so a file picked twice finds its first copy and the importing
 * state is one: [onStart] before the first, [onFinished] with the summary after the last.
 */
internal suspend fun <F> runImportBatch(
    files: List<F>,
    nameOf: (F) -> String,
    importOne: suspend (F) -> ImportOutcome,
    onStart: () -> Unit,
    onFinished: (ImportBatchSummary) -> Unit,
) {
    onStart()
    var added = 0
    var already = 0
    val failed = mutableListOf<Pair<String, StringResource>>()
    for (file in files) {
        when (val outcome = importOne(file)) {
            ImportOutcome.Added -> added++
            ImportOutcome.AlreadyOnShelf -> already++
            is ImportOutcome.Failed -> failed += nameOf(file) to outcome.reason
        }
    }
    onFinished(ImportBatchSummary(added, already, failed))
}

/** "3 books added. 1 already in your library. 1 couldn't be added: a.epub, This file could not be added..." */
@Composable
internal fun importSummaryText(summary: ImportBatchSummary): String {
    val parts = mutableListOf<String>()
    if (summary.added == 1) parts += stringResource(StringRes.books_import_summary_added_one)
    else if (summary.added > 1) parts += stringResource(StringRes.books_import_summary_added, summary.added)
    if (summary.alreadyOnShelf > 0) parts += stringResource(StringRes.books_import_summary_already, summary.alreadyOnShelf)
    if (summary.failed.isNotEmpty()) {
        val reasons = summary.failed.map { (_, reason) -> stringResource(reason) }
        val which = summary.failed.indices.joinToString("; ") { i -> "${summary.failed[i].first}, ${reasons[i]}" }
        parts += stringResource(StringRes.books_import_summary_failed, summary.failed.size, which)
    }
    return parts.joinToString(" ")
}
