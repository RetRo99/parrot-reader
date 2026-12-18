package com.retro99.reader.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberButton
import com.retro99.base.ui.compose.EmberButtonStyle
import com.retro99.base.ui.replay.noSessionReplay
import com.retro99.translations.StringRes
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import resources.translations.general_back
import resources.translations.positions_loading
import resources.translations.reader_still_opening

/** The book information stays in place if opening takes long enough to show a status. */
@Composable
fun ReaderOpening(
    title: String = "",
    author: String = "",
    onBack: (() -> Unit)? = null,
) {
    val stillOpening by produceState(false) {
        delay(1_000)
        value = true
    }
    val loading = stringResource(StringRes.positions_loading)
    val secondaryInk = if (Ember.style.isEink) Ember.colors.ink else Ember.colors.ink2

    Column(
        Modifier.fillMaxSize().background(Ember.colors.bg)
            // While the navigator attaches, taps outside Back belong to this screen.
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent().changes.forEach { it.consume() }
                }
            }
            .safeDrawingPadding()
            .semantics { paneTitle = loading },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 16.dp, top = 8.dp)) {
            if (onBack != null) {
                EmberButton(
                    text = stringResource(StringRes.general_back),
                    onClick = onBack,
                    style = EmberButtonStyle.Text,
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    contentColor = Ember.colors.ink,
                )
            }
        }

        Box(
            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp),
            contentAlignment = BiasAlignment(0f, -0.6f),
        ) {
            if (title.isNotBlank()) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        title, Modifier.semantics { heading() },
                        style = Ember.type.screenTitle, color = Ember.colors.ink,
                        textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    if (author.isNotBlank()) {
                        Text(
                            author, style = Ember.type.meta, color = secondaryInk,
                            textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        // Reserve the footer's space from the start so the delayed status cannot move the title.
        Text(
            stringResource(StringRes.reader_still_opening),
            Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 24.dp).then(
                if (stillOpening) Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                else Modifier.alpha(0f).noSessionReplay().clearAndSetSemantics {},
            ),
            style = Ember.type.meta, color = secondaryInk, textAlign = TextAlign.Center,
        )
    }
}
