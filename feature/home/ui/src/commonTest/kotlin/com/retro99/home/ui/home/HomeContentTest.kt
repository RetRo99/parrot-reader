package com.retro99.home.ui.home

import com.retro99.books.domain.BookReadingState
import com.retro99.books.domain.model.BookType
import com.retro99.cloudaccount.domain.model.CloudAccount
import com.retro99.cloudaccount.domain.model.CloudAuthState
import com.retro99.statistics.domain.model.ReadingGoals
import com.retro99.statistics.domain.model.ReadingGoalsProgress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Home: which book is the Continue card, what Up next holds and in what order, the goal line and the cloud note. */
class HomeContentTest {
    private fun book(
        uuid: String,
        state: BookReadingState = BookReadingState.Started,
        read: Long? = null,
        progression: Double? = if (state == BookReadingState.NotStarted) null else 0.4,
        copies: Set<String> = setOf(uuid),
        otherServers: Set<HomeCopy> = emptySet(),
        type: BookType = BookType.EBOOK,
        server: String = "s1",
        title: String = "Title $uuid",
    ) = HomeBook(server, uuid, type, title, null, "Author $uuid", progression, null, state, read, copies.map { HomeCopy(server, it) }.toSet() + otherServers)

    private fun next(uuid: String, series: String = "Series $uuid", after: Long? = null, server: String = "s1") =
        HomeSeriesNext(server, uuid, "Title $uuid", null, series, after)

    private fun current(uuid: String, server: String = "s1") = HomeCurrentRef(server, uuid, BookType.EBOOK)

    private fun select(
        books: List<HomeBook>,
        nextInSeries: List<HomeSeriesNext> = emptyList(),
        current: HomeCurrentRef? = null,
        showContinue: Boolean = true,
    ) = selectHomeContent(books, nextInSeries, current, showContinue)

    // Continue card

    @Test
    fun `the setup card offers a library book that was never started`() {
        val fresh = book("a", state = BookReadingState.NotStarted)
        assertEquals(fresh, onboardingCardBook(select(listOf(fresh)), listOf(fresh)) { it.uuid == fresh.uuid })
    }

    @Test
    fun `the setup card prefers the Continue book and has none for an empty library`() {
        val started = book("b")
        val fresh = book("a", state = BookReadingState.NotStarted)
        val books = listOf(fresh, started)
        assertEquals(started, onboardingCardBook(select(books), books) { it.uuid == started.uuid })
        assertNull(onboardingCardBook(select(books), books) { it.uuid == fresh.uuid })
        assertNull(onboardingCardBook(select(emptyList()), emptyList()) { true })
    }

    @Test
    fun `a stored copy that was never opened shows no progress and not the primary copy's`() {
        val primary = book("a", read = 900, progression = 0.6, otherServers = setOf(HomeCopy("s2", "a2")))
            .copy(copyProgress = mapOf(HomeCopy("s1", "a") to HomeCopyProgress(0.6, null), HomeCopy("s2", "a2") to HomeCopyProgress(null, null)))
        assertEquals(0, select(listOf(primary), current = current("a2", server = "s2")).continueBook?.percent)
    }

    @Test
    fun `Continue shows the stored copy's own progress when it is not the primary copy`() {
        val primary = book("a", read = 900, progression = 0.0, otherServers = setOf(HomeCopy("s2", "a2")))
            .copy(copyProgress = mapOf(HomeCopy("s1", "a") to HomeCopyProgress(0.0, null), HomeCopy("s2", "a2") to HomeCopyProgress(0.7, null)))
        val content = select(listOf(primary), current = current("a2", server = "s2"))
        assertEquals("a2", content.continueBook?.uuid)
        assertEquals(70, content.continueBook?.percent)
    }

    @Test
    fun `two started entries that are copies of one book show once in Up next`() {
        val twinA = book("a", read = 300, otherServers = setOf(HomeCopy("s2", "a2")))
        val twinB = book("b", read = 200, copies = setOf("b"), otherServers = setOf(HomeCopy("s2", "a2")))
        val content = select(listOf(book("top", read = 900), twinA, twinB))
        assertEquals(listOf("a"), content.upNext.map { it.uuid })
    }

