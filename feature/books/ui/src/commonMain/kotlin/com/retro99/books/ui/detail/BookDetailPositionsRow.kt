package com.retro99.books.ui.detail

import com.retro99.base.ui.replay.noSessionReplay
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Place
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.retro99.books.ui.positions.PositionsViewState
import com.retro99.books.ui.positions.copyLabel
import com.retro99.books.ui.positions.positionText
import com.retro99.reader.domain.positions.CopyPositionRow
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.book_detail_link_copy
import resources.translations.book_detail_positions_line
import resources.translations.positions_action
import resources.translations.positions_not_started

/** The book page's Reading positions lines: one per linked copy, none when fewer than two copies load. */
internal fun pagePositionRows(rows: List<CopyPositionRow>): List<CopyPositionRow> = rows
    // A disagreeing copy has a local and a server candidate; the use case lists the newer one first.
    .groupBy { it.copy.key }.values.map { candidates -> candidates.first() }
    .takeIf { it.size > 1 }.orEmpty()

/**
 * Where each linked copy is, in the Positions screen's own words, and "Same book as…" under it;
 * nothing when [positions] has fewer than two copies (report 13, P1).
 */
@Composable
internal fun BookDetailPositionsRow(positions: PositionsViewState, onOpen: () -> Unit, onSameBookAs: () -> Unit) {
    val rows = pagePositionRows(positions.rows)
    if (rows.isEmpty()) return
    val lines = rows.map { row ->
        stringResource(StringRes.book_detail_positions_line, copyLabel(row.copy, positions),
            row.position?.let { positionText(it, row.copy, positions.lengths[row.copy.uuid]) } ?: stringResource(StringRes.positions_not_started))
    }
    // The lines name the chapter each copy is in: the book's own words, blank in a session recording.
    Column(Modifier.noSessionReplay(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BookDetailSavedRow(lines.joinToString("\n"), onClick = onOpen,
            title = stringResource(StringRes.positions_action), icon = Icons.Outlined.Place)
        DetailButton(stringResource(StringRes.book_detail_link_copy), onClick = onSameBookAs, neutral = true)
    }
}
