package com.retro99.home.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import com.retro99.base.server.LOCAL_SERVER_ID
import com.retro99.onboarding.domain.StepId
import com.retro99.onboarding.ui.LibraryVoiceCardContent
import com.retro99.onboarding.ui.LibraryVoiceCardViewModel
import com.retro99.onboarding.ui.LibraryVoiceTerms
import com.retro99.onboarding.ui.TipCardsSection
import com.retro99.base.ui.compose.clipFill
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.retro99.base.ui.compose.LocalGuideEvents
import com.retro99.base.ui.compose.tipAnchor
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.emberFocusRing
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.compose.EmberCard
import com.retro99.base.ui.compose.EmberCover
import com.retro99.base.ui.compose.EmberEmptyState
import com.retro99.base.ui.compose.EmberMessageBox
import com.retro99.base.ui.compose.EmberProgress
import com.retro99.base.ui.compose.EmberTopBar
import com.retro99.base.ui.compose.StatusLine
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.base.ui.compose.centredMaxWidth
import com.retro99.base.ui.compose.contentMaxWidth
import com.retro99.base.ui.replay.noSessionReplay
import com.retro99.home.ui.navigation.CurrentlyReadingUiModel
import com.retro99.translations.PluralRes
import com.retro99.home.ui.navigation.ListenRequest
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel
import resources.translations.book_detail_continue_reading
import resources.translations.continue_reading_line_description
import resources.translations.continue_series_book
import resources.translations.home_cloud_note_sign_in
import resources.translations.home_cloud_note_sign_in_again
import resources.translations.home_cloud_note_sign_in_again_description
import resources.translations.home_cloud_note_sign_in_description
import resources.translations.home_continue_card_description
import resources.translations.home_listen_to
import resources.translations.listen_line_starting
import resources.translations.home_continue_eyebrow
import resources.translations.home_empty_message
import resources.translations.statistics_range_no_reading
import resources.translations.home_goal_books
import resources.translations.home_goal_streak
import resources.translations.home_goal_today
import resources.translations.home_load_failed
import resources.translations.home_load_failed_message
import resources.translations.home_tab_home
import resources.translations.home_up_next_item_percent
import resources.translations.home_up_next_title
import resources.translations.positions_loading
import resources.translations.home_empty_open_library
import resources.translations.series_try_again
import resources.translations.statistics_goals_sheet_title

/**
 * The Home tab: the Continue card, the goal line and Up next, with a cloud note beside the title
 * only when Parrot Cloud needs the person. Everything is read from what exists (positions, goals,
 * finish marks, Parrot Cloud sign-in); nothing is stored here.
 *
 * @param currentlyReading The book the app remembers as the one being read; Continue prefers it.
 * @param showContinue The "Continue-reading shortcut" setting; off hides the Continue card.
 * @param onContinue Opens the book at its place.
 * @param onOpenStatistics The goal card was tapped.
 */
@Composable
fun HomeScreen(
    currentlyReading: CurrentlyReadingUiModel?,
    showContinue: Boolean,
    onContinue: (book: HomeBook) -> Unit,
    onListen: (book: HomeBook) -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenBook: (serverId: String, bookUuid: String) -> Unit,
    onOpenCloud: () -> Unit,
    onOpenStatistics: () -> Unit,
    modifier: Modifier = Modifier,
    listenRequest: ListenRequest? = null,
    onOpenTip: (StepId) -> Unit = {},
    viewModel: HomeViewModel = koinViewModel(),
    setupVoice: LibraryVoiceCardViewModel = koinViewModel(),
) {
    val state by viewModel.viewState.collectAsStateWithLifecycle()
    val guide = LocalGuideEvents.current
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onIntent(HomeIntent.Resumed); guide.event("enter:library") }
    val current = currentlyReading?.let { HomeCurrentRef(it.serverId, it.bookUuid, it.bookType) }
    val content = remember(state.books, state.nextInSeries, current, showContinue) {
        selectHomeContent(state.books, state.nextInSeries, current, showContinue)
    }
    val voiceCard by setupVoice.card.collectAsStateWithLifecycle()
    val setupBook = if (showContinue && voiceCard != null) {
        onboardingCardBook(content, state.books) { book ->
            book.copies.any { it.serverId == LOCAL_SERVER_ID && setupVoice.matchesSetupBook(it.uuid, book.title, book.author) }
        }
    } else null
    val displayedContent = if (setupBook != null && content.continueBook == null) content.copy(continueBook = setupBook) else content
    val voiceControls: (@Composable () -> Unit)? = if (setupBook != null) voiceCard?.let { card ->
        {
            LibraryVoiceTerms(setupVoice)
            LibraryVoiceCardContent(
                card = card,
                onPlay = { setupVoice.playWithVoice { onListen(setupBook) } },
                onDownloadNow = setupVoice::downloadNow,
                onDownloadVoice = setupVoice::downloadVoice,
            )
        }
    } else null
    HomeScreenContent(
        loaded = state.loaded,
        loadFailed = state.loadFailed,
        upNextLoaded = state.seriesLoaded,
        content = displayedContent,
        goalLine = state.goalLine,
        cloudNote = state.cloudNote,
        onContinue = onContinue,
        onListen = { guide.event("listen"); onListen(it) },
        listenBusy = continueListenBusy(listenRequest, displayedContent.continueBook),
        onOpenLibrary = onOpenLibrary,
        onOpenBook = onOpenBook,
        onOpenCloud = onOpenCloud,
        onOpenStatistics = onOpenStatistics,
        onRetry = { viewModel.onIntent(HomeIntent.Retry) },
        modifier = modifier,
        voiceControls = voiceControls,
        tipCards = { TipCardsSection(onOpenTip, it) },
    )
}

