package com.retro99.books.ui.detail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberBottomSheet
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.books.ui.model.BookUiModel
import com.retro99.hardcover.Hardcover
import com.retro99.hardcover.HardcoverBookHit
import com.retro99.hardcover.HardcoverResult
import com.retro99.hardcover.HardcoverService
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.hardcover_book_change
import resources.translations.hardcover_book_match
import resources.translations.hardcover_book_matched
import resources.translations.hardcover_book_not_matched
import resources.translations.hardcover_book_sent
import resources.translations.hardcover_book_title
import resources.translations.hardcover_book_unlink
import resources.translations.hardcover_error_offline
import resources.translations.hardcover_error_server
import resources.translations.hardcover_hit_isbn
import resources.translations.hardcover_hit_pages
import resources.translations.hardcover_problem_book
import resources.translations.hardcover_rating_clear
import resources.translations.hardcover_rating_less
import resources.translations.hardcover_rating_more
import resources.translations.hardcover_rating_none
import resources.translations.hardcover_rating_title
import resources.translations.hardcover_rating_value
import resources.translations.hardcover_sheet_intro
import resources.translations.hardcover_sheet_no_results
import resources.translations.hardcover_sheet_none
import resources.translations.hardcover_sheet_retry
import resources.translations.hardcover_sheet_searching
import resources.translations.hardcover_sheet_title
import resources.translations.hardcover_status_read
import resources.translations.hardcover_status_reading
import resources.translations.hardcover_status_want

private const val SEND_DELAY_MS = 2_000L

/** The next rating when the reader taps "higher" or "lower": half steps from 0.5 to 5; below 0.5 removes it; from none it starts at 3. */
internal fun steppedRating(current: Double?, up: Boolean): Double? = when {
    current == null -> 3.0
    up -> (current + 0.5).coerceAtMost(5.0)
    current <= 0.5 -> null
    else -> current - 0.5
}

/** "4.5", "4": a rating as people write it. */
internal fun ratingText(rating: Double): String = if (rating % 1.0 == 0.0) rating.toInt().toString() else rating.toString()

/** What the match sheet shows for a [HardcoverService.suggestions] answer. */
internal sealed interface HardcoverMatchState {
    data object Loading : HardcoverMatchState
    data class Hits(val hits: List<HardcoverBookHit>) : HardcoverMatchState
    data object Empty : HardcoverMatchState
    data object Offline : HardcoverMatchState
    data object Trouble : HardcoverMatchState
}

internal fun hardcoverMatchStateOf(result: HardcoverResult<List<HardcoverBookHit>>): HardcoverMatchState = when (result) {
    is HardcoverResult.Ok -> if (result.value.isEmpty()) HardcoverMatchState.Empty else HardcoverMatchState.Hits(result.value)
    HardcoverResult.Offline -> HardcoverMatchState.Offline
    else -> HardcoverMatchState.Trouble
}

private fun statusRes(status: Int?) = when (status) {
    Hardcover.STATUS_READ -> StringRes.hardcover_status_read
    Hardcover.STATUS_READING -> StringRes.hardcover_status_reading
    Hardcover.STATUS_WANT_TO_READ -> StringRes.hardcover_status_want
    else -> null
}

/**
 * The book page's Hardcover row: match the book once, see what was sent, rate it when finished, stop sharing it.
 * Nothing shows until a token is connected in Settings.
 */
@Composable
internal fun BookDetailHardcoverRow(service: HardcoverService, book: BookUiModel, finished: Boolean) {
    val local by service.local.collectAsState()
    if (!local.connected) return
    val uuid = book.uuid
    val link by remember(service, uuid) { service.observeLink(uuid) }.collectAsState(null)
    val push by remember(service, uuid) { service.observePush(uuid) }.collectAsState(null)
    var sheet by remember(uuid) { mutableStateOf(false) }
    // A match, a finish or a rating goes out a moment later, not only when the book is closed; a pass with nothing due sends nothing.
    LaunchedEffect(finished, link?.bookId, link?.rating) { if (link != null) { delay(SEND_DELAY_MS); service.sendSoon() } }
    val matchedText = link?.let { stringResource(StringRes.hardcover_book_matched, it.title.ifBlank { "#${it.bookId}" }) }
    val sentText = statusRes(push?.status)?.let { stringResource(StringRes.hardcover_book_sent, stringResource(it)) }
    val line = when {
        local.expired -> stringResource(StringRes.hardcover_problem_book)
        link == null -> stringResource(StringRes.hardcover_book_not_matched)
        else -> listOfNotNull(matchedText, sentText).joinToString("\n")
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BookDetailSavedRow(line, onClick = null, title = stringResource(StringRes.hardcover_book_title), icon = Icons.AutoMirrored.Filled.MenuBook, showChevron = false)
        DetailButton(
            stringResource(if (link == null) StringRes.hardcover_book_match else StringRes.hardcover_book_change),
            onClick = { sheet = true },
            neutral = true,
        )
        if (link != null) {
            if (finished) RatingRow(link?.rating, onRate = { service.rate(uuid, it) })
            DetailButton(stringResource(StringRes.hardcover_book_unlink), onClick = { service.unlink(uuid) }, neutral = true)
        }
    }
    if (sheet) {
        MatchSheet(service, book, onPicked = { hit -> service.link(uuid, hit); sheet = false }, onDismiss = { sheet = false })
    }
}

