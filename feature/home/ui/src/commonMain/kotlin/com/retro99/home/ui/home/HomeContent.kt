package com.retro99.home.ui.home

import com.retro99.books.domain.BookFinish
import com.retro99.books.domain.BookLength
import com.retro99.books.domain.BookReadingState
import com.retro99.books.domain.model.BookType
import com.retro99.cloudaccount.domain.model.CloudAuthState
import com.retro99.statistics.domain.model.ReadingGoalsProgress

/** How many covers "Up next" shows. */
const val UP_NEXT_LIMIT = 6

/** A streak is worth a word on Home from this many days. */
const val MIN_SHOWN_STREAK = 2

/** One copy of a book: a uuid means something only on its own server ([com.retro99.books.domain.model.SeriesSource]). */
data class HomeCopy(val serverId: String, val uuid: String)

/** One copy's place in its book. */
data class HomeCopyProgress(val progression: Double?, val length: BookLength?)

/**
 * A library book as Home needs it. [serverId], [uuid] and [bookType] are what opening it uses;
 * [copies] are every copy of a linked book, so the stored current book is found by any of them.
 */
data class HomeBook(
    val serverId: String,
    val uuid: String,
    val bookType: BookType,
    val title: String,
    val coverUrl: String?,
    val author: String?,
    val progression: Double?,
    val length: BookLength?,
    val state: BookReadingState,
    val lastReadMillis: Long?,
    val copies: Set<HomeCopy> = setOf(HomeCopy(serverId, uuid)),
    /** Each copy's own place; the entry's [progression] is the primary copy's. */
    val copyProgress: Map<HomeCopy, HomeCopyProgress> = emptyMap(),
) {
    /** The percent every surface shows ([BookFinish.shownPercent]). */
    val percent: Int get() = BookFinish.shownPercent(progression, length)

    /** The bar's fill, the story's share. */
    val fraction: Float get() = (BookFinish.storyProgression(progression, length) ?: 0.0).coerceIn(0.0, 1.0).toFloat()
}

/** The next book of a series the person has finished a book of. [afterMillis]: when the book before it was last read. */
data class HomeSeriesNext(
    val serverId: String,
    val uuid: String,
    val title: String,
    val coverUrl: String?,
    val seriesName: String,
    val afterMillis: Long?,
)

/** The book the app remembers as the one being read ([com.retro99.reader.domain.model.CurrentlyReadingDomainModel]). */
data class HomeCurrentRef(val serverId: String, val uuid: String, val bookType: BookType)

/** What the caption under an Up next cover says. */
sealed interface UpNextCaption {
    data class Percent(val value: Int) : UpNextCaption
    data class Series(val name: String) : UpNextCaption
}

data class HomeUpNextItem(
    val serverId: String,
    val uuid: String,
    val title: String,
    val coverUrl: String?,
    val caption: UpNextCaption,
)

/** The books part of Home: the Continue card and the Up next row. */
data class HomeContent(val continueBook: HomeBook?, val upNext: List<HomeUpNextItem>) {
    /** Nothing to resume and nothing waiting: Home shows its empty state. */
    val isEmpty: Boolean get() = continueBook == null && upNext.isEmpty()
}

/** The goal card; null while no goal is set. */
data class HomeGoalLine(
    val dailyMinutes: Int,
    val todayMinutes: Int,
    val dailyFraction: Float,
    val streakDays: Int,
    val booksTarget: Int,
    val booksFinished: Int,
    val year: Int,
)

/** What is wrong with Parrot Cloud, when something needs the person. */
enum class HomeCloudNote { SignIn, SignInAgain }

/**
 * The Continue book and Up next. Continue: the stored current book when the library still has it
 * (by any copy) and it is not finished, at any progress, else the most recently read started book; none when
 * [showContinue] is off (the "Continue-reading shortcut" setting). Up next: the other started,
 * unfinished books and the next book of each series, newest read first, once each, at most [limit].
 */