/**
 * @param loadFailed The library could not be read; with nothing [loaded] Home says so and offers [onRetry].
 * @param upNextLoaded The series part answered or failed or its three-second deadline passed; until then Up next holds grey covers.
 */
@Composable
fun HomeScreenContent(
    loaded: Boolean,
    content: HomeContent,
    goalLine: HomeGoalLine?,
    cloudNote: HomeCloudNote?,
    onContinue: (book: HomeBook) -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenBook: (serverId: String, bookUuid: String) -> Unit,
    onOpenCloud: () -> Unit,
    modifier: Modifier = Modifier,
    onListen: (book: HomeBook) -> Unit = {},
    listenBusy: Boolean = false,
    loadFailed: Boolean = false,
    upNextLoaded: Boolean = true,
    onRetry: () -> Unit = {},
    onOpenStatistics: () -> Unit = {},
    voiceControls: (@Composable () -> Unit)? = null,
    tipCards: @Composable (Modifier) -> Unit = {},
) {
    val wide = LocalWindowWidthClass.current != WindowWidthClass.Compact
    val side = Modifier.padding(horizontal = 24.dp)
    Column(modifier.fillMaxSize().background(Ember.colors.bg).verticalScroll(rememberScrollState())) {
        EmberTopBar(title = stringResource(StringRes.home_tab_home))
        Column(if (wide) Modifier.centredMaxWidth(contentMaxWidth) else Modifier) {
            if (wide) cloudNote?.let { note ->
                StatusLine(cloudNoteStatusLine(note), onAction = { onOpenCloud() }, boxed = true, fixStyle = EmberButtonStyle.Text, modifier = side.padding(bottom = 12.dp))
            }
            val showEmpty = upNextLoaded && content.isEmpty
            when {
                !loaded && loadFailed -> EmberMessageBox(
                    message = stringResource(StringRes.home_load_failed_message),
                    modifier = side,
                    title = stringResource(StringRes.home_load_failed),
                    isError = true,
                ) {
                    EmberButton(stringResource(StringRes.series_try_again), onRetry, style = EmberButtonStyle.Outline)
                }
                !loaded -> HomeLoading()
                wide && !showEmpty -> Row(side, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        content.continueBook?.let { ContinueCard(it, onContinue, onListen, listenBusy, voiceControls = voiceControls) }
                        goalLine?.let { GoalCard(it, onOpenStatistics) }
                        tipCards(Modifier)
                    }
                    Column(Modifier.weight(1f)) {
                        if (upNextLoaded) UpNext(content.upNext, onOpenBook, wide = true) else UpNextLoading(wide = true)
                    }
                }
                else -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    content.continueBook?.let { ContinueCard(it, onContinue, onListen, listenBusy, side, voiceControls) }
                    goalLine?.let { GoalCard(it, onOpenStatistics, side) }
                    if (showEmpty) {
                        EmberEmptyState(
                            title = stringResource(StringRes.statistics_range_no_reading),
                            message = stringResource(StringRes.home_empty_message),
                            modifier = side,
                            icon = Icons.AutoMirrored.Outlined.MenuBook,
                            actionLabel = stringResource(StringRes.home_empty_open_library),
                            onAction = onOpenLibrary,
                        )
                    } else if (upNextLoaded) {
                        UpNext(content.upNext, onOpenBook, wide = false)
                    } else {
                        UpNextLoading(wide = false)
                    }
                    tipCards(side)
                }
            }
            // Rule 5: Home shows a cloud note only when Parrot Cloud needs the person; a quiet line under the content, not a card above the book (QA-BUG-2390).
            if (!wide) cloudNote?.let { note ->
                StatusLine(cloudNoteStatusLine(note), onAction = { onOpenCloud() }, boxed = false, fixStyle = EmberButtonStyle.Text, modifier = side.padding(top = 12.dp, bottom = 24.dp))
            }
        }
    }
}

