package com.retro99.reader.ui.reader

import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.navigator.PlayWentBack
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

/** QA-BUG-0724 run 2: the notice "Back where the voice paused" and its action. */
class PlayBackNoticeTest {

    private val order = listOf("c1.xhtml", "c2.xhtml", "c3.xhtml")

    private fun at(href: String, title: String? = null) = LocatorState(
        href = href, type = "application/xhtml+xml", title = title, progression = 0.3,
        position = null, totalProgression = null, fragments = null,
    )

    @Test
    fun a_page_back_in_the_same_chapter_reads_from_where_you_were() {
        val notice = playBackNotice(PlayWentBack("c2.xhtml", at("c2.xhtml", "The Long Rain"), toJump = false), order)

        assertEquals(PlayBackLabel.WhereYouWere, notice?.label)
    }

    @Test
    fun the_same_chapter_ignores_a_fragment_on_either_href() {
        val notice = playBackNotice(PlayWentBack("c2.xhtml", at("c2.xhtml#p4", "The Long Rain"), toJump = false), order)

        assertEquals(PlayBackLabel.WhereYouWere, notice?.label)
    }

    @Test
    fun another_chapter_with_a_title_reads_from_its_title() {
        val notice = playBackNotice(PlayWentBack("c2.xhtml", at("c3.xhtml", "The Dry Season"), toJump = false), order)

        assertEquals(PlayBackLabel.Titled("The Dry Season"), notice?.label)
    }

    @Test
    fun another_chapter_with_no_title_reads_from_its_number() {
        val notice = playBackNotice(PlayWentBack("c1.xhtml", at("c3.xhtml", null), toJump = false), order)

        assertEquals(PlayBackLabel.Numbered(3), notice?.label)
    }

    @Test
    fun a_blank_title_counts_as_no_title() {
        val notice = playBackNotice(PlayWentBack("c1.xhtml", at("c2.xhtml", "  "), toJump = false), order)

        assertEquals(PlayBackLabel.Numbered(2), notice?.label)
    }

    @Test
    fun another_chapter_with_no_title_and_no_known_number_falls_back_to_where_you_were() {
        val notice = playBackNotice(PlayWentBack("c1.xhtml", at("x9.xhtml", null), toJump = false), order)

        assertEquals(PlayBackLabel.WhereYouWere, notice?.label)
    }

    @Test
    fun the_notice_keeps_where_the_reader_was_and_whether_it_was_a_jump() {
        val was = at("c3.xhtml", "The Dry Season")
        val notice = playBackNotice(PlayWentBack("c1.xhtml", was, toJump = true), order)

        assertEquals(was, notice?.readerWas)
        assertEquals(true, notice?.toJump)
    }

    @Test
    fun no_page_back_means_no_notice_so_a_page_move_clears_it() {
        assertNull(playBackNotice(null, order))
    }

    @Test
    fun the_action_stops_goes_to_where_the_reader_was_waits_for_the_page_and_then_plays() = runTest {
        val was = at("c3.xhtml", "The Dry Season")
        val calls = mutableListOf<String>()

        val result = readFromWhereYouWere(
            readerWas = was,
            stop = { calls += "stop" },
            goTo = { calls += "goTo ${it.href}" },
            awaitPage = { calls += "await ${it.href}"; true },
            awaitTouch = { awaitCancellation() },
            play = { calls += "play" },
        )

        assertEquals(listOf("stop", "goTo c3.xhtml", "await c3.xhtml", "play"), calls)
        assertEquals(ReadFromResult.Played, result)
    }

    @Test
    fun a_go_to_that_did_not_land_does_not_play() = runTest {
        val calls = mutableListOf<String>()

        val result = readFromWhereYouWere(
            readerWas = at("c3.xhtml"),
            stop = { calls += "stop" },
            goTo = { calls += "goTo" },
            awaitPage = { false },
            awaitTouch = { awaitCancellation() },
            play = { calls += "play" },
        )

        assertEquals(ReadFromResult.DidNotLand, result)
        assertEquals(listOf("stop", "goTo"), calls)
    }

    @Test
    fun a_touch_while_the_page_is_awaited_cancels_the_play() = runTest {
        val calls = mutableListOf<String>()

        val result = readFromWhereYouWere(
            readerWas = at("c3.xhtml"),
            stop = {},
            goTo = {},
            awaitPage = { awaitCancellation() },
            awaitTouch = { calls += "touch" },
            play = { calls += "play" },
        )

        assertEquals(ReadFromResult.Interrupted, result)
        assertEquals(listOf("touch"), calls)
    }