    @Test
    fun `Continue is the stored current book when it is in the library and not finished`() {
        val content = select(listOf(book("a", read = 900), book("b", read = 100)), current = current("b"))
        assertEquals("b", content.continueBook?.uuid)
    }

    @Test
    fun `a finished current book is skipped and the newest read started book takes its place`() {
        val content = select(
            listOf(book("done", BookReadingState.Finished, read = 9_000), book("a", read = 100), book("b", read = 500)),
            current = current("done"),
        )
        assertEquals("b", content.continueBook?.uuid)
    }

    @Test
    fun `with no stored current book Continue is the most recently read started book`() {
        val content = select(listOf(book("a", read = 100), book("b", read = 700), book("c", read = 300)))
        assertEquals("b", content.continueBook?.uuid)
    }

    @Test
    fun `a current book that left the library is dropped`() {
        val content = select(listOf(book("a", read = 100)), current = current("gone"))
        assertEquals("a", content.continueBook?.uuid)
    }

    @Test
    fun `a current book is found by any copy of a linked book and opens as the copy that was read`() {
        val linked = book("primary", otherServers = setOf(HomeCopy("s2", "other")), read = 5)
        val ref = HomeCurrentRef("s2", "other", BookType.READALOUD)
        val continueBook = select(listOf(linked), current = ref).continueBook
        assertEquals("s2", continueBook?.serverId)
        assertEquals("other", continueBook?.uuid)
        assertEquals(BookType.READALOUD, continueBook?.bookType)
        assertEquals("Title primary", continueBook?.title)
    }

    @Test
    fun `books never started or finished are never the fallback Continue`() {
        val content = select(listOf(book("new", BookReadingState.NotStarted), book("done", BookReadingState.Finished, read = 5)))
        assertNull(content.continueBook)
    }

    @Test
    fun `a started book with no read time still beats none and loses to one with a time`() {
        assertEquals("untimed", select(listOf(book("untimed", read = null))).continueBook?.uuid)
        assertEquals("timed", select(listOf(book("untimed", read = null), book("timed", read = 1))).continueBook?.uuid)
    }

    @Test
    fun `with the shortcut off there is no Continue card and its book moves to Up next`() {
        val content = select(listOf(book("a", read = 100), book("b", read = 700)), current = current("a"), showContinue = false)
        assertNull(content.continueBook)
        assertEquals(listOf("b", "a"), content.upNext.map { it.uuid })
    }

    @Test
    fun `a stored current book just opened at 0 percent is the Continue card`() {
        val content = select(
            listOf(book("old", read = 900), book("fresh", BookReadingState.NotStarted, read = 5)),
            current = current("fresh"),
        )
        assertEquals("fresh", content.continueBook?.uuid)
        assertEquals(listOf("old"), content.upNext.map { it.uuid })
    }

    @Test
    fun `a stored current book at 0 percent is Continue when it is the only book`() {
        val content = select(listOf(book("fresh", BookReadingState.NotStarted)), current = current("fresh"))
        assertEquals("fresh", content.continueBook?.uuid)
    }

    @Test
    fun `a stored non primary linked copy is Continue when only that copy has progress`() {
        // the library entry is the primary copy, which has no progress; the copy that was read is "other"
        val linked = book("primary", BookReadingState.NotStarted, copies = setOf("primary", "other"))
        val content = select(listOf(linked, book("old", read = 100)), current = current("other"))
        assertEquals("other", content.continueBook?.uuid)
        assertEquals(listOf("old"), content.upNext.map { it.uuid })
    }

    // Up next

    @Test
    fun `Up next never repeats the Continue book`() {
        val content = select(listOf(book("a", read = 100), book("b", read = 700)))
        assertEquals("b", content.continueBook?.uuid)
        assertEquals(listOf("a"), content.upNext.map { it.uuid })
    }

