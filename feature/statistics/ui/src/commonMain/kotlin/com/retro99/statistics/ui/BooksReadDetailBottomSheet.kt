package com.retro99.statistics.ui

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.CoilImage
import com.retro99.base.ui.compose.EmberBottomSheet
import com.retro99.base.ui.compose.Ember
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.EmberSheetTitle
import com.retro99.base.ui.compose.stringTextWrapper
import com.retro99.statistics.ui.model.BookReadingStatsUiModel
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.statistics_books_read_no_books
import resources.translations.statistics_books_read_title
import resources.translations.statistics_detail_session
import resources.translations.statistics_detail_sessions

@Composable
fun BooksReadDetailBottomSheet(
    booksReadDetailState: BooksReadDetailState,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    EmberBottomSheet(onDismiss = onDismiss, modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
        ) {
            EmberSheetTitle(stringResource(StringRes.statistics_books_read_title), Modifier.padding(bottom = 16.dp))

            when {
                booksReadDetailState.isLoading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(200.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }

                booksReadDetailState.error != null || booksReadDetailState.isCancelled -> {
                    StatisticsDetailLoadErrorContent(onRetry = onRetry)
                }

                booksReadDetailState.books.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(200.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(StringRes.statistics_books_read_no_books),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                else -> {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        itemsIndexed(booksReadDetailState.books) { index, book ->
                            BookReadItem(book = book)
                            if (index < booksReadDetailState.books.lastIndex) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(vertical = 4.dp),
                                    color = MaterialTheme.colorScheme.outlineVariant,
                                )
                            }
                        }
                        item {
                            Spacer(modifier = Modifier.height(16.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BookReadItem(
    book: BookReadingStatsUiModel,
    modifier: Modifier = Modifier,
) {
    val spokenTime = spokenReadingTime(book.totalTimeMs)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {} // one stop per book, not three
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (book.coverUrl != null) {
            CoilImage(
                data = book.coverUrl,
                cacheKey = "${book.bookUuid}_books_read",
                modifier = Modifier
                    .width(40.dp)
                    .aspectRatio(2f / 3f)
                    .clip(RoundedCornerShape(4.dp)),
                contentScale = ContentScale.Crop,
                contentDescription = null, // the title is read from the text beside it
            )
        } else {
            Icon(
                imageVector = Icons.Default.MenuBook,
                contentDescription = null,
                modifier = Modifier.size(40.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
        }

        Column(
            modifier = Modifier.weight(1f),
        ) {
            Text(
                text = book.bookTitle,
                style = Ember.type.meta.copy(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold),
                color = Ember.colors.ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = getSessionsText(book.sessionCount),
                style = Ember.type.meta.copy(fontSize = 13.sp, lineHeight = 18.sp),
                color = Ember.colors.ink2,
            )
        }

        Text(
            text = stringTextWrapper(book.totalTimeFormatted),
            modifier = Modifier.semantics { contentDescription = spokenTime },
            style = Ember.type.meta.copy(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold),
            color = Ember.colors.accentText,
        )
    }
}

@Composable
private fun getSessionsText(sessionCount: Long): String {
    return if (sessionCount == 1L) {
        stringResource(StringRes.statistics_detail_session)
    } else {
        stringResource(StringRes.statistics_detail_sessions, sessionCount)
    }
}
