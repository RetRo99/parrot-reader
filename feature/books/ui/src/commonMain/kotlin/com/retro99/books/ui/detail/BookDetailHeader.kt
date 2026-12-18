package com.retro99.books.ui.detail

import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.siteLink
import com.retro99.base.ui.compose.PageAddress
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.Headphones
import com.retro99.books.domain.formatSeriesNumber
import com.retro99.books.domain.model.BookType
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.EmberCover
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberSelectable
import com.retro99.books.ui.model.BookUiModel
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.book_detail_preparing_format
import resources.translations.book_detail_series_number
import resources.translations.books_sort_rating
import com.retro99.base.ui.compose.clipFill

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BookDetailHeader(
    book: BookUiModel,
    media: List<DetailMedia>,
    onSeries: (String) -> Unit,
    /** Wide web with a mouse: a large cover and title, with [below] (progress and actions) beside the cover. */
    large: Boolean = false,
    below: @Composable ColumnScope.() -> Unit = {},
) {
    Row(horizontalArrangement = Arrangement.spacedBy(if (large) 40.dp else 16.dp)) {
        // Decorative: the title next to it is what TalkBack reads.
        EmberCover(
            data = book.coverUrl,
            cacheKey = book.uuid,
            contentDescription = null,
            fallbackLabel = book.title,
            elevation = Ember.style.coverElevation,
            shape = RoundedCornerShape(6.dp),
            modifier = if (large) Modifier.size(220.dp, 330.dp) else Modifier.size(112.dp, 168.dp),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            EmberSelectable {
                Text(
                    book.title,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    style = Ember.type.bookTitle.copy(fontSize = if (large) 36.sp else 24.sp, lineHeight = if (large) 42.sp else 28.sp),
                    color = Ember.colors.ink,
                    modifier = Modifier.semantics { heading() },
                )
            }
            if (book.authors.isNotEmpty()) {
                EmberSelectable {
                    Text(
                        book.authors.joinToString(", "),
                        style = Ember.type.meta.copy(fontSize = if (large) 17.sp else 15.sp, fontStyle = FontStyle.Normal),
                        color = Ember.colors.ink2,
                    )
                }
            }
            book.series.forEach { series ->
                EmberButton(
                    text = if (series.position == null) series.name + " ›" else stringResource(
                        StringRes.book_detail_series_number,
                        series.name,
                        formatSeriesNumber(series.position),
                    ),
                    onClick = { onSeries(series.uuid) },
                    modifier = Modifier.siteLink(PageAddress.series(series.uuid, series.name)),
                    style = EmberButtonStyle.Outline,
                    compact = true,
                    maxLines = 1,
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                media.forEach { item ->
                    Row(
                        modifier = Modifier.clipFill(Ember.colors.chip, RoundedCornerShape(8.dp))
                            .border(Ember.style.detailBorder, Ember.colors.chipBorder,
                                RoundedCornerShape(8.dp))
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    ) {
                        Icon(if (item.type == BookType.AUDIOBOOK) Icons.Outlined.Headphones
                            else Icons.AutoMirrored.Outlined.MenuBook,
                            contentDescription = null, tint = Ember.colors.ink,
                            modifier = Modifier.size(12.dp))
                        Text(
                            if (item.preparing) stringResource(
                                StringRes.book_detail_preparing_format, mediaLabel(item.type),
                            ) else mediaLabel(item.type),
                            style = Ember.type.label.copy(fontSize = 13.sp),
                            color = if (item.preparing) Ember.colors.ink2 else Ember.colors.ink,
                        )
                    }
                }
            }
            book.rating?.takeIf { rating -> rating > 0 }?.let { rating ->
                val ratingLabel = "${stringResource(StringRes.books_sort_rating)} $rating"
                Text("★ $rating", style = Ember.type.meta, color = Ember.colors.ink2,
                    modifier = Modifier.semantics { contentDescription = ratingLabel })
            }
            below()
        }
    }
}
