package com.retro99.hardcover

import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.api.getObject
import com.retro99.preferences.api.putObject
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.sync.domain.SyncRequest
import com.retro99.sync.domain.SyncResult
import com.retro99.sync.domain.SyncTriggerReason
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HardcoverServiceTest {
    private companion object {
        const val SHARED_BOOK = "85aac75a-0e59-472d-9ab5-2d7460d2be17"
    }

    private val prefs = InMemoryPreferences()
    private val store = HardcoverStore(prefs, OneProfile())
    private val api = FakeHardcover()
    private val reading = FakeReading()
    private var now = 1_000_000L
    private val service = HardcoverService(api, store, reading, TimeZone.UTC) { now }
    private val hobbit = HardcoverBookHit(7, 900, "The Hobbit", "J.R.R. Tolkien", 300, 1937, true)

    private suspend fun connected() {
        assertIs<HardcoverResult.Ok<*>>(service.connect("tok-1"))
        api.calls.clear()
    }

    private suspend fun linked(uuid: String = "b1", hit: HardcoverBookHit = hobbit) {
        connected()
        service.link(uuid, hit)
    }

    @Test
    fun aGoodTokenIsSavedWithTheAccountAndABadOneIsNot() = runTest {
        api.failures += HardcoverResult.Unauthorized
        assertEquals(HardcoverResult.Unauthorized, service.connect("bad"))
        assertFalse(store.local.first().connected)
        assertNull(store.token())

        assertIs<HardcoverResult.Ok<*>>(service.connect(" Bearer good "))
        val local = store.local.first()
        assertTrue(local.connected)
        assertEquals("reader", local.username)
        assertEquals("good", store.token())
        assertEquals(setOf("bad", "good"), api.tokensSeen)
    }

    @Test
    fun aTokenPastedWithSpacesAndNewlinesAroundItIsTrimmed() = runTest {
        assertIs<HardcoverResult.Ok<*>>(service.connect("\n  Bearer tok-9 \r\n"))
        assertEquals("tok-9", store.token())
        assertEquals(setOf("tok-9"), api.tokensSeen)
    }

    @Test
    fun aTokenWithANewlineInsideIsABadTokenAndNeverReadsAsOffline() = runTest {
        assertEquals(HardcoverResult.Unauthorized, service.connect("tok-1\ntok-2"))
        assertEquals(HardcoverResult.Unauthorized, service.connect("tok-1 tok-2"))
        assertTrue(api.calls.isEmpty(), api.calls.toString())
        assertFalse(store.local.first().connected)
    }

    @Test
    fun aTokenThatCannotBeSealedIsAnErrorStateNotAnExceptionAndTheNextTryWorks() = runTest {
        var broken = true
        val failing = HardcoverStore(prefs, OneProfile(), seal = { if (broken) error("no WebCrypto key") else it })
        val fresh = HardcoverService(api, failing, reading, TimeZone.UTC) { now }

        assertEquals(HardcoverResult.Unexpected, fresh.connect("tok-1"))
        assertFalse(failing.local.first().connected)
        assertNull(failing.token())

        broken = false
        assertIs<HardcoverResult.Ok<*>>(fresh.connect("tok-1")) // the lock was released
        assertEquals("tok-1", failing.token())
    }

    @Test
    fun anEmptyTokenAsksNothingOfHardcover() = runTest {
        assertEquals(HardcoverResult.Unauthorized, service.connect("   "))
        assertTrue(api.calls.isEmpty())
    }

    @Test
    fun theTokenLivesOnlyInTheProfilesSecureKeyNeverInALink() = runTest {
        linked()
        val holders = prefs.keyNames().filter { name -> prefs.getStringOrNull(PreferencesKey.Named(name))?.contains("tok-1") == true }
        assertEquals(listOf("user_p1_HardcoverToken"), holders)
        assertFalse("tok-1" in store.local.first().toString())
    }

    @Test
    fun disconnectForgetsTheTokenButKeepsTheMatchesAndRatings() = runTest {
        linked()
        service.rate("b1", 4.5)
        service.disconnect()
        assertNull(store.token())
        assertFalse(store.local.first().connected)
        assertEquals(4.5, store.link("b1")!!.rating)
    }

    @Test
    fun disconnectingForgetsWhenSomethingWasLastSent() = runTest {
        linked()
        reading.books["b1"] = HardcoverReading(0.5, false)
        service.pass()
        assertEquals(now, store.local.first().lastSentAtMillis)
        service.disconnect()
        connected()
        assertNull(store.local.first().lastSentAtMillis)
    }

    @Test
    fun aNewBookIsAddedAsWantToReadAndAnUnchangedBookCostsNoRequestAtAll() = runTest {
        linked()
        reading.books["b1"] = HardcoverReading(null, false)
        assertEquals(HardcoverPass.Sent(1, 0), service.pass())
        assertEquals(listOf("entry 7", "insert 7 status=1 edition=900"), api.calls)
        api.calls.clear()
        assertEquals(HardcoverPass.Idle, service.pass())
        assertTrue(api.calls.isEmpty())
    }

    @Test
    fun readingMovesTheBookToCurrentlyReadingAndLogsThePage() = runTest {
        linked()
        reading.books["b1"] = HardcoverReading(0.5, false)
        service.pass()
        assertEquals(listOf("entry 7", "insert 7 status=2 edition=900", "progress 101=150"), api.calls)
        assertEquals(150, api.entries.getValue(7).readPages)
        api.calls.clear()

        reading.books["b1"] = HardcoverReading(0.502, false) // one page: not worth a request
        assertEquals(HardcoverPass.Idle, service.pass())
        assertTrue(api.calls.isEmpty())
        reading.books["b1"] = HardcoverReading(0.6, false)
        service.pass()
        assertEquals(listOf("entry 7", "progress 101=180"), api.calls)
    }

    @Test
    fun finishingSetsReadAndNeverWritesProgressItself() = runTest {
        linked()
        reading.books["b1"] = HardcoverReading(0.9, false)
        service.pass()
        api.calls.clear()
        reading.books["b1"] = HardcoverReading(1.0, true)
        service.pass()
        assertEquals(listOf("entry 7", "status 100=3", "finished 101 on 1970-01-01"), api.calls)
        assertEquals(3, api.entries.getValue(7).statusId)
    }

    @Test
    fun aBookFinishedOfflineEarlierIsClosedOnTheDayItWasFinishedNotTheSyncDay() = runTest {
        linked()
        now = 86_400_000L * 9 + 5_000 // 1970-01-10 UTC: the day the pass runs
        reading.books["b1"] = HardcoverReading(1.0, true, finishedAtMillis = 86_400_000L + 1_000) // finished 1970-01-02
        service.pass()
        assertEquals(mapOf(101L to "1970-01-02"), api.finished)
    }

    @Test
    fun theFinishDayIsTheHandMarksTimeElseThePositionsAndUnknownWhenNeitherIsKnown() {
        val mark = com.retro99.books.domain.BookFinishMark(true, 500L)
        assertEquals(500L, DefaultHardcoverReadingSource.finishedAtMillis(mark, 900L))
        assertEquals(900L, DefaultHardcoverReadingSource.finishedAtMillis(null, 900L))
        assertEquals(900L, DefaultHardcoverReadingSource.finishedAtMillis(com.retro99.books.domain.BookFinishMark(false, 500L), 900L))
        assertEquals(900L, DefaultHardcoverReadingSource.finishedAtMillis(com.retro99.books.domain.BookFinishMark(true, 0L), 900L))
        assertNull(DefaultHardcoverReadingSource.finishedAtMillis(null, null))
    }

    @Test
    fun aFinishedBookGetsItsReadClosedOnTodaysDateOnceAndAReadingBookDoesNot() = runTest {
        linked()
        reading.books["b1"] = HardcoverReading(0.4, false)
        service.pass()
        assertTrue(api.finished.isEmpty())

        now = 86_400_000L * 3 + 5_000 // 1970-01-04 UTC
        reading.books["b1"] = HardcoverReading(1.0, true)
        service.pass()
        assertEquals(mapOf(101L to "1970-01-04"), api.finished)
        api.calls.clear()
        assertEquals(HardcoverPass.Idle, service.pass())

        // A book that is Read on Hardcover already, with no open read, needs no finish date.
        api.entries[9] = HardcoverEntry(77, 3, null, null, null, 300)
        service.link("b2", hobbit.copy(bookId = 9, title = "Other"))
        reading.books["b2"] = HardcoverReading(1.0, true)
        service.pass()
        assertEquals(setOf(101L), api.finished.keys)

        // A finish that fails is a pass failure, and nothing is marked sent.
        reading.books["b3"] = HardcoverReading(1.0, true)
        service.link("b3", hobbit.copy(bookId = 10, title = "Third"))
        api.failOnce["finished"] = HardcoverResult.Offline
        assertEquals(HardcoverPass.Trouble(HardcoverProblem.Offline, 1), service.pass())
        assertNull(store.push("b3").status)
    }

    @Test
    fun aRatingIsSentOnceAndOnlyForAFinishedBook() = runTest {
        linked()
        reading.books["b1"] = HardcoverReading(0.4, false)
        service.pass()
        service.rate("b1", 4.5)
        api.calls.clear()
        assertEquals(HardcoverPass.Idle, service.pass()) // not finished: the rating waits
        reading.books["b1"] = HardcoverReading(1.0, true)
        service.pass()
        assertEquals(listOf("entry 7", "status 100=3", "finished 101 on 1970-01-01", "rating 100=4.5"), api.calls)
        api.calls.clear()
        assertEquals(HardcoverPass.Idle, service.pass())

        service.rate("b1", 3.0)
        service.pass()
        assertEquals(listOf("entry 7", "rating 100=3.0"), api.calls)
        api.calls.clear()
        service.rate("b1", null)
        service.pass()
        assertEquals(listOf("entry 7", "rating 100=null"), api.calls)
    }

    @Test
    fun anExistingHardcoverEntryIsUsedNotDuplicatedAndStatusNeverGoesBack() = runTest {
        linked()
        api.entries[7] = HardcoverEntry(55, 3, 4.0, null, null, 300) // already Read on Hardcover
        reading.books["b1"] = HardcoverReading(0.3, false) // Parrot: started again
        service.pass()
        assertEquals(listOf("entry 7"), api.calls)
        assertEquals(3, api.entries.getValue(7).statusId)
    }

    @Test
    fun aPausedBookReadAgainGoesBackToReading() = runTest {
        linked()
        api.entries[7] = HardcoverEntry(55, 4, null, null, null, 300)
        reading.books["b1"] = HardcoverReading(0.2, false)
        service.pass()
        assertEquals("status 55=2", api.calls[1])
    }

    @Test
    fun whenTheEditionHasNoPagesTheStatusGoesButNoProgress() = runTest {
        linked(hit = hobbit.copy(pages = null))
        api.editionPages = null
        reading.books["b1"] = HardcoverReading(0.5, false)
        service.pass()
        assertEquals(listOf("entry 7", "insert 7 status=2 edition=900"), api.calls)
    }

    @Test
    fun oneFinishedRatedBookCostsFourRequestsAtMost() = runTest {
        linked()
        service.rate("b1", 5.0)
        reading.books["b1"] = HardcoverReading(1.0, true)
        service.pass()
        assertEquals(4, api.calls.size) // entry, insert as Read, finish date, rating
        assertEquals(5.0, api.entries.getValue(7).rating)
    }

    @Test
    fun aPassSendsForThreeBooksAndTheRestWaitForTheNextPass() = runTest {
        connected()
        (1..5).forEach { n ->
            service.link("b$n", hobbit.copy(bookId = n.toLong()))
            reading.books["b$n"] = HardcoverReading(0.5, false)
        }
        assertEquals(HardcoverPass.Sent(3, 2), service.pass())
        assertEquals(HardcoverPass.Sent(2, 0), service.pass())
        assertEquals(HardcoverPass.Idle, service.pass())
    }

    @Test
    fun aBookWithNoMatchOrNoReadingSendsNothing() = runTest {
        connected()
        reading.books["unmatched"] = HardcoverReading(0.5, false)
        service.link("never-opened", hobbit)
        assertEquals(HardcoverPass.Idle, service.pass())
        assertTrue(api.calls.isEmpty())
    }

    @Test
    fun offAndDisconnectedAndExpiredSendNothing() = runTest {
        linked()
        reading.books["b1"] = HardcoverReading(0.5, false)
        service.setEnabled(false)
        assertEquals(HardcoverPass.Idle, service.pass())
        service.setEnabled(true)
        service.disconnect()
        assertEquals(HardcoverPass.Idle, service.pass())
        assertTrue(api.calls.isEmpty())
    }

    @Test
    fun aTurnedDownTokenStopsEverythingUntilANewOneIsPasted() = runTest {
        linked()
        reading.books["b1"] = HardcoverReading(0.5, false)
        api.failures += HardcoverResult.Unauthorized
        assertEquals(HardcoverPass.Trouble(HardcoverProblem.Expired, 1), service.pass())
        assertTrue(store.local.first().expired)
        api.calls.clear()
        assertEquals(HardcoverPass.Idle, service.pass())
        assertTrue(api.calls.isEmpty())

        assertIs<HardcoverResult.Ok<*>>(service.connect("tok-2"))
        assertFalse(store.local.first().expired)
        assertEquals(HardcoverPass.Sent(1, 0), service.pass())
    }

    @Test
    fun aFailureBacksOffAndNothingIsMarkedSent() = runTest {
        linked()
        reading.books["b1"] = HardcoverReading(0.5, false)
        api.failures += HardcoverResult.Offline
        assertEquals(HardcoverPass.Trouble(HardcoverProblem.Offline, 1), service.pass())
        api.calls.clear()
        now += 30_000 // inside the first minute
        assertEquals(HardcoverPass.Trouble(HardcoverProblem.Offline, 1), service.pass())
        assertTrue(api.calls.isEmpty(), "no request while backing off")
        now += 40_000
        assertEquals(HardcoverPass.Sent(1, 0), service.pass())
        assertNull(service.problem.value)
    }

    @Test
    fun theBackoffGrowsWithRepeatedFailures() = runTest {
        linked()
        reading.books["b1"] = HardcoverReading(0.5, false)
        repeat(2) {
            api.failures += HardcoverResult.Unavailable
            service.pass()
            now += 61_000L * (it + 1) * 2
        }
        api.failures += HardcoverResult.Unavailable
        service.pass() // third failure: wait 240 s
        api.calls.clear()
        now += 100_000
        service.pass()
        assertTrue(api.calls.isEmpty())
        now += 150_000
        service.pass()
        assertTrue(api.calls.isNotEmpty())
    }

    @Test
    fun aRateLimitIsWaitedOutAsAsked() = runTest {
        linked()
        reading.books["b1"] = HardcoverReading(0.5, false)
        api.failures += HardcoverResult.RetryAfter(300)
        assertEquals(HardcoverPass.Trouble(HardcoverProblem.RateLimited, 1), service.pass())
        api.calls.clear()
        now += 299_000
        service.pass()
        assertTrue(api.calls.isEmpty())
        now += 2_000
        assertEquals(HardcoverPass.Sent(1, 0), service.pass())
    }

    @Test
    fun aTokenWithoutWritePermissionSaysSoAndKeepsTheBookDue() = runTest {
        linked()
        reading.books["b1"] = HardcoverReading(0.5, false)
        api.failures += HardcoverResult.MissingScope("write:library")
        assertEquals(HardcoverPass.Trouble(HardcoverProblem.MissingPermission, 1), service.pass())
        assertNull(store.push("b1").status)
        assertEquals(HardcoverProblem.MissingPermission, service.problem.value)
    }

    @Test
    fun aHalfDoneBookIsRepeatedSafelyWithoutDuplicates() = runTest {
        linked()
        reading.books["b1"] = HardcoverReading(0.5, false)
        service.pass()
        reading.books["b1"] = HardcoverReading(0.9, false)
        api.failOnce["progress"] = HardcoverResult.Offline
        api.calls.clear()
        assertEquals(HardcoverPass.Trouble(HardcoverProblem.Offline, 1), service.pass())
        assertEquals(150, store.push("b1").page, "the failed page is not recorded as sent")
        now += 61_000
        api.calls.clear()
        assertEquals(HardcoverPass.Sent(1, 0), service.pass())
        assertEquals(listOf("entry 7", "progress 101=270"), api.calls)
        assertEquals(1, api.entries.size)
    }

    @Test
    fun aDifferentMatchStartsFreshAndKeepsTheRatingOnlyForTheSameBook() = runTest {
        linked()
        reading.books["b1"] = HardcoverReading(0.5, false)
        service.pass()
        service.rate("b1", 4.0)
        service.link("b1", hobbit) // same book again: the rating stays
        assertEquals(4.0, store.link("b1")!!.rating)
        service.link("b1", hobbit.copy(bookId = 8, title = "Other"))
        assertNull(store.link("b1")!!.rating)
        api.calls.clear()
        service.pass()
        assertEquals("entry 8", api.calls.first())
    }

    @Test
    fun unlinkingForgetsTheMatchAndWhatWasSent() = runTest {
        linked()
        reading.books["b1"] = HardcoverReading(0.5, false)
        service.pass()
        service.unlink("b1")
        assertNull(store.link("b1"))
        assertEquals(HardcoverPush(), store.push("b1"))
        assertEquals(emptyList(), store.linkedBooks())
        api.calls.clear()
        assertEquals(HardcoverPass.Idle, service.pass())
    }

    @Test
    fun anotherAccountForgetsWhatWasSentForTheOldOne() = runTest {
        linked()
        reading.books["b1"] = HardcoverReading(1.0, true)
        service.pass()
        assertEquals(3, store.push("b1").status)
        api.account = HardcoverAccount(43, "someone-else")
        service.connect("tok-other")
        assertNull(store.push("b1").status)
        api.calls.clear()
        service.pass()
        assertEquals("entry 7", api.calls.first())
    }

    @Test
    fun switchingHardcoverAccountsDoesNotReuseUnownedLegacyProgress() = runTest {
        connected()
        prefs.putString(PreferencesKey.HardcoverLink("b1"), """{"bookId":7,"rating":4.5}""")
        val legacyKey = PreferencesKey.HardcoverPush("b1")
        val oldHistory = HardcoverPush(userBookId = 55, status = Hardcover.STATUS_READ, rating = 4.5, bookId = 7)
        prefs.putObject(legacyKey, oldHistory)

        val otherProfileKey = PreferencesKey.HardcoverPush("b2")
        val otherProfileOwner = HardcoverPush.RatingOwner("p2", 72)
        val otherProfile = HardcoverPush(
            userBookId = 66,
            status = Hardcover.STATUS_READ,
            rating = 3.0,
            bookId = 8,
            ratingOwner = otherProfileOwner,
            ratingEdit = HardcoverPush.RatingEdit("other-profile-edit", null, otherProfileOwner),
        )
        prefs.putObject(otherProfileKey, otherProfile)
        reading.books["b1"] = HardcoverReading(1.0, true)
        assertEquals(HardcoverPass.Idle, service.pass(), "the unchanged account already sent this status")

        api.account = HardcoverAccount(43, "replacement")
        api.entries[7] = HardcoverEntry(88, Hardcover.STATUS_WANT_TO_READ, 2.0, null, null, 300)
        assertIs<HardcoverResult.Ok<*>>(service.connect("tok-replacement"))
        api.calls.clear()

        assertEquals(HardcoverPass.Sent(1, 0), service.pass(),
            "old local history must not suppress the new account's first status update")
        assertEquals(listOf("entry 7", "status 88=3"), api.calls)
        assertEquals(Hardcover.STATUS_READ, api.entries.getValue(7).statusId)
        assertEquals(2.0, api.entries.getValue(7).rating)
        assertTrue(api.ratingTokens.isEmpty(), "old history does not authorize a rating")
        assertEquals(oldHistory, prefs.getObject<HardcoverPush>(legacyKey), "unknown history remains available to unswitched profiles")
        assertEquals(otherProfile, prefs.getObject<HardcoverPush>(otherProfileKey), "the other profile keeps its sent and pending state")
    }

    @Test
    fun suggestionsPutTheSameIsbnFirstThenTheTitleSearchWithoutRepeats() = runTest {
        connected()
        api.isbnHits = listOf(hobbit)
        api.searchHits = listOf(hobbit.copy(editionId = null, byIsbn = false), hobbit.copy(bookId = 9, title = "The Hobbit (illustrated)", byIsbn = false))
        val result = (service.suggestions("The Hobbit", "J.R.R. Tolkien", "978-0-547-92822-7") as HardcoverResult.Ok).value
        assertEquals(listOf(7L, 9L), result.map { it.bookId })
        assertTrue(result.first().byIsbn)
        assertEquals(listOf("isbn 9780547928227", "search The Hobbit J.R.R. Tolkien"), api.calls)
    }

    @Test
    fun suggestionsWithoutAValidIsbnSearchByTitleOnlyAndFailuresAreShown() = runTest {
        connected()
        api.searchHits = listOf(hobbit.copy(byIsbn = false))
        service.suggestions("The Hobbit", null, "not an isbn")
        assertEquals(listOf("search The Hobbit"), api.calls)
        api.failures += HardcoverResult.Offline
        assertEquals(HardcoverResult.Offline, service.suggestions("x", null, null))
        // an ISBN answer survives a failed title search
        api.isbnHits = listOf(hobbit)
        api.searchFailure = HardcoverResult.Unavailable
        assertEquals(listOf(7L), (service.suggestions("x", null, "9780547928227") as HardcoverResult.Ok).value.map { it.bookId })
    }

    @Test
    fun suggestionsNeedAToken() = runTest {
        assertEquals(HardcoverResult.Unauthorized, service.suggestions("x", null, null))
    }

    @Test
    fun aRatingForABookWithoutAMatchIsIgnored() = runTest {
        service.rate("nobody", 5.0)
        assertNull(store.link("nobody"))
    }

    @Test
    fun theSyncDestinationNeverRunsWhileReadingAndMapsThePass() = runTest {
        linked()
        reading.books["b1"] = HardcoverReading(0.5, false)
        val destination = HardcoverSyncDestination(service)
        val issues = mutableListOf<String?>()
        destination.onIssue { issues += it }
        assertNull(destination.execute(SyncRequest(SyncTriggerReason.ROUTINE_PROGRESS)) { _, _, _ -> })
        assertNull(destination.execute(SyncRequest(SyncTriggerReason.LOCAL_CHANGE)) { _, _, _ -> })
        assertTrue(api.calls.isEmpty())

        api.failures += HardcoverResult.Offline
        assertIs<SyncResult.Offline>(destination.execute(SyncRequest(SyncTriggerReason.LIFECYCLE)) { _, _, _ -> })
        assertEquals("hardcover:Offline", issues.last())
        now += 61_000
        assertIs<SyncResult.Completed>(destination.execute(SyncRequest(SyncTriggerReason.LIFECYCLE)) { _, _, _ -> })
        assertNull(issues.last())
        assertNull(destination.execute(SyncRequest(SyncTriggerReason.LIFECYCLE)) { _, _, _ -> })
        assertEquals("hardcover", destination.id)
        assertTrue(destination.isolatesFailures)
    }

    @Test
    fun aSyncIssueIsACodeThatReadsBackAsTheProblemAndNeverEnglishText() {
        HardcoverProblem.entries.forEach { problem ->
            assertEquals("hardcover:${problem.name}", problem.issueCode())
            assertEquals(problem, HardcoverProblem.ofIssue(problem.issueCode()))
        }
        assertNull(HardcoverProblem.ofIssue(null))
        assertNull(HardcoverProblem.ofIssue("Hardcover: not reachable, will try again")) // what an older build kept
        assertNull(HardcoverProblem.ofIssue("hardcover:NoSuchProblem"))
    }

    @Test
    fun theStoredSyncIssueIsACodeAndFollowsEveryChangeOfTheProblem() = runTest {
        linked()
        reading.books["b1"] = HardcoverReading(0.5, false)
        val destination = HardcoverSyncDestination(service)
        val issues = mutableListOf<String?>()
        destination.onIssue { issues += it }
        val request = SyncRequest(SyncTriggerReason.LIFECYCLE)

        api.failures += HardcoverResult.Offline
        assertIs<SyncResult.Offline>(destination.execute(request) { _, _, _ -> })
        assertEquals("hardcover:Offline", issues.last())

        now += 61_000
        api.failures += HardcoverResult.Unauthorized
        val failed = assertIs<SyncResult.Failed>(destination.execute(request) { _, _, _ -> })
        assertEquals("hardcover:Expired", failed.message)
        assertEquals("hardcover:Expired", issues.last())

        // A new token, and a disconnect, each take the old trouble away at once: no stale issue is shown against a good token.
        assertIs<HardcoverResult.Ok<*>>(service.connect("tok-2"))
        assertNull(issues.last())
        now += 61_000
        api.failures += HardcoverResult.Unavailable
        destination.execute(request) { _, _, _ -> }
        assertEquals("hardcover:Unavailable", issues.last())
        service.disconnect()
        assertNull(issues.last())
    }

    @Test
    fun aRatingTheReaderGaveOnHardcoverIsNotWipedWhenParrotHoldsNone() = runTest {
        linked()
        api.entries[7] = HardcoverEntry(55, 2, 4.0, 56, 10, 300) // rated 4 on the Hardcover site, Parrot has no rating
        reading.books["b1"] = HardcoverReading(1.0, true)
        service.pass()
        assertEquals(4.0, api.entries.getValue(7).rating)
        assertTrue(api.calls.none { it.startsWith("rating") }, api.calls.toString())
        assertEquals(HardcoverPass.Idle, service.pass())
    }

    @Test
    fun aRatingParrotSentIsStillRemovedWhenTheReaderClearsIt() = runTest {
        linked()
        service.rate("b1", 4.0)
        reading.books["b1"] = HardcoverReading(1.0, true)
        service.pass()
        service.rate("b1", null)
        api.calls.clear()
        service.pass()
        assertTrue("rating 100=null" in api.calls, api.calls.toString())
        assertNull(api.entries.getValue(7).rating)
    }

    @Test
    fun aSyncedRatingDoesNotAuthorizeChangingAnExistingHardcoverRating() = runTest {
        connected()
        prefs.putString(PreferencesKey.HardcoverLink("b1"), """{"bookId":7,"rating":4.5}""")
        api.entries[7] = HardcoverEntry(55, Hardcover.STATUS_READ, 2.0, null, null, 300)
        reading.books["b1"] = HardcoverReading(1.0, true)

        assertEquals(HardcoverPass.Sent(1, 0), service.pass())

        assertEquals(listOf("entry 7"), api.calls)
        assertEquals(2.0, api.entries.getValue(7).rating)
        assertEquals(4.5, store.link("b1")?.rating)
        assertEquals(HardcoverPass.Idle, service.pass())
    }

    @Test
    fun explicitlyPickingTheSameRatingAfterARemoteEditStillSendsAfterRestart() = runTest {
        linked()
        service.rate("b1", 4.5)
        reading.books["b1"] = HardcoverReading(1.0, true)
        service.pass()
        api.entries[7] = api.entries.getValue(7).copy(rating = 2.0)
        api.calls.clear()

        service.rate("b1", 4.5)
        val reopened = HardcoverService(api, HardcoverStore(prefs, OneProfile()), reading, TimeZone.UTC) { now }

        assertEquals(HardcoverPass.Sent(1, 0), reopened.pass())
        assertEquals(listOf("entry 7", "rating 100=4.5"), api.calls)
        assertEquals(4.5, api.entries.getValue(7).rating)
        assertEquals(HardcoverPass.Idle, reopened.pass())
    }

    @Test
    fun explicitlyClearingAnImportedRatingDoesNotRequireASentRecord() = runTest {
        connected()
        prefs.putString(PreferencesKey.HardcoverLink("b1"), """{"bookId":7,"rating":4.5}""")
        api.entries[7] = HardcoverEntry(55, Hardcover.STATUS_READ, 2.0, null, null, 300)
        reading.books["b1"] = HardcoverReading(1.0, true)

        service.rate("b1", null)
        assertEquals(HardcoverPass.Sent(1, 0), service.pass())

        assertEquals(listOf("entry 7", "rating 55=null"), api.calls)
        assertNull(api.entries.getValue(7).rating)
        assertEquals(HardcoverPass.Idle, service.pass())
    }

    @Test
    fun anUnsentRatingEditDoesNotCrossHardcoverAccounts() = runTest {
        linked()
        service.rate("b1", 4.5)
        reading.books["b1"] = HardcoverReading(1.0, true)
        api.account = HardcoverAccount(43, "other reader")
        assertIs<HardcoverResult.Ok<*>>(service.connect("tok-other"))
        api.entries[7] = HardcoverEntry(55, Hardcover.STATUS_READ, 2.0, null, null, 300)
        api.calls.clear()

        service.pass()
        assertEquals(listOf("entry 7"), api.calls)
        assertEquals(2.0, api.entries.getValue(7).rating)

        service.rate("b1", 4.5)
        assertEquals(HardcoverPass.Sent(1, 0), service.pass())
        assertEquals("rating 55=4.5", api.calls.last())
    }

    @Test
    fun sealingAnotherProfilesTokenCannotChangeTheRatingAccountOfTheActiveProfile() = runTest {
        val active = MutableStateFlow(UserProfile("p1", "First", createdAt = 0))
        val users = object : UserRegistry by OneProfile() {
            override fun observeActiveProfile() = active
            override fun getActiveProfileId() = active.value.id
            override fun getActiveProfileIdOrDefault() = active.value.id
        }
        val started = CompletableDeferred<Unit>()
        val finishSeal = CompletableDeferred<Unit>()
        val shared = HardcoverStore(prefs, users, seal = { token ->
            if (token == "tok-c") {
                started.complete(Unit)
                finishSeal.await()
            }
            token
        })
        val service = HardcoverService(api, shared, reading, TimeZone.UTC) { now }
        assertIs<HardcoverResult.Ok<*>>(service.connect("tok-a"))
        service.link("b1", hobbit)
        reading.books["b1"] = HardcoverReading(1.0, true)
        api.entries[7] = HardcoverEntry(55, Hardcover.STATUS_READ, 2.0, null, null, 300)

        active.value = UserProfile("p2", "Second", createdAt = 0)
        api.account = HardcoverAccount(43, "first account on second profile")
        assertIs<HardcoverResult.Ok<*>>(service.connect("tok-b"))
        api.account = HardcoverAccount(44, "new account on second profile")
        val replacing = async { service.connect("tok-c") }
        try {
            started.await()
            active.value = UserProfile("p1", "First", createdAt = 0)
            service.rate("b1", 4.5)
        } finally {
            finishSeal.complete(Unit)
        }
        assertIs<HardcoverResult.Ok<*>>(replacing.await())
        assertEquals("tok-a", shared.token())
        api.calls.clear()

        assertEquals(HardcoverPass.Sent(1, 0), service.pass())
        assertEquals(listOf("entry 7", "rating 55=4.5"), api.calls)
        assertEquals(listOf("tok-a"), api.ratingTokens)
        assertEquals("reader", shared.local.first().username)

        active.value = UserProfile("p2", "Second", createdAt = 0)
        assertEquals("tok-c", shared.token())
        assertEquals("new account on second profile", shared.local.first().username)
    }

    @Test
    fun anExplicitRatingStillWorksWithTheLegacyStoredToken() = runTest {
        prefs.putString(PreferencesKey.UserScoped("p1", "HardcoverToken"), "tok-legacy")
        prefs.putString(PreferencesKey.UserScoped("p1", "Hardcover"), """{"accountId":42,"username":"reader"}""")
        service.link("b1", hobbit)
        service.rate("b1", 4.5)
        reading.books["b1"] = HardcoverReading(1.0, true)
        api.entries[7] = HardcoverEntry(55, Hardcover.STATUS_READ, 2.0, null, null, 300)

        assertEquals(HardcoverPass.Sent(1, 0), service.pass())

        assertEquals(listOf("entry 7", "rating 55=4.5"), api.calls)
        assertEquals(listOf("tok-legacy"), api.ratingTokens)
    }

    @Test
    fun anOlderRatingResponseCannotAcknowledgeAnInFlightSameValueRepick() = runTest {
        linked()
        reading.books["b1"] = HardcoverReading(1.0, true)
        api.entries[7] = HardcoverEntry(55, Hardcover.STATUS_READ, 2.0, null, null, 300)
        service.rate("b1", 4.5)
        val response = CompletableDeferred<Unit>()
        api.ratingResponseGate = response
        val first = async { service.pass() }
        try {
            runCurrent()
            assertEquals(4.5, api.entries.getValue(7).rating)
            api.entries[7] = api.entries.getValue(7).copy(rating = 2.0)
            service.rate("b1", 4.5)
        } finally {
            response.complete(Unit)
        }
        assertEquals(HardcoverPass.Sent(1, 0), first.await())
        api.calls.clear()

        assertEquals(HardcoverPass.Sent(1, 0), service.pass())
        assertEquals(listOf("entry 7", "rating 55=4.5"), api.calls)
        assertEquals(4.5, api.entries.getValue(7).rating)
    }

    @Test
    fun unlinkingAndRelinkingRetiresTheRatingCapturedBeforeTheEntryLookup() = runTest {
        linked()
        reading.books["b1"] = HardcoverReading(1.0, true)
        api.entries[7] = HardcoverEntry(55, Hardcover.STATUS_READ, 2.0, null, null, 300)
        service.rate("b1", 4.5)
        val entry = CompletableDeferred<Unit>()
        api.gate = entry
        val running = async { service.pass() }
        try {
            runCurrent()
            assertTrue(running.isActive)
            service.unlink("b1")
            service.link("b1", hobbit)
        } finally {
            entry.complete(Unit)
        }
        running.await()

        assertEquals(listOf("entry 7"), api.calls)
        assertEquals(2.0, api.entries.getValue(7).rating)
        assertNull(store.link("b1")?.rating)
    }

    @Test
    fun aNewerClearRetiresTheRatingCapturedBeforeTheEntryLookup() = runTest {
        linked()
        reading.books["b1"] = HardcoverReading(1.0, true)
        api.entries[7] = HardcoverEntry(55, Hardcover.STATUS_READ, 2.0, null, null, 300)
        service.rate("b1", 4.5)
        val entry = CompletableDeferred<Unit>()
        api.gate = entry
        val running = async { service.pass() }
        try {
            runCurrent()
            assertTrue(running.isActive)
            service.rate("b1", null)
        } finally {
            entry.complete(Unit)
        }
        running.await()
        assertEquals(listOf("entry 7"), api.calls)
        assertEquals(2.0, api.entries.getValue(7).rating)
        api.calls.clear()

        assertEquals(HardcoverPass.Sent(1, 0), service.pass())
        assertEquals(listOf("entry 7", "rating 55=null"), api.calls)
        assertNull(api.entries.getValue(7).rating)
    }

    @Test
    fun anOlderConnectLookupCannotOverwriteTheNewerConnectionInTheSameProfile() = runTest {
        val lookupStarted = CompletableDeferred<Unit>()
        val finishOlderLookup = CompletableDeferred<Unit>()
        val gatedApi = object : HardcoverApi by api {
            override suspend fun me(token: String): HardcoverResult<HardcoverAccount> {
                if (token == "tok-before") {
                    lookupStarted.complete(Unit)
                    finishOlderLookup.await()
                    return HardcoverResult.Ok(HardcoverAccount(42, "older"))
                }
                return HardcoverResult.Ok(HardcoverAccount(43, "newer"))
            }
        }
        val service = HardcoverService(gatedApi, store, reading, TimeZone.UTC) { now }
        val older = async { service.connect("tok-before") }
        try {
            lookupStarted.await()
            assertIs<HardcoverResult.Ok<*>>(service.connect("tok-after"))
        } finally {
            finishOlderLookup.complete(Unit)
        }
        older.join()

        assertEquals("tok-after", store.token())
        assertEquals("newer", store.local.first().username)
    }

    @Test
    fun anOlderConnectCannotPublishWhileTheNewerTokenIsBeingSealed() = runTest {
        val olderSealStarted = CompletableDeferred<Unit>()
        val newerSealStarted = CompletableDeferred<Unit>()
        val newerLookupReached = CompletableDeferred<Unit>()
        val finishOlderSeal = CompletableDeferred<Unit>()
        val finishNewerSeal = CompletableDeferred<Unit>()
        val localStore = HardcoverStore(prefs, OneProfile(), seal = { token ->
            if (token == "tok-before") {
                olderSealStarted.complete(Unit)
                finishOlderSeal.await()
            } else {
                newerSealStarted.complete(Unit)
                finishNewerSeal.await()
            }
            token
        })
        val gatedApi = object : HardcoverApi by api {
            override suspend fun me(token: String): HardcoverResult<HardcoverAccount> {
                if (token == "tok-before") return HardcoverResult.Ok(HardcoverAccount(42, "older"))
                newerLookupReached.complete(Unit)
                return HardcoverResult.Ok(HardcoverAccount(43, "newer"))
            }
        }
        val service = HardcoverService(gatedApi, localStore, reading, TimeZone.UTC) { now }
        val older = async { service.connect("tok-before") }
        olderSealStarted.await()
        val newer = async { service.connect("tok-after") }
        try {
            newerLookupReached.await()
            finishOlderSeal.complete(Unit)
            older.join()
            newerSealStarted.await()
            assertNull(localStore.token(), "the superseded token must never be published")
        } finally {
            finishOlderSeal.complete(Unit)
            finishNewerSeal.complete(Unit)
        }
        assertIs<HardcoverResult.Ok<*>>(newer.await())
        assertEquals("tok-after", localStore.token())
    }

    @Test
    fun connectSerializesTokenSealingAcrossProfiles() = runTest {
        val active = MutableStateFlow(UserProfile("p1", "First", createdAt = 0))
        val users = object : UserRegistry by OneProfile() {
            override fun observeActiveProfile() = active
            override fun getActiveProfileId() = active.value.id
            override fun getActiveProfileIdOrDefault() = active.value.id
        }
        val firstSealStarted = CompletableDeferred<Unit>()
        val finishFirstSeal = CompletableDeferred<Unit>()
        val secondLookupReached = CompletableDeferred<Unit>()
        val secondSealStarted = CompletableDeferred<Unit>()
        val localStore = HardcoverStore(prefs, users, seal = { token ->
            if (token == "tok-first") {
                firstSealStarted.complete(Unit)
                finishFirstSeal.await()
            } else {
                secondSealStarted.complete(Unit)
            }
            token
        })
        val gatedApi = object : HardcoverApi by api {
            override suspend fun me(token: String): HardcoverResult<HardcoverAccount> {
                if (token == "tok-first") return HardcoverResult.Ok(HardcoverAccount(42, "first"))
                secondLookupReached.complete(Unit)
                return HardcoverResult.Ok(HardcoverAccount(43, "second"))
            }
        }
        val service = HardcoverService(gatedApi, localStore, reading, TimeZone.UTC) { now }
        val first = async { service.connect("tok-first") }
        firstSealStarted.await()
        active.value = UserProfile("p2", "Second", createdAt = 0)
        val second = async { service.connect("tok-second") }
        try {
            secondLookupReached.await()
            runCurrent()
            assertFalse(secondSealStarted.isCompleted, "parallel Web token seals can create competing browser keys")
        } finally {
            finishFirstSeal.complete(Unit)
        }
        assertIs<HardcoverResult.Ok<*>>(first.await())
        assertIs<HardcoverResult.Ok<*>>(second.await())
        assertTrue(secondSealStarted.isCompleted)
        assertEquals("tok-second", localStore.token())
        active.value = UserProfile("p1", "First", createdAt = 0)
        assertEquals("tok-first", localStore.token())
    }

    @Test
    fun anAttemptFromAnotherProfileDoesNotReplaceAnOlderPendingConnection() = runTest {
        val active = MutableStateFlow(UserProfile("p1", "First", createdAt = 0))
        val users = object : UserRegistry by OneProfile() {
            override fun observeActiveProfile() = active
            override fun getActiveProfileId() = active.value.id
            override fun getActiveProfileIdOrDefault() = active.value.id
        }
        val firstLookupStarted = CompletableDeferred<Unit>()
        val finishFirstLookup = CompletableDeferred<Unit>()
        val gatedApi = object : HardcoverApi by api {
            override suspend fun me(token: String): HardcoverResult<HardcoverAccount> {
                if (token == "tok-first") {
                    firstLookupStarted.complete(Unit)
                    finishFirstLookup.await()
                    return HardcoverResult.Ok(HardcoverAccount(42, "first"))
                }
                return HardcoverResult.Ok(HardcoverAccount(43, "second"))
            }
        }
        val localStore = HardcoverStore(prefs, users)
        val service = HardcoverService(gatedApi, localStore, reading, TimeZone.UTC) { now }
        val first = async { service.connect("tok-first") }
        try {
            firstLookupStarted.await()
            active.value = UserProfile("p2", "Second", createdAt = 0)
            assertIs<HardcoverResult.Ok<*>>(service.connect("tok-second"))
        } finally {
            finishFirstLookup.complete(Unit)
        }
        assertIs<HardcoverResult.Ok<*>>(first.await())
        assertEquals("tok-second", localStore.token())
        active.value = UserProfile("p1", "First", createdAt = 0)
        assertEquals("tok-first", localStore.token())
    }

    @Test
    fun aReadingEntryWithNoReadRowGetsOneSoTheProgressIsStillSent() = runTest {
        linked()
        api.entries[7] = HardcoverEntry(55, 2, null, null, null, 300) // Hardcover answered "Currently reading" with no read row
        reading.books["b1"] = HardcoverReading(0.5, false)

        assertEquals(HardcoverPass.Sent(1, 0), service.pass())

        assertEquals(listOf("entry 7", "read 55 page=150"), api.calls)
        assertEquals(150, api.entries.getValue(7).readPages)
        assertEquals(150, store.push("b1").page)
        // The next pass finds the read and moves it on with an update, never a second read.
        reading.books["b1"] = HardcoverReading(0.9, false)
        api.calls.clear()
        service.pass()
        assertEquals(listOf("entry 7", "progress ${api.entries.getValue(7).readId}=270"), api.calls)
    }

    @Test
    fun aReadThatCannotBeStartedIsAFailureNotASilentSkip() = runTest {
        linked()
        api.entries[7] = HardcoverEntry(55, 2, null, null, null, 300)
        reading.books["b1"] = HardcoverReading(0.5, false)
        api.failOnce["read"] = HardcoverResult.Unexpected

        assertEquals(HardcoverPass.Trouble(HardcoverProblem.Unexpected, 1), service.pass())
        assertEquals(HardcoverProblem.Unexpected, service.problem.value)
        assertNull(store.push("b1").page, "nothing is marked sent")
    }

    @Test
    fun aRatingTheReaderChangedOnHardcoverAfterwardsIsNotOverwrittenByALaterPass() = runTest {
        linked()
        service.rate("b1", 4.5)
        reading.books["b1"] = HardcoverReading(1.0, true)
        service.pass()
        assertEquals(4.5, api.entries.getValue(7).rating)

        api.entries[7] = api.entries.getValue(7).copy(rating = 2.0) // changed on the Hardcover site afterwards
        service.link("b1", hobbit) // the same book matched again: the pass runs again, Parrot's rating has not changed
        api.calls.clear()
        service.pass()

        assertTrue(api.calls.none { it.startsWith("rating") }, api.calls.toString())
        assertEquals(2.0, api.entries.getValue(7).rating)

        service.rate("b1", 3.0) // Parrot's own rating changed: now it goes
        service.pass()
        assertEquals(3.0, api.entries.getValue(7).rating)
    }

    @Test
    fun aRatingIsSentAgainWhenHardcoverLostTheEntryItWasSentTo() = runTest {
        linked()
        service.rate("b1", 4.5)
        reading.books["b1"] = HardcoverReading(1.0, true)
        service.pass()
        api.entries.remove(7) // the reader removed the book from their Hardcover library
        service.link("b1", hobbit)
        api.calls.clear()
        service.pass()

        assertTrue("rating 102=4.5" in api.calls, api.calls.toString())
    }

    @Test
    fun distinctProfilesKeepBothPendingRatingsForTheSameExternalBook() = runTest {
        sharedExternalBook { active, firstProfile, secondProfile, localService, localStore, first, second ->
            localService.rate(SHARED_BOOK, 4.5)
            active.value = secondProfile
            localService.rate(SHARED_BOOK, 2.0)

            assertEquals(2.0, localStore.push(SHARED_BOOK).ratingEdit?.rating)
            active.value = firstProfile
            assertEquals(4.5, localStore.push(SHARED_BOOK).ratingEdit?.rating,
                "the second local profile must not replace the first profile's pending action")
            assertEquals(HardcoverPass.Sent(1, 0), localService.pass())
            assertEquals(listOf("tok-first"), first.ratingTokens)
            assertEquals(4.5, first.entries.getValue(7).rating)
            assertTrue(second.ratingTokens.isEmpty())

            active.value = secondProfile
            assertEquals(HardcoverPass.Sent(1, 0), localService.pass())
            assertEquals(listOf("tok-second"), second.ratingTokens)
            assertEquals(2.0, second.entries.getValue(7).rating)
            assertNull(localStore.push(SHARED_BOOK).ratingEdit)
            active.value = firstProfile
            assertNull(localStore.push(SHARED_BOOK).ratingEdit)
        }
    }

    @Test
    fun aForeignProfileCannotReplaceAnOwnedLegacyPendingRating() = runTest {
        sharedExternalBook { active, firstProfile, secondProfile, localService, localStore, first, second ->
            val legacyOwner = HardcoverPush.RatingOwner(firstProfile.id, first.account.id)
            prefs.putObject(PreferencesKey.HardcoverPush(SHARED_BOOK), HardcoverPush(
                status = Hardcover.STATUS_READ,
                bookId = 7,
                ratingEdit = HardcoverPush.RatingEdit("legacy-edit", 4.5, legacyOwner),
            ))

            active.value = secondProfile
            localService.pass()
            assertTrue(second.ratingTokens.isEmpty(), "legacy ownership cannot authorize a foreign account")
            localService.rate(SHARED_BOOK, null)
            assertEquals(second.account.id, localStore.push(SHARED_BOOK).ratingEdit?.owner?.accountId)

            active.value = firstProfile
            assertEquals("legacy-edit", localStore.push(SHARED_BOOK).ratingEdit?.id)
            assertEquals(HardcoverPass.Sent(1, 0), localService.pass())
            assertEquals(listOf("tok-first"), first.ratingTokens)
            assertEquals(4.5, first.entries.getValue(7).rating)

            active.value = secondProfile
            assertEquals(HardcoverPass.Sent(1, 0), localService.pass())
            assertEquals(listOf("tok-second"), second.ratingTokens)
            assertNull(second.entries.getValue(7).rating)
        }
    }

    @Test
    fun mixedLegacyRatingStateKeepsEachOwnedPartWithItsAccount() = runTest {
        sharedExternalBook { active, firstProfile, secondProfile, localService, localStore, first, second ->
            val firstOwner = HardcoverPush.RatingOwner(firstProfile.id, first.account.id)
            val secondOwner = HardcoverPush.RatingOwner(secondProfile.id, second.account.id)
            prefs.putObject(PreferencesKey.HardcoverPush(SHARED_BOOK), HardcoverPush(
                userBookId = 55,
                status = Hardcover.STATUS_READ,
                rating = 4.5,
                bookId = 7,
                ratingOwner = firstOwner,
                ratingEdit = HardcoverPush.RatingEdit("second-legacy-clear", null, secondOwner),
            ))

            active.value = secondProfile
            assertNull(localStore.push(SHARED_BOOK).rating, "the pending owner must not adopt the other account's sent rating")
            assertEquals("second-legacy-clear", localStore.push(SHARED_BOOK).ratingEdit?.id)
            assertEquals(HardcoverPass.Sent(1, 0), localService.pass())
            assertEquals(listOf("tok-second"), second.ratingTokens)
            assertNull(second.entries.getValue(7).rating)

            active.value = firstProfile
            assertEquals(4.5, localStore.push(SHARED_BOOK).rating)
            assertEquals(firstOwner, localStore.push(SHARED_BOOK).ratingOwner)
            assertNull(localStore.push(SHARED_BOOK).ratingEdit)
            assertTrue(first.ratingTokens.isEmpty())

            first.entries.remove(7)
            localService.link(SHARED_BOOK, hobbit)
            assertEquals(HardcoverPass.Sent(1, 0), localService.pass())
            assertEquals(listOf("tok-first"), first.ratingTokens)
            assertEquals(4.5, first.entries.getValue(7).rating)
        }
    }

    private suspend fun sharedExternalBook(
        check: suspend (
            MutableStateFlow<UserProfile>, UserProfile, UserProfile,
            HardcoverService, HardcoverStore, FakeHardcover, FakeHardcover,
        ) -> Unit,
    ) {
        val firstProfile = UserProfile("p1", "First", createdAt = 0)
        val secondProfile = UserProfile("p2", "Second", createdAt = 0)
        val active = MutableStateFlow(firstProfile)
        val users = object : UserRegistry by OneProfile() {
            override fun observeActiveProfile() = active
            override fun getActiveProfileId() = active.value.id
            override fun getActiveProfileIdOrDefault() = active.value.id
        }
        val first = FakeHardcover().also {
            it.account = HardcoverAccount(42, "first")
            it.entries[7] = HardcoverEntry(55, Hardcover.STATUS_READ, 1.0, null, null, 300)
        }
        val second = FakeHardcover().also {
            it.account = HardcoverAccount(72, "second")
            it.entries[7] = HardcoverEntry(66, Hardcover.STATUS_READ, 3.0, null, null, 300)
        }
        val accountApi = object : HardcoverApi by first {
            private fun endpoint(token: String) = when (token) {
                "tok-first" -> first
                "tok-second" -> second
                else -> error("Unexpected synthetic token")
            }
            override suspend fun me(token: String) = endpoint(token).me(token)
            override suspend fun entry(token: String, bookId: Long) = endpoint(token).entry(token, bookId)
            override suspend fun setRating(token: String, userBookId: Long, rating: Double?) =
                endpoint(token).setRating(token, userBookId, rating)
        }
        val localStore = HardcoverStore(prefs, users)
        val localService = HardcoverService(accountApi, localStore, reading, TimeZone.UTC) { now }
        try {
            assertIs<HardcoverResult.Ok<*>>(localService.connect("tok-first"))
            prefs.putObject(PreferencesKey.HardcoverLink(SHARED_BOOK), HardcoverLink(
                hobbit.bookId, hobbit.editionId, hobbit.title, hobbit.pages,
            ))
            active.value = secondProfile
            assertIs<HardcoverResult.Ok<*>>(localService.connect("tok-second"))
            active.value = firstProfile
            reading.books[SHARED_BOOK] = HardcoverReading(1.0, true)
            check(active, firstProfile, secondProfile, localService, HardcoverStore(prefs, users), first, second)
        } finally {
            localService.scope.cancel()
        }
    }

    @Test
    fun aLegacySentRatingCanReplayOnceTheCurrentAccountConfirmsItsEntry() = runTest {
        connected()
        prefs.putString(PreferencesKey.HardcoverLink("b1"), """{"bookId":7,"rating":4.5}""")
        prefs.putObject(PreferencesKey.HardcoverPush("b1"),
            HardcoverPush(userBookId = 55, status = Hardcover.STATUS_READING, rating = 4.5, bookId = 7))
        api.entries[7] = HardcoverEntry(55, Hardcover.STATUS_READ, 2.0, null, null, 300)
        reading.books["b1"] = HardcoverReading(1.0, true)

        assertEquals(HardcoverPass.Sent(1, 0), service.pass())
        assertEquals(listOf("entry 7"), api.calls)
        assertEquals(2.0, api.entries.getValue(7).rating)

        api.entries.remove(7)
        service.link("b1", hobbit)
        api.calls.clear()
        assertEquals(HardcoverPass.Sent(1, 0), service.pass())
        assertTrue("rating 100=4.5" in api.calls, api.calls.toString())
    }

    @Test
    fun anUnverifiedLegacyEntryCannotAuthorizeARatingForADifferentEntry() = runTest {
        connected()
        prefs.putString(PreferencesKey.HardcoverLink("b1"), """{"bookId":7,"rating":4.5}""")
        prefs.putObject(PreferencesKey.HardcoverPush("b1"),
            HardcoverPush(userBookId = 55, status = Hardcover.STATUS_READING, rating = 4.5, bookId = 7))
        api.entries[7] = HardcoverEntry(56, Hardcover.STATUS_READ, 2.0, null, null, 300)
        reading.books["b1"] = HardcoverReading(1.0, true)

        repeat(2) {
            service.link("b1", hobbit)
            api.calls.clear()
            assertEquals(HardcoverPass.Sent(1, 0), service.pass())
            assertEquals(listOf("entry 7"), api.calls)
            assertEquals(2.0, api.entries.getValue(7).rating)
        }

        api.entries.remove(7)
        service.link("b1", hobbit)
        api.calls.clear()
        assertEquals(HardcoverPass.Sent(1, 0), service.pass())
        assertTrue(api.calls.none { it.startsWith("rating") }, api.calls.toString())
        assertNull(api.entries.getValue(7).rating)
    }

    @Test
    fun oneBookHardcoverNeverAcceptsDoesNotBlockTheOthersOrBackOffTheAccount() = runTest {
        linked()
        service.link("b2", hobbit.copy(bookId = 8, editionId = 800))
        service.link("b3", hobbit.copy(bookId = 9, editionId = 900))
        reading.books["b1"] = HardcoverReading(0.4, false)
        reading.books["b2"] = HardcoverReading(0.4, false)
        api.failAlways["entry 7"] = HardcoverResult.Unexpected

        val first = service.pass()
        assertIs<HardcoverPass.Sent>(first)
        assertEquals(1, first.books)
        assertTrue(api.entries.containsKey(8L), "the second book was sent")

        // No account-wide wait: a book that turns up now goes out at once, and the bad one is not asked again.
        reading.books["b3"] = HardcoverReading(0.4, false)
        api.calls.clear()
        assertIs<HardcoverPass.Sent>(service.pass())
        assertTrue(api.entries.containsKey(9L))
        assertTrue(api.calls.none { it == "entry 7" }, api.calls.toString())

        // After a while it is tried again.
        now += 31 * 60_000
        api.calls.clear()
        service.pass()
        assertTrue("entry 7" in api.calls, api.calls.toString())
    }

    @Test
    fun whenOnlyTheBadBookIsDueThePassSaysSoWithoutBackingOff() = runTest {
        linked()
        reading.books["b1"] = HardcoverReading(0.4, false)
        api.failAlways["entry 7"] = HardcoverResult.Unexpected
        assertEquals(HardcoverPass.Trouble(HardcoverProblem.Unexpected, 1), service.pass())
        assertEquals(HardcoverProblem.Unexpected, service.problem.value)
        service.link("b2", hobbit.copy(bookId = 8, editionId = 800))
        reading.books["b2"] = HardcoverReading(0.4, false)
        assertIs<HardcoverPass.Sent>(service.pass())
    }

    @Test
    fun disconnectingWhileAPassIsRunningLeavesNothingBehindAfterwards() = runTest {
        linked()
        reading.books["b1"] = HardcoverReading(0.4, false)
        val gate = CompletableDeferred<Unit>()
        api.gate = gate
        val running = async { service.pass() }
        runCurrent()
        val off = async { service.disconnect() }
        runCurrent()
        gate.complete(Unit)
        running.await()
        off.await()
        assertNull(store.token())
        assertNull(store.local.first().lastSentAtMillis) // the pass's "last sent" did not land after the disconnect
        assertFalse(store.local.first().connected)
    }

    @Test
    fun aPassResultStampedAfterAProfileSwitchDoesNotLandOnTheOtherProfile() = runTest {
        val first = UserProfile("p1", "First", createdAt = 0)
        val second = UserProfile("p2", "Second", createdAt = 0)
        val active = MutableStateFlow(first)
        val users = object : UserRegistry by OneProfile() {
            override fun observeActiveProfile() = active
            override fun getActiveProfileId() = active.value.id
            override fun getActiveProfileIdOrDefault() = active.value.id
        }
        val localStore = HardcoverStore(prefs, users)
        val localService = HardcoverService(api, localStore, reading, TimeZone.UTC) { now }
        try {
            assertIs<HardcoverResult.Ok<*>>(localService.connect("tok-first"))
            val firstConnection = localStore.connection()!!
            active.value = second
            api.account = HardcoverAccount(43, "second")
            assertIs<HardcoverResult.Ok<*>>(localService.connect("tok-second"))

            localStore.setLastSent(firstConnection, 99L)
            localStore.setExpired(firstConnection)

            val after = localStore.local.first()
            assertNull(after.lastSentAtMillis, "the first profile's pass stamped the second profile")
            assertFalse(after.expired, "the first profile's failure expired the second profile")
        } finally {
            localService.scope.cancel()
        }
    }

    @Test
    fun aPassRefusedWithUnauthorizedAfterAProfileSwitchDoesNotExpireTheOtherProfile() = runTest {
        val first = UserProfile("p1", "First", createdAt = 0)
        val second = UserProfile("p2", "Second", createdAt = 0)
        val active = MutableStateFlow(second)
        val users = object : UserRegistry by OneProfile() {
            override fun observeActiveProfile() = active
            override fun getActiveProfileId() = active.value.id
            override fun getActiveProfileIdOrDefault() = active.value.id
        }
        val entryStarted = CompletableDeferred<Unit>()
        val finishEntry = CompletableDeferred<Unit>()
        val gatedApi = object : HardcoverApi by api {
            override suspend fun entry(token: String, bookId: Long): HardcoverResult<HardcoverEntry?> {
                entryStarted.complete(Unit)
                finishEntry.await()
                return HardcoverResult.Unauthorized
            }
        }
        val localStore = HardcoverStore(prefs, users)
        val localService = HardcoverService(gatedApi, localStore, reading, TimeZone.UTC) { now }
        try {
            api.account = HardcoverAccount(72, "second")
            assertIs<HardcoverResult.Ok<*>>(localService.connect("tok-second"))
            active.value = first
            api.account = HardcoverAccount(42, "first")
            assertIs<HardcoverResult.Ok<*>>(localService.connect("tok-first"))
            localService.link("b1", hobbit)
            reading.books["b1"] = HardcoverReading(0.4, false)
            val running = async { localService.pass() }
            entryStarted.await()

            active.value = second // the phone switches profile while the first one's pass waits for Hardcover
            finishEntry.complete(Unit)
            running.await()

            val after = localStore.local.first()
            assertTrue(after.connected)
            assertFalse(after.expired, "the first profile's 401 expired the second profile")
            assertNull(after.lastSentAtMillis)
        } finally {
            localService.scope.cancel()
        }
    }

    @Test
    fun disconnectWaitingForAPassKeepsItsInitiatingProfile() = runTest {
        assertDisconnectStaysInProfile(screenAction = false)
    }

    @Test
    fun disconnectSoonWaitingForAPassKeepsItsInitiatingProfile() = runTest {
        assertDisconnectStaysInProfile(screenAction = true)
    }

    private suspend fun TestScope.assertDisconnectStaysInProfile(screenAction: Boolean) {
        val first = UserProfile("p1", "First", createdAt = 0)
        val second = UserProfile("p2", "Second", createdAt = 0)
        val active = MutableStateFlow(second)
        val users = object : UserRegistry by OneProfile() {
            override fun observeActiveProfile() = active
            override fun getActiveProfileId() = active.value.id
            override fun getActiveProfileIdOrDefault() = active.value.id
        }
        val entryStarted = CompletableDeferred<Unit>()
        val finishEntry = CompletableDeferred<Unit>()
        val gatedApi = object : HardcoverApi by api {
            override suspend fun entry(token: String, bookId: Long): HardcoverResult<HardcoverEntry?> {
                entryStarted.complete(Unit)
                finishEntry.await()
                return api.entry(token, bookId)
            }
        }
        val localStore = HardcoverStore(prefs, users)
        val localService = HardcoverService(gatedApi, localStore, reading, TimeZone.UTC) { now }

        try {
            api.account = HardcoverAccount(72, "second")
            assertIs<HardcoverResult.Ok<*>>(localService.connect("tok-second"))
            localStore.setLastSent(localStore.connection()!!, 20L)
            localStore.setExpired(localStore.connection()!!)
            val beforeSecond = localStore.local.first()
            assertTrue(beforeSecond.connected)
            assertEquals("second", beforeSecond.username)
            assertEquals(20L, beforeSecond.lastSentAtMillis)
            assertTrue(beforeSecond.expired)

            active.value = first
            api.account = HardcoverAccount(42, "first")
            assertIs<HardcoverResult.Ok<*>>(localService.connect("tok-first"))
            localStore.setLastSent(localStore.connection()!!, 10L)
            localService.link("b1", hobbit)
            reading.books["b1"] = HardcoverReading(0.4, false)
            val running = async { localService.pass() }
            entryStarted.await()

            val off = if (screenAction) {
                val scopeJob = localService.scope.coroutineContext.job
                val existingJobs = scopeJob.children.toSet()
                localService.disconnectSoon()
                // The mutex is still held, so the new background job cannot finish before we join it.
                scopeJob.children.single { it !in existingJobs }
            } else {
                async(start = CoroutineStart.UNDISPATCHED) { localService.disconnect() }
            }
            active.value = second
            finishEntry.complete(Unit)
            assertEquals(HardcoverPass.Idle, running.await())
            off.join()

            assertEquals("tok-second", localStore.token(), "Disconnect touched the profile active after the wait")
            assertEquals(beforeSecond, localStore.local.first())
            active.value = first
            assertNull(localStore.token(), "Disconnect left the initiating profile connected")
            assertFalse(localStore.local.first().connected)
            assertNull(localStore.local.first().lastSentAtMillis)
        } finally {
            finishEntry.complete(Unit)
            localService.scope.cancel()
        }
    }

    @Test
    fun connectingWhileAPassIsRunningDoesNotLetItsFailureBackOffTheNewToken() = runTest {
        linked()
        reading.books["b1"] = HardcoverReading(0.4, false)
        val gate = CompletableDeferred<Unit>()
        api.gate = gate
        api.failAlways["entry 7"] = HardcoverResult.Offline
        val running = async { service.pass() }
        runCurrent()
        val again = async { service.connect("tok-2") }
        runCurrent()
        gate.complete(Unit)
        running.await()
        again.await()
        api.gate = null
        api.failAlways.clear()
        // The new token starts clean: no wait carried over from the pass that ran under the old one.
        assertIs<HardcoverPass.Sent>(service.pass())
    }

    @Test
    fun aTokenTheBrowserCanNoLongerOpenAsksForANewOneInsteadOfLookingConnected() = runTest {
        connected()
        val lost = HardcoverStore(prefs, OneProfile(), open = { null })
        assertNull(lost.token())
        val local = lost.local.first()
        assertTrue(local.connected)
        assertTrue(local.expired, "the screen must say: paste a new token")
    }
}
