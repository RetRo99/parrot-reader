package com.retro99.settings.ui

import com.retro99.reader.domain.tts.AutomaticPreparationStatus
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.StringResource
import resources.translations.reader_tts_auto_last_night
import resources.translations.reader_tts_auto_last_run
import resources.translations.reader_tts_auto_last_night_all_another
import resources.translations.reader_tts_auto_last_night_all_other
import resources.translations.reader_tts_auto_last_night_some_another
import resources.translations.reader_tts_auto_last_night_some_other
import resources.translations.reader_tts_auto_never
import resources.translations.reader_tts_device_word_phone
import resources.translations.reader_tts_device_word_tablet

internal data class AutomaticPreparationStatusLine(val resource: StringResource, val args: List<Any?>)

/** A count the screen writes out as "1 chapter" or "3 chapters", never "1 chapters". */
internal data class AutomaticPreparationChapterCount(val count: Int)

internal fun automaticPreparationStatusLine(
    status: AutomaticPreparationStatus?,
    lastRunWhen: String,
): AutomaticPreparationStatusLine = when {
    status == null -> AutomaticPreparationStatusLine(StringRes.reader_tts_auto_never, emptyList())
    status.isLastNight && status.cloudCount > 0 -> fromOtherDevice(status)
    status.isLastNight -> AutomaticPreparationStatusLine(
        StringRes.reader_tts_auto_last_night,
        listOf(AutomaticPreparationChapterCount(status.chapterCount), status.bookTitle),
    )
    else -> AutomaticPreparationStatusLine(
        StringRes.reader_tts_auto_last_run,
        listOf(lastRunWhen, AutomaticPreparationChapterCount(status.chapterCount)),
    )
}

/** "Last night: 5 chapters, 2 from your other phone" (designer item 3); the word is a [StringResource] arg. */
private fun fromOtherDevice(status: AutomaticPreparationStatus): AutomaticPreparationStatusLine {
    val count = AutomaticPreparationChapterCount(status.chapterCount)
    val word = when (status.otherDeviceKind) {
        "phone" -> StringRes.reader_tts_device_word_phone
        "tablet" -> StringRes.reader_tts_device_word_tablet
        else -> null
    }
    val all = status.cloudCount >= status.chapterCount
    return when {
        all && word != null -> AutomaticPreparationStatusLine(StringRes.reader_tts_auto_last_night_all_other, listOf(count, word))
        all -> AutomaticPreparationStatusLine(StringRes.reader_tts_auto_last_night_all_another, listOf(count))
        word != null -> AutomaticPreparationStatusLine(
            StringRes.reader_tts_auto_last_night_some_other,
            listOf(count, status.cloudCount, word),
        )
        else -> AutomaticPreparationStatusLine(
            StringRes.reader_tts_auto_last_night_some_another,
            listOf(count, status.cloudCount),
        )
    }
}
