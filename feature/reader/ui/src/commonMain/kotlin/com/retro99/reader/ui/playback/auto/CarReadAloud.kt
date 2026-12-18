package com.retro99.reader.ui.playback.auto

import com.retro99.base.bookLanguageCode
import com.retro99.reader.ui.navigator.ReadAloudSentencePlace
import com.retro99.reader.ui.reader.normaliseTocHref
import com.retro99.reader.ui.tts.TtsSentence
import com.retro99.reader.ui.tts.TtsVoice
import com.retro99.reader.ui.tts.isEndpointVoice
import com.retro99.reader.ui.tts.isOwnVoice
import com.retro99.reader.ui.tts.isSupertonicLanguage
import com.retro99.reader.ui.tts.isSupertonicVoice
import com.retro99.reader.ui.tts.ownVoiceRefusal

/** Choose from installed voices for this play only. Phone preferences are never rewritten. */
internal fun carReadingVoice(language: String?, preferred: String?, defaultVoice: String?, voices: List<TtsVoice>): TtsVoice? {
    val code = bookLanguageCode(language)?.takeUnless { it == "und" }
    val available = voices.filter { voice ->
        voice.isDownloaded && !voice.requiresNetwork && !voice.id.isEndpointVoice() && when {
            voice.id.isOwnVoice() -> ownVoiceRefusal(language) == null
            code == null -> true
            voice.id.isSupertonicVoice() -> isSupertonicLanguage(code)
            else -> bookLanguageCode(voice.locale) == code
        }
    }
    return available.firstOrNull { it.id == preferred }
        ?: available.firstOrNull { it.id == defaultVoice }
        ?: available.firstOrNull()
}

internal data class CarReadAloudChapter(val href: String, val sentences: List<TtsSentence>, val index: Int)

/** A chapter-local text percentage also works on another phone, before its page sentence ids exist. */
internal fun sentenceProgression(sentences: List<TtsSentence>, index: Int): Double {
    val total = sentences.sumOf { it.text.length }.coerceAtLeast(1)
    return sentences.take(index).sumOf { it.text.length }.toDouble() / total
}

internal suspend fun carReadAloudStart(
    order: List<String>,
    place: ReadAloudSentencePlace?,
    locatorHref: String?,
    progression: Double?,
    locatorAt: Long?,
    read: suspend (String) -> List<TtsSentence>?,
): CarReadAloudChapter? {
    val sentencePlace = place?.takeIf { it.href in order && (locatorAt == null || it.savedAtMs >= locatorAt) }
    val chapter = sentencePlace?.href ?: locatorHref?.let(::normaliseTocHref)
    val first = order.indexOf(chapter).coerceAtLeast(0)
    for (href in order.drop(first)) {
        val sentences = read(href) ?: return null
        if (sentences.isEmpty()) continue
        val element = sentencePlace?.takeIf { it.href == href }?.elementId
        val exact = sentences.indexOfFirst { element != null && it.elementId == element }
        val index = when {
            exact >= 0 -> exact
            href != locatorHref?.let(::normaliseTocHref) || progression == null -> 0
            else -> {
                val offset = progression.coerceIn(0.0, 1.0) * sentences.sumOf { it.text.length }
                var end = 0
                sentences.indexOfFirst { end += it.text.length; end > offset }.takeIf { it >= 0 } ?: sentences.lastIndex
            }
        }
        return CarReadAloudChapter(href, sentences, index)
    }
    return null
}
