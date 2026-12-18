package com.retro99.books.domain.copy

import com.retro99.books.domain.model.links.BookLink
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import com.retro99.books.domain.model.links.LinkCandidate
import com.retro99.books.domain.model.links.LinkSuggestion
import com.retro99.books.domain.model.links.SuggestionReason
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** R2 step 4: the duplicate rules before a copy to Storyteller starts. */
class StorytellerCopyDuplicatesTest {
    private val st = StorytellerWorld()
    private val onStoryteller = CopyKey(CopySource.Storyteller, "st-existing")

    private fun TestScope.storytellerJobs() =
        st.storytellerJobs(CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)))

    private fun suggestion(first: CopyKey, second: CopyKey) = LinkSuggestion(
        first = LinkCandidate(first, "A Book", listOf("Ann Lee"), null, emptySet()),
        second = LinkCandidate(second, "A Book", listOf("Ann Lee"), null, emptySet()),
        score = 95,
        reason = SuggestionReason.TitleAndAuthor,
    )

    @Test
    fun rulesOneAndTwoASourceLinkedToAStorytellerCopyIsNotCopied() = runTest {
        st.links.links.value = listOf(BookLink("l", setOf(ABS_SOURCE, onStoryteller)))

        val start = storytellerJobs().start(storytellerRequest(source = ABS_SOURCE))

        assertEquals(CopyStart.AlreadyLinked(onStoryteller), start)
        assertTrue(st.jobs.all().isEmpty())
    }

    @Test
    fun aLinkToAnotherKindOfServerDoesNotStopTheCopy() = runTest {
        st.links.links.value = listOf(BookLink("l", setOf(ABS_SOURCE, CopyKey(CopySource.Library, "lib-9"))))

        assertIs<CopyStart.Started>(storytellerJobs().start(storytellerRequest(source = ABS_SOURCE)))
    }

    @Test
    fun ruleThreeAMatchOnStorytellerIsReturnedAndNothingIsCopied() = runTest {
        st.matches.suggestions = listOf(suggestion(onStoryteller, ABS_SOURCE))

        val start = storytellerJobs().start(storytellerRequest(source = ABS_SOURCE))

        assertEquals(CopyStart.MatchOnTarget(onStoryteller), start)
        assertTrue(st.jobs.all().isEmpty())
    }

    @Test
    fun copyAnywayCopiesDespiteAMatch() = runTest {
        st.matches.suggestions = listOf(suggestion(ABS_SOURCE, onStoryteller))

        val start = storytellerJobs().start(storytellerRequest(source = ABS_SOURCE), copyAnyway = true)

        assertIs<CopyStart.Started>(start)
        assertEquals(1, st.jobs.all().size)
    }

    @Test
    fun aMatchOnAnotherKindOfServerIsNotRuleThree() = runTest {
        st.matches.suggestions = listOf(suggestion(ABS_SOURCE, CopyKey(CopySource.Library, "lib-9")))

        assertIs<CopyStart.Started>(storytellerJobs().start(storytellerRequest(source = ABS_SOURCE)))
    }

    @Test
    fun aStorytellerSourceIsRefused() = runTest {
        val start = storytellerJobs().start(storytellerRequest(source = CopyKey(CopySource.Storyteller, "st-1")))

        assertEquals(CopyStart.Refused(CopyRefusal.SameSource), start)
        assertTrue(st.jobs.all().isEmpty())
    }

    @Test
    fun aSecondStartOfARunningCopyReturnsTheSameJob() = runTest {
        st.uploader.gate = CompletableDeferred()
        val jobs = storytellerJobs()
        val first = jobs.start(storytellerRequest(source = ABS_SOURCE)) as CopyStart.Started
        runCurrent()

        assertEquals(first, jobs.start(storytellerRequest(source = ABS_SOURCE)))
        assertEquals(1, st.jobs.all().size)
    }

    @Test
    fun aRunningParrotCloudCopyOfTheSameSourceIsAnotherJob() = runTest {
        st.jobs.save(
            CopyJob("pc-1", storytellerRequest(source = ABS_SOURCE).copy(target = CopySource.Library, targetServerId = null),
                CopyJobState.Downloading, createdAt = "t", updatedAt = "t"),
        )

        val start = storytellerJobs().start(storytellerRequest(source = ABS_SOURCE))

        assertIs<CopyStart.Started>(start)
        assertTrue(start.jobId != "pc-1")
    }
}
