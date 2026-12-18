package com.retro99.reader.ui.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberBottomSheet
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.reader_artur_offer_body
import resources.translations.reader_artur_offer_body_no_size
import resources.translations.reader_artur_offer_decline
import resources.translations.reader_artur_offer_download
import resources.translations.reader_artur_offer_hint
import resources.translations.reader_artur_offer_title

/**
 * The one-time offer of the Slovenian voice when a Slovenian book is opened and artur is not installed. The size is
 * shown before anything downloads; either button ends the offer for this language, a scrim tap or back press does not.
 */
@Composable
internal fun ArturOfferSheet(
    offer: ArturOffer,
    onDownload: () -> Unit,
    onDecline: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = Ember.colors
    EmberBottomSheet(onDismiss = onDismiss) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(StringRes.reader_artur_offer_title),
                style = Ember.type.screenTitle.copy(fontSize = 24.sp),
                color = colors.ink,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                if (offer.sizeMb != null) {
                    stringResource(StringRes.reader_artur_offer_body, offer.sizeMb)
                } else {
                    stringResource(StringRes.reader_artur_offer_body_no_size)
                },
                color = colors.ink2,
                fontSize = 15.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                EmberButton(stringResource(StringRes.reader_artur_offer_decline), onDecline, style = EmberButtonStyle.Outline, compact = true)
                EmberButton(
                    text = stringResource(StringRes.reader_artur_offer_download),
                    onClick = onDownload,
                    modifier = Modifier.weight(1f),
                    compact = true,
                )
            }
            Text(
                stringResource(StringRes.reader_artur_offer_hint),
                color = colors.ink2,
                fontSize = 13.sp,
                modifier = Modifier.padding(bottom = 16.dp),
            )
        }
    }
}
