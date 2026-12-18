package com.retro99.books.ui.edit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.EmberChip
import com.retro99.books.domain.model.normalisedSeriesName
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.edit_details_series_suggestions

/**
 * The library's series names that hold what is typed, names starting with it first, at most 5.
 * Nothing before a letter is typed, and never the name already typed in full.
 */
internal fun seriesSuggestions(known: Collection<String>, typed: String): List<String> {
    val text = normalisedSeriesName(typed)
    if (text.isEmpty()) return emptyList()
    return known.map { it.trim() }.distinctBy(::normalisedSeriesName)
        .filter { name -> normalisedSeriesName(name).let { it.contains(text) && it != text } }
        .sortedWith(compareBy({ !normalisedSeriesName(it).startsWith(text) }, { it.lowercase() }))
        .take(5)
}

/** Under a Series field: the fitting names from [known] as chips; a tap puts one in the field. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SeriesSuggestionChips(known: Collection<String>, typed: String, onPick: (String) -> Unit, modifier: Modifier = Modifier) {
    val names = seriesSuggestions(known, typed)
    if (names.isEmpty()) return
    val label = stringResource(StringRes.edit_details_series_suggestions)
    FlowRow(modifier.semantics { contentDescription = label }, horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        names.forEach { name -> EmberChip(name, selected = false, onClick = { onPick(name) }, role = Role.Button) }
    }
}