@Composable
private fun ContinueCard(
    book: HomeBook,
    onContinue: (HomeBook) -> Unit,
    onListen: (HomeBook) -> Unit,
    listenBusy: Boolean,
    modifier: Modifier = Modifier,
    voiceControls: (@Composable () -> Unit)? = null,
) {
    val colors = Ember.colors
    val type = Ember.type
    val percent = book.percent
    val description = if (book.author != null) {
        stringResource(StringRes.home_continue_card_description, book.title, book.author, percent)
    } else {
        stringResource(StringRes.continue_reading_line_description, book.title, percent)
    }
    EmberCard(modifier) {
        Row(
            Modifier
                .fillMaxWidth()
                .tipAnchor("continue")
                .clickable(role = Role.Button) { onContinue(book) }
                // The filled button is the accessible action for both touch targets.
                .semantics { hideFromAccessibility() },
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            EmberCover(
                data = book.coverUrl,
                cacheKey = "home_continue_${book.serverId}:${book.uuid}",
                contentDescription = null,
                fallbackLabel = book.title,
                elevation = Ember.style.coverElevation,
                modifier = Modifier.size(width = 80.dp, height = 120.dp),
            )
            Column(Modifier.weight(1f).heightIn(min = 120.dp).noSessionReplay().clearAndSetSemantics {}) {
                Text(
                    text = stringResource(StringRes.home_continue_eyebrow),
                    style = type.eyebrow,
                    color = colors.accentText,
                )
                Spacer(Modifier.height(4.dp))
                Text(text = book.title, style = type.cardTitle, color = colors.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                book.author?.let {
                    Text(text = it, style = type.author, color = colors.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.weight(1f))
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    EmberProgress(progress = book.fraction, height = Ember.style.progressHeight, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Text(text = "$percent%", style = type.label, color = colors.ink2)
                }
            }
        }
        val actions = homeCardActions(book.bookType)
        Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            EmberButton(
                text = stringResource(StringRes.book_detail_continue_reading),
                onClick = { onContinue(book) },
                modifier = Modifier.weight(1f).semantics { contentDescription = description },
                // An audiobook's one button plays; the others open the book and leave playing to the icon.
                icon = if (actions.listen == null) Icons.Default.PlayArrow else Icons.AutoMirrored.Outlined.MenuBook,
                maxLines = 2,
            )
            // One filled action; the round Play beside it listens when the book can be listened to (QA-BUG-2275).
            if (actions.listen != null && voiceControls == null) {
                val listenLabel = stringResource(StringRes.home_listen_to, book.title)
                val startingLabel = stringResource(StringRes.listen_line_starting, book.title)
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .emberFocusRing(CircleShape)
                        .clipFill(colors.accent, CircleShape)
                        .clickable(role = Role.Button) { onListen(book) }
                        .semantics {
                            contentDescription = listenLabel
                            if (listenBusy) stateDescription = startingLabel
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(24.dp), tint = colors.onAccent)
                    // The reader's own play control shows the same thin ring around its icon while it waits for audio.
                    if (listenBusy) CircularProgressIndicator(Modifier.size(40.dp), color = colors.onAccent, strokeWidth = 2.dp)
                }
            }
        }
        voiceControls?.invoke()
    }
}

