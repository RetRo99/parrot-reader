package com.retro99.reader.ui.reader.saved

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberBottomSheet
import com.retro99.base.ui.compose.EmberDialogSize
import com.retro99.base.ui.translate.TranslationFailure
import com.retro99.base.ui.translate.languageDisplayName
import com.retro99.saved.ui.dictionary.DictionaryPill
import com.retro99.saved.ui.selection.TranslationResultBlock
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.lookup_translate
import resources.translations.selection_menu_show_menu
import resources.translations.selection_menu_use_translation_app
import resources.translations.langmode_cancel
import resources.translations.langmode_download_mobile_body
import resources.translations.langmode_downloading_note
import resources.translations.reader_voices_mobile_data_download_now
import resources.translations.reader_voices_mobile_data_not_now
import resources.translations.langmode_close
import resources.translations.langmode_download
import resources.translations.langmode_download_body
import resources.translations.langmode_download_title
import resources.translations.langmode_downloading
import resources.translations.langmode_error_failed
import resources.translations.langmode_error_no_space
import resources.translations.langmode_error_offline
import resources.translations.langmode_error_unsupported
import resources.translations.langmode_no_book_language
import resources.translations.langmode_no_voice
import resources.translations.langmode_original
import resources.translations.langmode_play_original
import resources.translations.langmode_play_translation
import resources.translations.langmode_retry
import resources.translations.langmode_same_language
import resources.translations.langmode_sheet_title
import resources.translations.langmode_translating
import resources.translations.langmode_translation

/** The sentence, its translation, and a play button for each; or the download question, its progress, or a plain error. */
@Composable
fun SentenceSheet(
    state: SentenceSheetState,
    selectedText: Boolean = false,
    offerOutside: Boolean = false,
    onSaved: (SavedAction) -> Unit,
) {
    val close = { onSaved(SavedAction.SentenceClose) }
    EmberBottomSheet(close, dialogSize = EmberDialogSize.S) {
        Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp).verticalScroll(rememberScrollState())) {
            Text(stringResource(if (selectedText) StringRes.lookup_translate else StringRes.langmode_sheet_title), style = Ember.type.screenTitle, color = Ember.colors.ink,
                modifier = Modifier.semantics { heading() })
            val phase = state.phase
            if (phase is SentencePhase.Ready || phase is SentencePhase.Translating || phase is SentencePhase.Failed || phase is SentencePhase.NeedsDownload || phase is SentencePhase.Downloading) {
                TranslationResultBlock(stringResource(StringRes.langmode_original), state.original, playLabel = stringResource(StringRes.langmode_play_original),
                    canPlay = (phase as? SentencePhase.Ready)?.originalVoice == true) { onSaved(SavedAction.SentencePlayOriginal) }
            }
            if (selectedText) {
                DictionaryPill(stringResource(StringRes.selection_menu_show_menu), { onSaved(SavedAction.ShowSelectionMenu) }, Modifier.fillMaxWidth())
                if (offerOutside && (phase is SentencePhase.Failed || phase == SentencePhase.NoBookLanguage)) {
                    DictionaryPill(stringResource(StringRes.selection_menu_use_translation_app),
                        { onSaved(SavedAction.TranslateSelection) }, Modifier.fillMaxWidth())
                }
            }
            when (phase) {
                SentencePhase.Translating -> Status(stringResource(StringRes.langmode_translating))
                is SentencePhase.Ready -> {
                    TranslationResultBlock(stringResource(StringRes.langmode_translation, languageDisplayName(state.to)), phase.translation,
                        playLabel = stringResource(StringRes.langmode_play_translation), canPlay = phase.translationVoice) { onSaved(SavedAction.SentencePlayTranslation) }
                    if (!phase.translationVoice) Status(stringResource(StringRes.langmode_no_voice, languageDisplayName(state.to)))
                    Close(close)
                }
                is SentencePhase.NeedsDownload -> {
                    Text(stringResource(StringRes.langmode_download_title, phase.languages.joinToString(", ") { languageDisplayName(it) }),
                        color = Ember.colors.ink, fontSize = 17.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, modifier = Modifier.padding(top = 16.dp))
                    Status(stringResource(if (phase.metered) StringRes.langmode_download_mobile_body else StringRes.langmode_download_body, phase.sizeMb))
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        // On mobile data the default answer is to wait for Wi-Fi, as for a voice pack.
                        DictionaryPill(stringResource(if (phase.metered) StringRes.reader_voices_mobile_data_not_now else StringRes.langmode_cancel), close, Modifier.weight(1f))
                        DictionaryPill(stringResource(if (phase.metered) StringRes.reader_voices_mobile_data_download_now else StringRes.langmode_download), { onSaved(SavedAction.SentenceDownload) }, Modifier.weight(1f), tinted = true)
                    }
                }
                is SentencePhase.Downloading -> {
                    Status(stringResource(StringRes.langmode_downloading, languageDisplayName(phase.language)))
                    // ML Kit cannot stop a download once started, so there is no Cancel: it says so, and closing only hides the sheet.
                    Status(stringResource(StringRes.langmode_downloading_note))
                    Close(close)
                }
                is SentencePhase.Failed -> {
                    Status(stringResource(failureText(phase.reason)))
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DictionaryPill(stringResource(StringRes.langmode_close), close, Modifier.weight(1f))
                        if (phase.reason != TranslationFailure.Unsupported) {
                            DictionaryPill(stringResource(StringRes.langmode_retry), { onSaved(SavedAction.SentenceDownload) }, Modifier.weight(1f), tinted = true)
                        }
                    }
                }
                SentencePhase.NoBookLanguage -> { Status(stringResource(StringRes.langmode_no_book_language)); Close(close) }
                SentencePhase.SameLanguage -> { Status(stringResource(StringRes.langmode_same_language, languageDisplayName(state.to))); Close(close) }
            }
        }
    }
}

internal fun failureText(reason: TranslationFailure) = when (reason) {
    TranslationFailure.Offline -> StringRes.langmode_error_offline
    TranslationFailure.NoSpace -> StringRes.langmode_error_no_space
    TranslationFailure.Unsupported -> StringRes.langmode_error_unsupported
    TranslationFailure.Failed, TranslationFailure.ModelMissing -> StringRes.langmode_error_failed
}

@Composable
private fun Status(text: String) {
    Text(text, color = Ember.colors.ink2, fontSize = 15.sp, lineHeight = 21.sp,
        modifier = Modifier.padding(vertical = 12.dp).semantics { liveRegion = LiveRegionMode.Polite })
}

@Composable
private fun Close(onClick: () -> Unit) {
    DictionaryPill(stringResource(StringRes.langmode_close), onClick, Modifier.fillMaxWidth().padding(top = 8.dp))
}
