package com.retro99.reader.ui.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.reader_journey_back_chapter
import resources.translations.reader_journey_back_chapter_page
import resources.translations.reader_journey_back_place
import resources.translations.reader_journey_hint
import resources.translations.reader_journey_returned_chapter
import resources.translations.reader_journey_returned_place
import resources.translations.reader_journey_stay

@Composable
internal fun ReaderJourneyFooter(
    chapterPage: String?,
    bookPercent: String?,
    showHint: Boolean,
    returnPlace: ReaderReturnPlace?,
    returned: ReaderReturnPlace?,
    onReturn: () -> Unit,
    onStay: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (chapterPage == null && bookPercent == null && !showHint && returnPlace == null && returned == null) return
    val colors = Ember.colors
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        if (returnPlace != null) {
            val label = when {
                returnPlace.chapter == null -> stringResource(StringRes.reader_journey_back_place)
                returnPlace.page == null -> stringResource(StringRes.reader_journey_back_chapter, returnPlace.chapter)
                else -> stringResource(StringRes.reader_journey_back_chapter_page, returnPlace.chapter, returnPlace.page)
            }
            Row(
                Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    EmberButton(text = label, onClick = onReturn, style = EmberButtonStyle.Text)
                    returnPlace.excerpt?.let {
                        Text(it, color = colors.ink2, style = Ember.type.meta, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                EmberButton(text = stringResource(StringRes.reader_journey_stay), onClick = onStay, style = EmberButtonStyle.Text)
            }
        }
        if (returned != null) {
            Text(
                if (returned.chapter != null) stringResource(StringRes.reader_journey_returned_chapter, returned.chapter)
                else stringResource(StringRes.reader_journey_returned_place),
                color = colors.ink2,
                style = Ember.type.meta,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        if (chapterPage != null || bookPercent != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                chapterPage?.let { Text(it, color = colors.ink2, style = Ember.type.meta, modifier = Modifier.weight(1f)) }
                bookPercent?.let { Text(it, color = colors.ink2, style = Ember.type.meta) }
            }
        }
        if (showHint) {
            Text(stringResource(StringRes.reader_journey_hint), color = colors.ink2, style = Ember.type.meta)
        }
    }
}
