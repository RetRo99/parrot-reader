package com.retro99.statistics.ui

import kotlinx.datetime.LocalDate
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

class StatisticsDateLabelTest {
    private val day = LocalDate(2026, 9, 27)

    private fun inLocale(locale: Locale, check: () -> Unit) {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(locale)
            check()
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun `short label follows the device language`() {
        inLocale(Locale.US) { assertEquals("Sep 27", day.shortLabel()) }
        inLocale(Locale.GERMANY) { assertEquals("27.09.", day.shortLabel()) }
        inLocale(Locale.forLanguageTag("sl-SI")) { assertEquals("27. sep.", day.shortLabel()) }
    }

    @Test
    fun `full label keeps the year`() {
        inLocale(Locale.US) { assertEquals("Sep 27, 2026", day.fullLabel()) }
    }
}