@Composable
private fun GoalCard(line: HomeGoalLine, onOpenStatistics: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Ember.colors
    val type = Ember.type
    val today = if (line.dailyMinutes > 0) {
        stringResource(StringRes.home_goal_today, line.todayMinutes, line.dailyMinutes)
    } else null
    val streak = if (today != null && line.streakDays > 0) {
        pluralStringResource(PluralRes.home_goal_streak, line.streakDays, line.streakDays)
    } else null
    val books = if (line.booksTarget > 0) {
        stringResource(StringRes.home_goal_books, line.year, line.booksFinished, line.booksTarget)
    } else null
    val title = stringResource(StringRes.statistics_goals_sheet_title)
    val description = listOfNotNull(title, today, streak, books).joinToString(". ")
    // The whole card opens Statistics (QA-BUG-2515); the clickable comes first so the label below does not clear its action.
    EmberCard(
        contentPadding = 16.dp,
        modifier = modifier
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onOpenStatistics)
            .clearAndSetSemantics { contentDescription = description },
    ) {
        if (today != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                Text(
                    text = today,
                    style = type.label,
                    color = colors.ink,
                    modifier = Modifier.weight(1f),
                )
                if (streak != null) {
                    Text(
                        text = streak,
                        style = type.meta,
                        color = colors.ink2,
                        modifier = Modifier.padding(start = 12.dp),
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            EmberProgress(progress = line.dailyFraction, height = Ember.style.progressHeight, modifier = Modifier.fillMaxWidth())
        }
        if (books != null) {
            if (today != null) Spacer(Modifier.height(14.dp))
            Text(
                text = books,
                style = type.label,
                color = colors.ink,
            )
            Spacer(Modifier.height(8.dp))
            EmberProgress(
                progress = (line.booksFinished.toFloat() / line.booksTarget).coerceIn(0f, 1f),
                height = Ember.style.progressHeight,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UpNext(items: List<HomeUpNextItem>, onOpenBook: (String, String) -> Unit, wide: Boolean) {
    if (items.isEmpty()) return
    Text(
        text = stringResource(StringRes.home_up_next_title),
        style = Ember.type.section,
        color = Ember.colors.ink,
        modifier = Modifier.padding(horizontal = if (wide) 0.dp else 24.dp, vertical = 12.dp).semantics { heading() },
    )
    if (wide) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            items.forEach { UpNextCover(it, onOpenBook) }
        }
    } else {
        LazyRow(contentPadding = PaddingValues(horizontal = 24.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            items(items, key = { "${it.serverId}:${it.uuid}" }) { UpNextCover(it, onOpenBook) }
        }
    }
}

@Composable
private fun UpNextCover(item: HomeUpNextItem, onOpenBook: (String, String) -> Unit) {
    val caption: String
    val name: String
    when (val c = item.caption) {
        is UpNextCaption.Percent -> {
            caption = "${c.value}%"
            name = stringResource(StringRes.home_up_next_item_percent, item.title, c.value)
        }
        is UpNextCaption.Series -> {
            caption = c.name
            name = stringResource(StringRes.continue_series_book, item.title, c.name)
        }
    }
    Column(
        Modifier
            .width(92.dp)
            .clickable(role = Role.Button) { onOpenBook(item.serverId, item.uuid) }
            .clearAndSetSemantics { contentDescription = name },
    ) {
        EmberCover(
            data = item.coverUrl,
            cacheKey = "${item.serverId}:${item.uuid}",
            contentDescription = null,
            fallbackLabel = item.title,
            modifier = Modifier.size(width = 92.dp, height = 138.dp),
        )
        Spacer(Modifier.height(6.dp))
        if (LocalWindowWidthClass.current == WindowWidthClass.Compact) Text(text = item.title, style = Ember.type.meta, color = Ember.colors.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(text = caption, style = Ember.type.meta, color = Ember.colors.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Grey covers where Up next will be, while the series part has not answered: the row never pops in under the card. */
@Composable
private fun UpNextLoading(wide: Boolean) {
    if (Ember.style.isEink) {
        Text(
            text = stringResource(StringRes.positions_loading),
            style = Ember.type.meta,
            color = Ember.colors.ink2,
            modifier = Modifier.padding(horizontal = if (wide) 0.dp else 24.dp, vertical = 12.dp),
        )
        return
    }
    val track = Ember.colors.track
    Row(
        Modifier.padding(horizontal = if (wide) 0.dp else 24.dp, vertical = 12.dp).noSessionReplay().clearAndSetSemantics {},
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        repeat(3) { Spacer(Modifier.size(width = 92.dp, height = 138.dp).background(track, RoundedCornerShape(8.dp))) }
    }
}

/** Grey blocks where the card and the covers will be; E-ink has no motion or grey, so it says "Loading…". */
@Composable
private fun HomeLoading() {
    if (Ember.style.isEink) {
        Text(
            text = stringResource(StringRes.positions_loading),
            style = Ember.type.meta,
            color = Ember.colors.ink2,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
        )
        return
    }
    val track = Ember.colors.track
    Column(Modifier.padding(horizontal = 24.dp).noSessionReplay().clearAndSetSemantics {}, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Spacer(Modifier.fillMaxWidth().height(204.dp).background(track, RoundedCornerShape(20.dp)))
        Spacer(Modifier.fillMaxWidth().height(64.dp).background(track, RoundedCornerShape(20.dp)))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            repeat(3) { Spacer(Modifier.size(width = 92.dp, height = 138.dp).background(track, RoundedCornerShape(8.dp))) }
        }
    }
}

/**
 * Home's Continue Play is busy from the tap until the mini-player shows the voice (the request is active and its playback
 * not yet seen), and only for the book on the card.
 */
internal fun continueListenBusy(request: ListenRequest?, book: HomeBook?): Boolean =
    request != null && book != null && request.isActive && !request.playbackSeen &&
        request.destination.bookUuid == book.uuid && request.destination.serverId == book.serverId