fun selectHomeContent(
    books: List<HomeBook>,
    nextInSeries: List<HomeSeriesNext>,
    current: HomeCurrentRef?,
    showContinue: Boolean,
    limit: Int = UP_NEXT_LIMIT,
): HomeContent {
    val started = books.filter { it.state == BookReadingState.Started }
    val continueBook = if (!showContinue) null else {
        // at any progress: a book just opened is still at 0% and Library's continue line shows it too
        val stored = current?.let { ref -> books.firstOrNull { it.state != BookReadingState.Finished && HomeCopy(ref.serverId, ref.uuid) in it.copies } }
            // opens as the copy that was read, shown with the library entry's title and cover and that copy's own progress
            ?.let { entry ->
                val own = entry.copyProgress[HomeCopy(current.serverId, current.uuid)]
                entry.copy(
                    serverId = current.serverId, uuid = current.uuid, bookType = current.bookType,
                    progression = own?.progression ?: entry.progression.takeIf { own == null },
                    length = own?.length ?: entry.length.takeIf { own == null },
                )
            }
        stored ?: started.maxByOrNull { it.lastReadMillis ?: Long.MIN_VALUE }
    }
    // one book per linked identity: entries that share any copy are the same book, the newest read wins
    val seen = continueBook?.copies.orEmpty().toMutableSet()
    val shown = started.sortedByDescending { it.lastReadMillis ?: Long.MIN_VALUE }.filter { b ->
        (seen.none { it in b.copies }).also { if (it) seen += b.copies }
    }
    val startedItems = shown.map {
        it.lastReadMillis to HomeUpNextItem(it.serverId, it.uuid, it.title, it.coverUrl, UpNextCaption.Percent(it.percent))
    }
    // every copy of every book already shown: the series snapshot is not grouped, so it lists a twin as its own book
    val taken = (shown + listOfNotNull(continueBook)).flatMap { it.copies }.toSet()
    val seriesItems = nextInSeries.filter { HomeCopy(it.serverId, it.uuid) !in taken }.map {
        it.afterMillis to HomeUpNextItem(it.serverId, it.uuid, it.title, it.coverUrl, UpNextCaption.Series(it.seriesName))
    }
    val upNext = (startedItems + seriesItems)
        .sortedByDescending { it.first ?: Long.MIN_VALUE } // stable: started books first on a tie
        .map { it.second }
        .distinctBy { HomeCopy(it.serverId, it.uuid) }
        .take(limit)
    return HomeContent(continueBook, upNext)
}

/** The goal card from the existing goals; null while none is set. A streak under [MIN_SHOWN_STREAK] days is left out. */
fun homeGoalLine(progress: ReadingGoalsProgress?, streakDays: Int): HomeGoalLine? {
    if (progress == null || !progress.goals.isAnySet) return null
    val daily = progress.goals.dailyMinutes
    return HomeGoalLine(
        dailyMinutes = daily,
        todayMinutes = (progress.todayMs / 60_000L).toInt(),
        dailyFraction = if (daily > 0) (progress.todayMs.toFloat() / progress.dailyTargetMs).coerceIn(0f, 1f) else 0f,
        streakDays = if (streakDays >= MIN_SHOWN_STREAK) streakDays else 0,
        booksTarget = progress.goals.booksPerYear,
        booksFinished = progress.booksFinishedThisYear,
        year = progress.year,
    )
}

/** Parrot Cloud needs the person only when signed out or when the session asks for the password again. */
fun homeCloudNote(state: CloudAuthState): HomeCloudNote? = when (state) {
    CloudAuthState.SignedOut -> HomeCloudNote.SignIn
    is CloudAuthState.ReauthenticationRequired -> HomeCloudNote.SignInAgain
    CloudAuthState.RestoringSession, is CloudAuthState.AwaitingEmailVerification,
    is CloudAuthState.SignedIn, is CloudAuthState.RefreshUnavailable -> null
}

/** Only offer the setup voice on the setup ebook, including before its first open. */
internal fun onboardingCardBook(content: HomeContent, books: List<HomeBook>, matchesSetup: (HomeBook) -> Boolean): HomeBook? {
    val candidates = content.continueBook?.let(::listOf) ?: books
    return candidates.firstOrNull { it.bookType == BookType.EBOOK && it.state != BookReadingState.Finished && matchesSetup(it) }
}