@Composable
private fun RatingRow(rating: Double?, onRate: (Double?) -> Unit) {
    val colors = Ember.colors
    val value = rating?.let { stringResource(StringRes.hardcover_rating_value, ratingText(it)) } ?: stringResource(StringRes.hardcover_rating_none)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(StringRes.hardcover_rating_title), style = Ember.type.meta, color = colors.ink2)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Filled.Star, null, tint = if (rating != null) colors.accentText else colors.ink2, modifier = Modifier.size(18.dp))
                Text(value, color = colors.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
        }
        IconButton(onClick = { onRate(steppedRating(rating, up = false)) }, enabled = rating != null, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Filled.Remove, stringResource(StringRes.hardcover_rating_less), tint = if (rating != null) colors.ink else colors.ink2)
        }
        IconButton(onClick = { onRate(steppedRating(rating, up = true)) }, enabled = rating != 5.0, modifier = Modifier.size(48.dp)) {
            Icon(Icons.Filled.Add, stringResource(StringRes.hardcover_rating_more), tint = if (rating != 5.0) colors.ink else colors.ink2)
        }
    }
    if (rating != null) {
        EmberButton(stringResource(StringRes.hardcover_rating_clear), onClick = { onRate(null) }, style = EmberButtonStyle.Text, modifier = Modifier.heightIn(min = 48.dp))
    }
}

@Composable
private fun MatchSheet(service: HardcoverService, book: BookUiModel, onPicked: (HardcoverBookHit) -> Unit, onDismiss: () -> Unit) {
    val colors = Ember.colors
    var attempt by remember { mutableStateOf(0) }
    var state by remember { mutableStateOf<HardcoverMatchState>(HardcoverMatchState.Loading) }
    LaunchedEffect(attempt) {
        state = HardcoverMatchState.Loading
        state = hardcoverMatchStateOf(service.suggestions(book.title, book.authors.joinToString(", ").ifBlank { null }, book.isbn))
    }
    EmberBottomSheet(onDismiss = onDismiss) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(stringResource(StringRes.hardcover_sheet_title), style = Ember.type.cardTitle, color = colors.ink)
            Text(stringResource(StringRes.hardcover_sheet_intro), style = Ember.type.meta, color = colors.ink2)
            Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (val s = state) {
                    HardcoverMatchState.Loading -> Row(Modifier.heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = colors.ink2)
                        Text(stringResource(StringRes.hardcover_sheet_searching), color = colors.ink2)
                    }
                    is HardcoverMatchState.Hits -> s.hits.forEach { hit -> HitRow(hit) { onPicked(hit) } }
                    HardcoverMatchState.Empty -> Text(stringResource(StringRes.hardcover_sheet_no_results), color = colors.ink2)
                    HardcoverMatchState.Offline -> Failure(stringResource(StringRes.hardcover_error_offline)) { attempt++ }
                    HardcoverMatchState.Trouble -> Failure(stringResource(StringRes.hardcover_error_server)) { attempt++ }
                }
            }
            EmberButton(stringResource(StringRes.hardcover_sheet_none), onClick = onDismiss, style = EmberButtonStyle.Outline, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp))
        }
    }
}

@Composable
private fun Failure(message: String, onRetry: () -> Unit) {
    Text(message, color = Ember.colors.ink, fontSize = 14.sp, lineHeight = 20.sp)
    EmberButton(stringResource(StringRes.hardcover_sheet_retry), onClick = onRetry, style = EmberButtonStyle.Outline, modifier = Modifier.heightIn(min = 48.dp))
}

@Composable
private fun HitRow(hit: HardcoverBookHit, onClick: () -> Unit) {
    val colors = Ember.colors
    val pages = hit.pages?.let { stringResource(StringRes.hardcover_hit_pages, it) }
    val detail = listOfNotNull(hit.authors.ifBlank { null }, pages, hit.year?.toString()).joinToString(" · ")
    Column(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClick = onClick).padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(hit.title, color = colors.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        if (detail.isNotEmpty()) Text(detail, style = Ember.type.meta, color = colors.ink2)
        if (hit.byIsbn) Text(stringResource(StringRes.hardcover_hit_isbn), style = Ember.type.meta, color = colors.success, fontWeight = FontWeight.Bold)
    }
}
