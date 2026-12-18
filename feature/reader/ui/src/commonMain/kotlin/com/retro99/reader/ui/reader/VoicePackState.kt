package com.retro99.reader.ui.reader

import com.retro99.base.bookLanguageCode
import com.retro99.base.languageDisplayName
import com.retro99.reader.ui.tts.SLOVENIAN_ARTUR_VOICE
import com.retro99.reader.ui.tts.SLOVENIAN_NATURAL_VOICE
import com.retro99.reader.ui.tts.isSupertonicLanguage
import com.retro99.reader.ui.tts.NeuralVoicePackage
import com.retro99.reader.ui.tts.TtsPreparationProgress
import com.retro99.reader.ui.tts.TtsVoice

/** What a natural-voice pack card shows. Every state applies to all voices of the pack at once. */
internal sealed interface PackUiState {

    data class NotDownloaded(val sizeMb: Int?) : PackUiState

    data class TermsRequired(val sizeMb: Int?) : PackUiState

    data class Downloading(
        val percent: Int?,
        val downloadedMb: Int?,
        val totalMb: Int?,
    ) : PackUiState

    data object Finishing : PackUiState

    data object Downloaded : PackUiState

    data class UpdateAvailable(val updateSizeMb: Int?) : PackUiState

    /** [noSpaceNeededMb] is set when the free-space check refused it: the free MB the pack needs. */
    data class Failed(val noSpaceNeededMb: Int? = null) : PackUiState

    data object Deleting : PackUiState
}

/** Voices can be picked and previewed only while the pack is installed and not changing. */
internal val PackUiState.areVoicesSelectable: Boolean
    get() = this is PackUiState.Downloaded || this is PackUiState.UpdateAvailable

@Suppress("LongParameterList")
internal fun derivePackState(
    voicePackage: NeuralVoicePackage,
    voices: List<TtsVoice>,
    preparingPackage: NeuralVoicePackage?,
    progress: TtsPreparationProgress?,
    failedPackage: NeuralVoicePackage?,
    deletingPackage: NeuralVoicePackage?,
    neededFreeBytes: Long? = null,
    hasAcceptedTerms: Boolean,
): PackUiState {
    val packageVoices = voices.filter { voice -> voice.neuralVoicePackage == voicePackage }
    val totalBytes = packageVoices.firstNotNullOfOrNull { voice -> voice.downloadSizeBytes }
    val sizeMb = totalBytes?.toNetworkMegabytes()
    val isDownloaded = voices.isNeuralVoicePackageDownloaded(voicePackage)
    return when {
        deletingPackage == voicePackage -> PackUiState.Deleting
        preparingPackage == voicePackage -> when (progress) {
            is TtsPreparationProgress.Downloading -> PackUiState.Downloading(
                percent = progress.percentage,
                downloadedMb = progress.downloadedBytes.toNetworkMegabytes(),
                totalMb = (progress.totalBytes ?: totalBytes)?.toNetworkMegabytes(),
            )
            else -> PackUiState.Finishing
        }
        failedPackage == voicePackage -> PackUiState.Failed(neededFreeBytes?.toNetworkMegabytes())
        isDownloaded && voices.isNeuralVoicePackageUpdateAvailable(voicePackage) ->
            PackUiState.UpdateAvailable(
                updateSizeMb = packageVoices
                    .firstNotNullOfOrNull { voice -> voice.updateSizeBytes }
                    ?.toNetworkMegabytes(),
            )
        isDownloaded -> PackUiState.Downloaded
        voicePackage == NeuralVoicePackage.SUPERTONIC && !hasAcceptedTerms ->
            PackUiState.TermsRequired(sizeMb)
        else -> PackUiState.NotDownloaded(sizeMb)
    }
}

/** A system voice with its position among the voices of the same region. */
internal data class SystemVoiceRow(val voice: TtsVoice, val number: Int)

/** The row's title: the voice's own name, else its number in the region ("Voice 2"). */
internal fun SystemVoiceRow.title(numbered: (Int) -> String): String =
    voice.ownName?.takeIf { name -> name.isNotBlank() } ?: numbered(number)

internal data class SystemRegionGroup(val regionLabel: String, val voices: List<SystemVoiceRow>)