    @Test
    fun `Up next is newest read first and mixes started books with the next book of a series`() {
        val content = select(
            books = listOf(book("cont", read = 1_000), book("old", read = 100), book("mid", read = 500)),
            nextInSeries = listOf(next("n1", after = 800), next("n2", after = 50)),
        )
        assertEquals(listOf("n1", "mid", "old", "n2"), content.upNext.map { it.uuid })
    }

    @Test
    fun `a linked twin of a started book is not Up next again as the next in a series`() {
        val started = book("a", copies = setOf("a", "a2"), read = 100)
        val content = select(
            listOf(book("cont", read = 900), started),
            nextInSeries = listOf(next("a2", after = 50)),
        )
        assertEquals(listOf("a"), content.upNext.map { it.uuid })
    }

    @Test
    fun `a linked twin of the Continue book is not Up next as the next in a series`() {
        val cont = book("cont", copies = setOf("cont", "cont2"), read = 900)
        val content = select(listOf(cont), nextInSeries = listOf(next("cont2", after = 50)))
        assertTrue(content.upNext.isEmpty())
    }

    @Test
    fun `two books with the same id on different servers are two books`() {
        val content = select(
            listOf(book("cont", read = 900), book("x", server = "s1", read = 10), book("x", server = "s2", read = 20)),
        )
        assertEquals(listOf("s2", "s1"), content.upNext.map { it.serverId })
    }

    @Test
    fun `the Continue book hides only the book of its own server`() {
        val content = select(listOf(book("x", server = "s1", read = 900), book("x", server = "s2", read = 100)))
        assertEquals("s1", content.continueBook?.serverId)
        assertEquals(listOf("s2"), content.upNext.map { it.serverId })
    }

    @Test
    fun `the stored current book is found on its own server`() {
        val content = select(
            listOf(book("x", server = "s1", read = 900, title = "On s1"), book("x", server = "s2", read = 100, title = "On s2")),
            current = current("x", server = "s2"),
        )
        assertEquals("On s2", content.continueBook?.title)
    }

    @Test
    fun `the next in a series is kept when only another server has a started book with its id`() {
        val content = select(
            listOf(book("cont", read = 900), book("x", server = "s1", read = 100)),
            nextInSeries = listOf(next("x", server = "s2", after = 50)),
        )
        assertEquals(listOf("s2" to "x", "s1" to "x"), content.upNext.map { it.serverId to it.uuid }.sortedByDescending { it.first })
    }

    @Test
    fun `Up next holds at most six and takes the newest`() {
        val books = (1..10).map { book("b$it", read = it.toLong()) }
        val content = select(books)
        assertEquals("b10", content.continueBook?.uuid)
        assertEquals(UP_NEXT_LIMIT, content.upNext.size)
        assertEquals((9 downTo 4).map { "b$it" }, content.upNext.map { it.uuid })
    }

    @Test
    fun `an unknown read time sorts last`() {
        val content = select(
            books = listOf(book("cont", read = 9), book("untimed", read = null), book("timed", read = 1)),
            nextInSeries = listOf(next("n", after = null)),
        )
        assertEquals(listOf("timed", "untimed", "n"), content.upNext.map { it.uuid })
    }

    @Test
    fun `a book that is both started and the next in its series shows once as started`() {
        val content = select(listOf(book("cont", read = 9), book("x", read = 5)), nextInSeries = listOf(next("x", after = 99)))
        assertEquals(listOf("x"), content.upNext.map { it.uuid })
        assertTrue(content.upNext.single().caption is UpNextCaption.Percent)
    }

    @Test
    fun `the next book of a series is not a duplicate of the Continue book`() {
        val content = select(listOf(book("cont", read = 9)), nextInSeries = listOf(next("cont")))
        assertTrue(content.upNext.isEmpty())
    }

    @Test
    fun `captions say the percent for a started book and the series for a next book`() {
        val content = select(
            books = listOf(book("cont", read = 9), book("p", read = 5, progression = 0.42)),
            nextInSeries = listOf(next("n", series = "Dune", after = 1)),
        )
        assertEquals(UpNextCaption.Percent(42), content.upNext.first { it.uuid == "p" }.caption)
        assertEquals(UpNextCaption.Series("Dune"), content.upNext.first { it.uuid == "n" }.caption)
    }

