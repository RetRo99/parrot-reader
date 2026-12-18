package com.retro99.settings.ui

import com.retro99.reader.domain.tts.AutomaticPreparationStatus
import com.retro99.translations.StringRes
import kotlin.test.Test
import kotlin.test.assertEquals
import resources.translations.reader_tts_auto_last_night
import resources.translations.reader_tts_auto_last_run
import resources.translations.reader_tts_auto_last_night_all_another
import resources.translations.reader_tts_auto_last_night_all_other
import resources.translations.reader_tts_auto_last_night_some_another
import resources.translations.reader_tts_auto_last_night_some_other
import resources.translations.reader_tts_auto_never
import resources.translations.reader_tts_device_word_phone
import resources.translations.reader_tts_device_word_tablet

class AutomaticPreparationStatusLineTest {
    @Test
    fun `status line says it has not run before the first result`() {
        assertEquals(StringRes.reader_tts_auto_never, automaticPreparationStatusLine(null, "").resource)
    }

    @Test
    fun `status line names a last-night book and chapter count`() {
        val summary = AutomaticPreparationStatus(1_000L, "night", 3, "The Lantern Ferry", isLastNight = true)

        val line = automaticPreparationStatusLine(summary, "10:00 PM")

        assertEquals(StringRes.reader_tts_auto_last_night, line.resource)
        assertEquals(listOf<Any>(AutomaticPreparationChapterCount(3), "The Lantern Ferry"), line.args)
    }

    @Test
    fun `status line gives the time and count outside the last-night window`() {
        val summary = AutomaticPreparationStatus(1_000L, "day", 2, "The Lantern Ferry")

        val line = automaticPreparationStatusLine(summary, "Oct 13, 9:15 AM")

        assertEquals(StringRes.reader_tts_auto_last_run, line.resource)
        assertEquals(listOf<Any>("Oct 13, 9:15 AM", AutomaticPreparationChapterCount(2)), line.args)
    }

    @Test
    fun `one chapter is a count to be written in the singular - on both lines`() {
        val night = AutomaticPreparationStatus(1_000L, "night", 1, "The Crossing", isLastNight = true)
        val day = AutomaticPreparationStatus(1_000L, "day", 1, "The Crossing")

        assertEquals(
            listOf<Any>(AutomaticPreparationChapterCount(1), "The Crossing"),
            automaticPreparationStatusLine(night, "").args,
        )
        assertEquals(
            listOf<Any>("9:15 AM", AutomaticPreparationChapterCount(1)),
            automaticPreparationStatusLine(day, "9:15 AM").args,
        )
    }

    private fun night(n: Int, k: Int, kind: String?) = AutomaticPreparationStatus(
        1_000L, "night", n, "The Lantern Ferry", isLastNight = true, cloudCount = k, otherDeviceKind = kind,
    )

    @Test
    fun `with nothing from another phone the last-night line is today's`() {
        val line = automaticPreparationStatusLine(night(3, 0, "phone"), "")

        assertEquals(StringRes.reader_tts_auto_last_night, line.resource)
        assertEquals(listOf<Any>(AutomaticPreparationChapterCount(3), "The Lantern Ferry"), line.args)
    }

    @Test
    fun `some chapters from the other phone or tablet are counted with its word`() {
        val phone = automaticPreparationStatusLine(night(5, 2, "phone"), "")
        assertEquals(StringRes.reader_tts_auto_last_night_some_other, phone.resource)
        assertEquals(listOf<Any>(AutomaticPreparationChapterCount(5), 2, StringRes.reader_tts_device_word_phone), phone.args)

        val tablet = automaticPreparationStatusLine(night(5, 2, "tablet"), "")
        assertEquals(listOf<Any>(AutomaticPreparationChapterCount(5), 2, StringRes.reader_tts_device_word_tablet), tablet.args)
    }

    @Test
    fun `all chapters from the other phone say so`() {
        val line = automaticPreparationStatusLine(night(3, 3, "phone"), "")

        assertEquals(StringRes.reader_tts_auto_last_night_all_other, line.resource)
        assertEquals(listOf<Any>(AutomaticPreparationChapterCount(3), StringRes.reader_tts_device_word_phone), line.args)
    }

    @Test
    fun `an unknown or mixed device word says another device`() {
        val some = automaticPreparationStatusLine(night(5, 2, null), "")
        assertEquals(StringRes.reader_tts_auto_last_night_some_another, some.resource)
        assertEquals(listOf<Any>(AutomaticPreparationChapterCount(5), 2), some.args)

        val all = automaticPreparationStatusLine(night(1, 1, "watch"), "")
        assertEquals(StringRes.reader_tts_auto_last_night_all_another, all.resource)
        assertEquals(listOf<Any>(AutomaticPreparationChapterCount(1)), all.args)
    }

    @Test
    fun `the last-run line is unchanged by chapters from another phone`() {
        val day = AutomaticPreparationStatus(1_000L, "day", 2, "The Lantern Ferry", cloudCount = 2, otherDeviceKind = "phone")

        val line = automaticPreparationStatusLine(day, "9:15 AM")

        assertEquals(StringRes.reader_tts_auto_last_run, line.resource)
        assertEquals(listOf<Any>("9:15 AM", AutomaticPreparationChapterCount(2)), line.args)
    }
}