    @Test
    fun the_page_shown_matches_the_target_by_chapter_and_progression() {
        val target = at("c3.xhtml")
        assertEquals(true, pageShows(at("c3.xhtml#x"), target))
        assertEquals(false, pageShows(at("c2.xhtml"), target))
        assertEquals(false, pageShows(at("c3.xhtml").copy(progression = 0.5), target))
        assertEquals(true, pageShows(at("c3.xhtml").copy(progression = 0.3005), target))
    }

    @Test
    fun in_a_long_chapter_a_one_percent_gap_is_another_page() {
        val page = at("c3.xhtml").copy(progression = 0.30, position = 40)
        val next = at("c3.xhtml").copy(progression = 0.315, position = 41)
        assertEquals(false, pageShows(next, page))
        assertEquals(true, pageShows(page.copy(progression = 0.3001), page))
        // No page numbers carried: only a hair of progression is still the same page.
        assertEquals(false, pageShows(at("c3.xhtml").copy(progression = 0.309), at("c3.xhtml")))
    }

    @Test
    fun two_pages_with_no_progression_are_not_known_to_be_the_same_page() {
        val none = at("c3.xhtml").copy(progression = null)
        assertEquals(false, pageShows(none, none))
    }

    @Test
    fun a_page_with_progression_on_one_side_only_is_not_the_same_page() {
        val none = at("c3.xhtml").copy(progression = null)
        assertEquals(false, pageShows(none, at("c3.xhtml")))
        assertEquals(false, pageShows(at("c3.xhtml"), none))
    }

    @Test
    fun a_page_number_on_one_side_only_falls_back_to_progression_and_still_needs_both() {
        val numbered = at("c3.xhtml").copy(position = 40, progression = null)
        val bare = at("c3.xhtml").copy(progression = null)
        assertEquals(false, pageShows(numbered, bare))
        assertEquals(false, pageShows(bare, numbered))
        assertEquals(true, pageShows(at("c3.xhtml").copy(position = 40), at("c3.xhtml")))
    }

    @Test
    fun only_a_go_to_that_did_not_land_shows_the_message() {
        assertEquals(true, playBackFailedMessage(ReadFromResult.DidNotLand))
        assertEquals(false, playBackFailedMessage(ReadFromResult.Played))
        assertEquals(false, playBackFailedMessage(ReadFromResult.Interrupted))
    }

    @Test
    fun the_notice_goes_stale_once_the_voice_has_read_five_other_sentences() {
        val clock = TestTimeSource()
        val watch = PlayBackWatch<String>(clock)
        watch.arm("s4")
        clock += 10.seconds

        assertEquals(false, watch.onSentence("s4"))
        assertEquals(false, watch.onSentence(null))
        listOf("s5", "s6", "s7", "s8").forEach { assertEquals(false, watch.onSentence(it), it) }
        assertEquals(true, watch.onSentence("s9"))
    }

    @Test
    fun a_notice_armed_before_any_sentence_counts_from_the_first_one() {
        val clock = TestTimeSource()
        val watch = PlayBackWatch<String>(clock)
        watch.arm(null)
        clock += 10.seconds

        assertEquals(false, watch.onSentence("s1"))
        listOf("s2", "s3", "s4", "s5").forEach { assertEquals(false, watch.onSentence(it), it) }
        assertEquals(true, watch.onSentence("s6"))
    }

    // QA-BUG-0792: a fast voice reads five short sentences in well under the snackbar's ten seconds; the notice was gone before
    // a reader could tap it. The watch clears it only when the sentences are read AND ten seconds have passed since it was armed.
    @Test
    fun five_other_sentences_read_within_ten_seconds_do_not_clear_the_notice() {
        val clock = TestTimeSource()
        val watch = PlayBackWatch<String>(clock)
        watch.arm("s4")

        listOf("s5", "s6", "s7", "s8", "s9", "s10").forEach {
            clock += 1.seconds
            assertEquals(false, watch.onSentence(it), it)
        }
    }

    @Test
    fun after_ten_seconds_the_next_sentence_clears_a_notice_already_five_sentences_old() {
        val clock = TestTimeSource()
        val watch = PlayBackWatch<String>(clock)
        watch.arm("s4")
        listOf("s5", "s6", "s7", "s8", "s9").forEach { assertEquals(false, watch.onSentence(it), it) }

        clock += 9.seconds
        assertEquals(false, watch.onSentence("s10"))
        clock += 2.seconds
        assertEquals(true, watch.onSentence("s11"))
    }

    @Test
    fun ten_seconds_alone_do_not_clear_the_notice() {
        val clock = TestTimeSource()
        val watch = PlayBackWatch<String>(clock)
        watch.arm("s4")

        clock += 30.seconds
        assertEquals(false, watch.onSentence("s4"))
        assertEquals(false, watch.onSentence("s5"))
    }
}
