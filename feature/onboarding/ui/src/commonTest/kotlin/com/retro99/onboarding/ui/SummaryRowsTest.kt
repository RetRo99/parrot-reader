package com.retro99.onboarding.ui

import com.retro99.onboarding.domain.OnboardingFlow
import com.retro99.onboarding.domain.OwnBook
import com.retro99.onboarding.domain.OnboardingTheme
import com.retro99.onboarding.domain.StepId
import com.retro99.base.ui.compose.ThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals

class SummaryRowsTest {
    @Test
    fun `three rows each with its own change step`() {
        val rows = summaryRows(OnboardingFlow(paywallEnabled = false))
        assertEquals(listOf(SummaryRow.Voice, SummaryRow.TextSize, SummaryRow.Mode), rows)
        assertEquals(listOf(StepId.Voice, StepId.Look, StepId.Welcome), rows.map { it.changeStep })
    }

    @Test
    fun `the paywall adds no row`() {
        assertEquals(summaryRows(OnboardingFlow(paywallEnabled = false)), summaryRows(OnboardingFlow(paywallEnabled = true)))
    }

    @Test
    fun `text sizes are named small medium and large`() {
        assertEquals(listOf("Extra small", "Small", "Small", "Medium", "Medium", "Large", "Extra large"), listOf(14, 16, 18, 20, 22, 24, 26).map { textSizeName(it).english })
    }

    @Test
    fun `text size steps by two inside 14 to 26`() {
        assertEquals(20, stepTextSize(18, +1))
        assertEquals(16, stepTextSize(18, -1))
        assertEquals(26, stepTextSize(26, +1))
        assertEquals(14, stepTextSize(14, -1))
        assertEquals(false, canStepTextSize(14, -1))
        assertEquals(true, canStepTextSize(14, +1))
        assertEquals(false, canStepTextSize(26, +1))
    }

    @Test
    fun `modes map to the app theme and the reader scale is relative to 18`() {
        assertEquals(ThemeMode.Night, themeModeFor(OnboardingTheme.Night))
        assertEquals(ThemeMode.Day, themeModeFor(OnboardingTheme.Day))
        assertEquals(ThemeMode.Eink, themeModeFor(OnboardingTheme.Eink))
        assertEquals(1.0, readerFontScale(18))
        assertEquals(26 / 18.0, readerFontScale(26))
    }
}

class PlanLabelTest {
    private val plans = listOf(com.retro99.onboarding.domain.PaywallPlan("free", "Parrot"), com.retro99.onboarding.domain.PaywallPlan("plus", "Parrot Plus"))

    @Test
    fun `a chosen plan shows its name not its id`() = assertEquals("Parrot Plus", planLabel("plus", plans))

    @Test
    fun `an id the config no longer has shows the id`() = assertEquals("gone", planLabel("gone", plans))

    @Test
    fun `no plan chosen is null`() = assertEquals(null, planLabel(null, plans))

    @Test
    fun `an own book says its type and size in KB then MB`() {
        assertEquals("EPUB · 812 KB", ownBookMeta(OwnBook("b", "My Book", "my-book.epub", 831_488)))
        assertEquals("PDF · 1 KB", ownBookMeta(OwnBook("b", "x", "x.pdf", 10)))
        assertEquals("PDF · 2.5 MB", ownBookMeta(OwnBook("b", "x", "x.pdf", 2_621_440)))
        assertEquals("EPUB", ownBookMeta(OwnBook("b", "x", "x.epub", null)))
    }
}
