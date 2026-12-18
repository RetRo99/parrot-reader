package com.retro99.reader.ui.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.formatByteSize
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import resources.translations.Res
import resources.translations.reader_tts_prepared_dropbox_card_body
import resources.translations.reader_tts_prepared_dropbox_card_body_unnamed
import resources.translations.reader_tts_prepared_dropbox_card_done
import resources.translations.reader_tts_prepared_dropbox_card_download
import resources.translations.reader_tts_prepared_dropbox_card_no_space
import resources.translations.reader_tts_prepared_dropbox_card_not_checked
import resources.translations.reader_tts_prepared_dropbox_card_offline
import resources.translations.reader_tts_prepared_dropbox_card_other_voice
import resources.translations.reader_tts_prepared_dropbox_card_partial
import resources.translations.reader_tts_prepared_dropbox_card_progress
import resources.translations.reader_tts_prepared_dropbox_card_title
import resources.translations.reader_tts_prepared_dropbox_offer_allow_write
import resources.translations.reader_tts_prepared_dropbox_offer_body
import resources.translations.reader_tts_prepared_dropbox_offer_not_now
import resources.translations.reader_tts_prepared_dropbox_offer_title
import resources.translations.reader_tts_prepared_dropbox_offer_turn_on

/**
 * Places A and B of the Dropbox plan, in the read-aloud card: the offer to share prepared audio (Text and text buttons, as
 * the one-time "will now prepare" line) and the card for audio another device left in Dropbox. Progress is words, not an
 * animation, so a slow e-ink screen reads it.
 */
@Composable
internal fun DropboxSheetBlocks(sheet: DropboxSheetUi, isEink: Boolean, actions: AudioSheetActions) {
    sheet.offer?.let { offer ->
        Divider(isEink)
        DropboxOffer(offer, actions)
    }
    sheet.card?.let { card ->
        Divider(isEink)
        DropboxCard(card, actions)
    }
}

@Composable
private fun DropboxOffer(offer: DropboxShareOfferUi, actions: AudioSheetActions) {
    val colors = Ember.colors
    Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp)) {
        Text(stringResource(StringRes.reader_tts_prepared_dropbox_offer_title), color = colors.ink, fontSize = 15.sp)
        Text(stringResource(StringRes.reader_tts_prepared_dropbox_offer_body), color = colors.ink2, fontSize = 14.sp)
        Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            EmberButton(stringResource(StringRes.reader_tts_prepared_dropbox_offer_not_now), actions.onDismissDropboxOffer, style = EmberButtonStyle.Text)
            EmberButton(
                stringResource(
                    if (offer.action == DropboxShareAction.AllowWrite) StringRes.reader_tts_prepared_dropbox_offer_allow_write
                    else StringRes.reader_tts_prepared_dropbox_offer_turn_on,
                ),
                actions.onTurnOnDropbox,
                style = EmberButtonStyle.Text,
            )
        }
    }
}

@Composable
private fun DropboxCard(card: DropboxBookCardUi, actions: AudioSheetActions) {
    val colors = Ember.colors
    Column(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(stringResource(StringRes.reader_tts_prepared_dropbox_card_title), color = colors.ink, fontSize = 15.sp)
        card.body?.takeIf { !card.allDone && card.progress == null }?.let { body ->
            Text(
                if (body.voiceLabel.isNullOrBlank()) {
                    pluralStringResource(Res.plurals.reader_tts_prepared_dropbox_card_body_unnamed, body.chapters, body.chapters, formatByteSize(body.totalBytes))
                } else {
                    pluralStringResource(Res.plurals.reader_tts_prepared_dropbox_card_body, body.chapters, body.chapters, formatByteSize(body.totalBytes), body.voiceLabel)
                },
                color = colors.ink2, fontSize = 14.sp,
            )
        }
        card.progress?.let { (at, of) ->
            Text(stringResource(StringRes.reader_tts_prepared_dropbox_card_progress, at, of), color = colors.ink2, fontSize = 14.sp)
        }
        if (card.allDone) Text(stringResource(StringRes.reader_tts_prepared_dropbox_card_done), color = colors.ink2, fontSize = 14.sp)
        card.partial?.let { (match, all) ->
            Text(stringResource(StringRes.reader_tts_prepared_dropbox_card_partial, match, all), color = colors.ink2, fontSize = 14.sp)
        }
        card.noSpace?.let { (needed, free) ->
            Text(stringResource(StringRes.reader_tts_prepared_dropbox_card_no_space, formatByteSize(needed), formatByteSize(free)), color = colors.ink, fontSize = 14.sp)
        }
        card.otherVoices.forEach { other ->
            Text(
                pluralStringResource(Res.plurals.reader_tts_prepared_dropbox_card_other_voice, other.chapters, other.voiceLabel.orEmpty(), other.chapters),
                color = colors.ink2, fontSize = 14.sp,
            )
        }
        if (card.offline) {
            Text(stringResource(StringRes.reader_tts_prepared_dropbox_card_offline), color = colors.ink, fontSize = 14.sp)
        } else if (card.notChecked) {
            Text(stringResource(StringRes.reader_tts_prepared_dropbox_card_not_checked), color = colors.ink2, fontSize = 14.sp)
        }
        if (card.body != null && !card.allDone && card.progress == null) {
            Row(Modifier.align(Alignment.End)) {
                EmberButton(
                    stringResource(StringRes.reader_tts_prepared_dropbox_card_download),
                    actions.onDownloadDropboxAudio,
                    style = EmberButtonStyle.Text,
                    enabled = card.canDownload,
                )
            }
        }
    }
}