/**
 * Groups voices by region (blank regions last). Voices keep a stable order and are numbered
 * within their region, because the engine only exposes technical ids as names.
 */
internal fun List<TtsVoice>.toRegionGroups(): List<SystemRegionGroup> =
    groupBy { voice -> voice.regionLabel }
        .entries
        .sortedWith(
            compareBy<Map.Entry<String, List<TtsVoice>>> { entry -> entry.key.isBlank() }
                .thenBy { entry -> entry.key },
        )
        .map { (region, regionVoices) ->
            SystemRegionGroup(
                regionLabel = region,
                voices = regionVoices
                    .sortedBy { voice -> voice.id }
                    .mapIndexed { index, voice -> SystemVoiceRow(voice, number = index + 1) },
            )
        }

/** BCP 47 tag or locale string reduced to its two-letter language ("sq-AL" → "sq", "fre" → "fr"). */
internal fun String.primaryLanguageCode(): String = bookLanguageCode(this).orEmpty()

/**
 * The language the system-voice list starts on: the book's, else the phone's, else English —
 * preferring the first of those that actually has voices, never an alphabetical first.
 */
internal fun defaultVoiceLanguage(
    availableCodes: Set<String>,
    bookLanguage: String?,
    phoneLanguage: String?,
): String {
    val candidates = listOfNotNull(
        bookLanguage?.primaryLanguageCode()?.takeIf { code -> code.isNotBlank() },
        phoneLanguage?.primaryLanguageCode()?.takeIf { code -> code.isNotBlank() },
        ENGLISH_LANGUAGE_CODE,
    )
    return candidates.firstOrNull { code -> code in availableCodes } ?: candidates.first()
}

internal const val ENGLISH_LANGUAGE_CODE = "en"

/** What the Natural voices section says under its header, by the language the sheet is about. */
internal enum class NaturalVoicesNote { Intro, BookLanguage, EnglishOnly, SlovenianArtur }

internal fun naturalVoicesNote(
    languageCode: String,
    slovenian: Boolean = SLOVENIAN_NATURAL_VOICE,
    artur: Boolean = SLOVENIAN_ARTUR_VOICE,
): NaturalVoicesNote = when {
    languageCode == ENGLISH_LANGUAGE_CODE -> NaturalVoicesNote.Intro
    // Supertonic does not speak Slovenian here, so artur is the only natural voice for it.
    languageCode == "sl" && artur && !slovenian -> NaturalVoicesNote.SlovenianArtur
    isSupertonicLanguage(languageCode, slovenian) -> NaturalVoicesNote.BookLanguage
    else -> NaturalVoicesNote.EnglishOnly
}

/** A language's name in the user's own language: the phone's own name for it, else the platform's ("sl" is Slovenian, not "SL"). */
internal fun voiceLanguageLabel(code: String, systemLabel: String?): String =
    systemLabel ?: languageDisplayName(code).takeIf { name -> name.isNotBlank() } ?: code.uppercase()

/**
 * The language under a voice card's name. A Supertonic voice is tagged "en" but speaks the book's
 * language when the pack has it, so a Slovenian book shows "Slovenian", not "en".
 */
internal fun voiceCardLanguage(voice: TtsVoice?, bookLanguage: String?, slovenian: Boolean = SLOVENIAN_NATURAL_VOICE): String? {
    if (voice == null) return null
    val code = bookLanguage?.primaryLanguageCode().orEmpty()
    val speaksBook = voice.neuralVoicePackage == NeuralVoicePackage.SUPERTONIC &&
        code != ENGLISH_LANGUAGE_CODE && isSupertonicLanguage(code, slovenian)
    return if (speaksBook) voiceLanguageLabel(code, systemLabel = null) else voice.locale
}

/** What an unavailable voice row says about its pack (QA-BUG-1187). */
internal enum class UnavailableRowLabel { NotDownloaded, Downloading, SettingUp }

internal val PackUiState.unavailableRowLabel: UnavailableRowLabel
    get() = when (this) {
        is PackUiState.Downloading -> UnavailableRowLabel.Downloading
        PackUiState.Finishing -> UnavailableRowLabel.SettingUp
        else -> UnavailableRowLabel.NotDownloaded
    }