    @Test
    fun `a finished or never started book is not in Up next`() {
        val content = select(listOf(book("cont", read = 9), book("done", BookReadingState.Finished, read = 8), book("new", BookReadingState.NotStarted)))
        assertTrue(content.upNext.isEmpty())
    }

    // Empty states

    @Test
    fun `a new user with no books has an empty Home`() {
        val content = select(emptyList())
        assertNull(content.continueBook)
        assertTrue(content.isEmpty)
    }

    @Test
    fun `books that are all unread leave Home empty`() {
        assertTrue(select(listOf(book("a", BookReadingState.NotStarted))).isEmpty)
    }

    @Test
    fun `Home is not empty with only Up next or only Continue`() {
        assertFalse(select(listOf(book("a", read = 1)), showContinue = false).isEmpty)
        assertFalse(select(listOf(book("a", read = 1))).isEmpty)
        assertFalse(select(emptyList(), nextInSeries = listOf(next("n"))).isEmpty)
    }

    // Goal line

    private fun progress(
        daily: Int = 30,
        books: Int = 0,
        todayMs: Long = 18 * 60_000L,
        finished: Int = 0,
    ) = ReadingGoalsProgress(ReadingGoals(dailyMinutes = daily, booksPerYear = books), todayMs, 0, finished, 2026, true)

    @Test
    fun `no goal set means no goal line`() {
        assertNull(homeGoalLine(null, streakDays = 9))
    }

    @Test
    fun `a daily goal shows minutes today the fill and the streak`() {
        val line = homeGoalLine(progress(), streakDays = 6)!!
        assertEquals(30, line.dailyMinutes)
        assertEquals(18, line.todayMinutes)
        assertEquals(0.6f, line.dailyFraction)
        assertEquals(6, line.streakDays)
        assertEquals(0, line.booksTarget)
    }

    @Test
    fun `minutes over the goal keep the real number and fill the bar`() {
        val line = homeGoalLine(progress(todayMs = 45 * 60_000L), streakDays = 0)!!
        assertEquals(45, line.todayMinutes)
        assertEquals(1f, line.dailyFraction)
    }

    @Test
    fun `a streak of one day is not shown`() {
        assertEquals(0, homeGoalLine(progress(), streakDays = 1)!!.streakDays)
        assertEquals(2, homeGoalLine(progress(), streakDays = 2)!!.streakDays)
    }

    @Test
    fun `a books goal alone still shows a line`() {
        val line = homeGoalLine(progress(daily = 0, books = 12, finished = 3), streakDays = 0)!!
        assertEquals(0, line.dailyMinutes)
        assertEquals(12, line.booksTarget)
        assertEquals(3, line.booksFinished)
        assertEquals(2026, line.year)
    }

    @Test
    fun `partial minutes round down`() {
        assertEquals(1, homeGoalLine(progress(todayMs = 119_999L), 0)!!.todayMinutes)
    }

    // Cloud note

    private val account = CloudAccount("id", "a@b.c")

    @Test
    fun `signed out shows the sign in note`() {
        assertEquals(HomeCloudNote.SignIn, homeCloudNote(CloudAuthState.SignedOut))
    }

    @Test
    fun `an expired session asks to sign in again`() {
        assertEquals(HomeCloudNote.SignInAgain, homeCloudNote(CloudAuthState.ReauthenticationRequired(account)))
    }

    @Test
    fun `a signed in or restoring or offline session shows no note`() {
        assertNull(homeCloudNote(CloudAuthState.SignedIn(account)))
        assertNull(homeCloudNote(CloudAuthState.RestoringSession))
        assertNull(homeCloudNote(CloudAuthState.RefreshUnavailable(account)))
        assertNull(homeCloudNote(CloudAuthState.AwaitingEmailVerification("a@b.c")))
    }
}
