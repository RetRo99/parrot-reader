package com.retro99.onboarding.ui

import com.retro99.base.ui.compose.WELCOME_PAGE_SENTENCES
import com.retro99.base.ui.compose.welcomeClipLength
import com.retro99.onboarding.domain.SentenceSpan
import com.retro99.onboarding.domain.StarterBooks
import com.retro99.onboarding.domain.Variant
import kotlin.test.Test
import kotlin.test.assertEquals

class StartPageTextTest {
    @Test
    fun `the start picture reads the starter book's opening the clips read`() {
        assertEquals(StarterBooks.of(Variant.Fr).text, WELCOME_PAGE_SENTENCES)
    }

    @Test
    fun `a clip length is minutes and two-digit seconds`() {
        assertEquals("0:12", welcomeClipLength(12.4))
        assertEquals("1:05", welcomeClipLength(65.0))
        assertEquals("0:00", welcomeClipLength(-3.0))
    }

    @Test
    fun `a session's length is where its last sentence ends`() {
        assertEquals(12.0, ListenSession(FakeListenPlayer(), listOf(SentenceSpan(0.0, 1.9), SentenceSpan(2.25, 12.0))).durationSec)
    }

    @Test
    fun `a session's length is the clip's real length once known`() {
        val spans = listOf(SentenceSpan(0.0, 1.9), SentenceSpan(2.25, 12.0))
        assertEquals(14.5, ListenSession(FakeListenPlayer(durationSec = 14.5), spans).durationSec)
        assertEquals(12.0, ListenSession(FakeListenPlayer(durationSec = 0.0), spans).durationSec)
    }
}
