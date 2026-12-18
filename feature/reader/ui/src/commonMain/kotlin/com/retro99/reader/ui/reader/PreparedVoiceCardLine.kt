package com.retro99.reader.ui.reader

import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.StringResource
import com.retro99.reader.ui.tts.PreparedReadLive
import resources.translations.reader_tts_prepared_read_live_card_line
import resources.translations.reader_tts_prepared_voice_card_line

internal data class PreparedVoiceCardLine(val text: StringResource, val args: List<Any>)

internal fun preparedVoiceCardLine(voiceLabel: String?): PreparedVoiceCardLine? =
    voiceLabel?.let { label ->
        PreparedVoiceCardLine(StringRes.reader_tts_prepared_voice_card_line, listOf(label))
    }

/** RA-15: said under the voice when some of the chapter is read live, not its prepared audio. */
internal fun preparedReadLiveCardLine(live: PreparedReadLive?): PreparedVoiceCardLine? =
    live?.let { PreparedVoiceCardLine(StringRes.reader_tts_prepared_read_live_card_line, listOf(it.sentences, it.of)) }
