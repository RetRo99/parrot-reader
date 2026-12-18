package com.retro99.books.domain.model

import com.retro99.books.domain.BookReadingState
import com.retro99.books.domain.model.links.*
import com.retro99.server.api.ServerType
import kotlin.test.*

class SeriesBrowseTest {
    private fun membership(name: String = "The Salt Roads", number: Double? = null) =
        SeriesDomainModel("membership", name, null, number, null, null)
    private fun entry(book: BookDomainModel, progress: Double? = null) = BookWithProgressDomainModel(book,
        progress?.let { BookProgressInfoDomainModel(book.uuid, it, null, false, false, false) })

    @Test fun mergesNamesRetainsSourcesAndCountsLinkedBookOnce() {
        val st = testServerBook("st").copy(series = listOf(membership(number = 2.0)))
        val abs = testServerBook("abs", ServerType.Audiobookshelf).copy(series = listOf(membership(" the SALT  roads ", 2.0)))
        val catalogues = listOf(
            membership().copy(sources = listOf(SeriesSource(st.serverId, "st-series"))),
            membership("THE SALT ROADS").copy(sources = listOf(SeriesSource(abs.serverId, "abs-series"))),
        )
        val series = buildSeriesBrowse(catalogues, listOf(entry(st, .62), entry(abs, .43)),
            listOf(BookLink("linked", setOf(st.copyKey(), abs.copyKey())))).single()
        assertEquals(1, series.books.size)
        assertEquals(setOf(st.serverId, abs.serverId), series.sources.map { it.serverId }.toSet())
        assertEquals(.62, series.progress)
    }

    @Test fun libraryPrimaryDoesNotLoseServerMembershipOrItsOwnProgress() {
        val local = testLibraryBook("local")
        val st = testServerBook("st").copy(series = listOf(membership(number = 2.5)))
        val series = buildSeriesBrowse(emptyList(), listOf(entry(local, .3), entry(st, .8)),
            listOf(BookLink("linked", setOf(local.copyKey(), st.copyKey())))).single()
        assertEquals(local.uuid, series.books.single().book.uuid)
        assertEquals(2.5, series.books.single().position)
        assertEquals(.3, series.progress) // Never choose furthest as the winner.
    }

    @Test fun preservesMultipleMembershipsAndFractionalAndUnnumberedOrder() {
        val first = testServerBook("first", title = "First").copy(series = listOf(membership(number = 1.0)))
        val fractional = testServerBook("fractional").copy(series = listOf(membership(number = 2.5), membership("Other", 4.0)))
        val last = testServerBook("last", title = "A title").copy(series = listOf(membership()))
        val series = buildSeriesBrowse(emptyList(), listOf(entry(last), entry(fractional, .5), entry(first, 1.0)), emptyList())
        val salt = series.single { normalisedSeriesName(it.name) == "the salt roads" }
        assertEquals(listOf(1.0, 2.5, null), salt.books.map { it.position })
        assertEquals(1, salt.finishedCount)
        assertEquals(1, salt.inProgressCount)
        assertEquals(.5, salt.progress)
        assertEquals(4.0, series.single { it.name == "Other" }.books.single().position)
    }

    @Test fun sourceQualifiedUnlinkedKeysDoNotCollide() {
        val first = testServerBook("same", serverId = "one").copy(series = listOf(membership()))
        val second = testServerBook("same", serverId = "two").copy(series = listOf(membership()))
        val books = buildSeriesBrowse(emptyList(), listOf(entry(first), entry(second)), emptyList()).single().books
        assertEquals(2, books.size)
        assertEquals(2, books.map { it.key }.toSet().size)
    }

    @Test fun rowsTakeFinishedAndStartedFromTheSharedRule() {
        fun book(id: String, n: Double) = testServerBook(id, title = id).copy(series = listOf(membership(number = n)))
        val opened = book("opened", 1.0)
        val read = book("read", 2.0)
        val marked = book("marked", 3.0)
        val unread = book("unread", 4.0)
        val never = book("never", 5.0)
        val marks = mapOf(
            marked.uuid to com.retro99.books.domain.BookFinishMark(true, 10),
            unread.uuid to com.retro99.books.domain.BookFinishMark(false, 20),
        )
        val salt = buildSeriesBrowse(emptyList(),
            listOf(entry(opened, 0.0), entry(read, .985), entry(marked, .1), entry(unread, 1.0), entry(never)),
            emptyList(), marks).single()
        assertEquals(
            listOf(BookReadingState.NotStarted, BookReadingState.Finished, BookReadingState.Finished,
                BookReadingState.Started, BookReadingState.NotStarted),
            salt.books.map { it.state },
        )
        assertEquals(2, salt.finishedCount)
        assertEquals(1, salt.inProgressCount)
        // A finished book fills its share of the series bar.
        assertEquals((0.0 + 1.0 + 1.0 + 1.0 + 0.0) / 5, salt.progress, 1e-9)
    }

    @Test fun aLinkedRowTakesTheMarkOfTheCopyWhoseProgressItShows() {
        val handFinished = testServerBook("a").copy(series = listOf(membership(number = 1.0)))
        val shown = testLibraryBook("b", lastOpenedAt = "2026-10-20T00:00:00Z").copy(series = listOf(membership(number = 1.0)))
        val marks = mapOf(handFinished.uuid to com.retro99.books.domain.BookFinishMark(true, 10))
        val row = buildSeriesBrowse(emptyList(), listOf(entry(handFinished, .2), entry(shown, .5)),
            listOf(BookLink("linked", setOf(handFinished.copyKey(), shown.copyKey()))), marks).single().books.single()
        assertEquals(shown.uuid, row.book.uuid)
        assertEquals(.5, row.progress)
        assertEquals(BookReadingState.Started, row.state)
    }

    @Test fun aRowReadPast98AfterAnUnreadMarkIsFinished() {
        val book = testServerBook("a").copy(series = listOf(membership(number = 1.0)))
        val progress = BookProgressInfoDomainModel(book.uuid, .99, null, false, false, false, positionAtMillis = 30)
        val marks = mapOf(book.uuid to com.retro99.books.domain.BookFinishMark(false, 20))
        val row = buildSeriesBrowse(emptyList(), listOf(BookWithProgressDomainModel(book, progress)), emptyList(), marks)
            .single().books.single()
        assertEquals(BookReadingState.Finished, row.state)
    }

    @Test fun theSeriesShowsTheStoryPercentWithTheLicenceLeftOut() {
        val magi = com.retro99.books.domain.BookLength(words = 5_115, backMatterWords = 2_908)
        val book = testServerBook("magi").copy(series = listOf(membership(number = 1.0)))
        val half = 0.5 * 2_207 / 5_115
        val progress = BookProgressInfoDomainModel(book.uuid, half, null, false, false, false, length = magi)
        val series = buildSeriesBrowse(emptyList(), listOf(BookWithProgressDomainModel(book, progress)), emptyList()).single()
        assertEquals(0.5, series.books.single().shownProgress!!, 1e-9)
        assertEquals(0.5, series.progress, 1e-9)
        assertEquals(half, series.books.single().progress) // raw for the finished rule
    }

    @Test fun aSeriesBookWithNoLengthShowsTheRawPercent() {
        val book = testServerBook("raw").copy(series = listOf(membership(number = 1.0)))
        val series = buildSeriesBrowse(emptyList(), listOf(entry(book, .43)), emptyList()).single()
        assertEquals(.43, series.books.single().shownProgress)
    }
}
