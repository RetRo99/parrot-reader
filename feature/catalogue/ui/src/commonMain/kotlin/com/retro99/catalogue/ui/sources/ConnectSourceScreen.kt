package com.retro99.catalogue.ui.sources

import com.retro99.base.ui.compose.CentredPage
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberEmptyState
import com.retro99.base.ui.compose.EmberTopBar
import com.retro99.base.ui.compose.LocalGuideEvents
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dns
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.connect_empty_message
import resources.translations.connect_empty_title
import resources.translations.connect_source_title
import resources.translations.connect_source_opds_title
import resources.translations.connect_source_opds_detail
import resources.translations.connect_source_abs_detail
import resources.translations.connect_source_webdav_detail
import resources.translations.connect_source_dropbox_detail

/** What Connect a source offers; each row says what it needs before anyone types. */
enum class ConnectSourceKind { Opds, Audiobookshelf, Storyteller, Webdav, Dropbox }

/** The rows, in order: WebDAV is left out where the platform has none (the web), Dropbox where it cannot sign in. */
fun connectSourceKinds(webdav: Boolean, dropbox: Boolean): List<ConnectSourceKind> = listOfNotNull(
    ConnectSourceKind.Audiobookshelf,
    ConnectSourceKind.Storyteller,
    ConnectSourceKind.Webdav.takeIf { webdav },
    ConnectSourceKind.Dropbox.takeIf { dropbox },
)

/** The row's initial. On the web a string resource reads empty until its file has loaded, so this must not assume a first letter. */
internal fun connectSourceMarker(title: String): String = title.firstOrNull()?.uppercase().orEmpty()

@Composable
fun ConnectSourceScreen(
    onBack: () -> Unit,
    onChoose: (ConnectSourceKind) -> Unit,
    webdav: Boolean,
    dropbox: Boolean,
    modifier: Modifier = Modifier,
    /** The form of this kind was just discarded: its row takes focus, so the person is back where they chose it (D10). */
    focusKind: ConnectSourceKind? = null,
    onFocusHandled: () -> Unit = {},
    /** How many libraries are connected; null while unknown. Zero shows the empty state, above zero the first-time guide's done line. */
    connectedCount: Int? = null,
) {
    val guide = LocalGuideEvents.current
    // "Connected" is a connect during this visit: the count rising from a known lower value, not a source that was already there.
    var lastCount by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(connectedCount) {
        if (connectedCountRose(lastCount, connectedCount)) guide.event("connected")
        if (connectedCount != null) lastCount = connectedCount
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(focusKind) {
        if (focusKind == null) return@LaunchedEffect
        runCatching { focus.requestFocus() }
        onFocusHandled()
    }
    CentredPage {
        Column(modifier.fillMaxSize().background(Ember.colors.bg)) {
            EmberTopBar(title = stringResource(StringRes.connect_source_title), onBack = onBack)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).readingColumn().padding(horizontal = 22.dp)) {
                Spacer(Modifier.height(8.dp))
                if (connectedCount == 0) {
                    EmberEmptyState(
                        title = stringResource(StringRes.connect_empty_title),
                        message = stringResource(StringRes.connect_empty_message),
                        icon = Icons.Outlined.Dns,
                        modifier = Modifier.padding(bottom = 16.dp),
                    )
                }
                if (connectedCount != null && connectedCount > 0) guide.HintSlot("cn-done")
                CatalogueCard {
                    connectSourceKinds(webdav, dropbox).forEachIndexed { index, kind ->
                        if (index > 0) EmberDivider()
                        val title = when (kind) {
                            ConnectSourceKind.Opds -> stringResource(StringRes.connect_source_opds_title)
                            ConnectSourceKind.Audiobookshelf -> "Audiobookshelf"
                            ConnectSourceKind.Storyteller -> "Storyteller"
                            ConnectSourceKind.Webdav -> "WebDAV"
                            ConnectSourceKind.Dropbox -> "Dropbox"
                        }
                        ClickableCatalogueRow(
                            title = title,
                            subtitle = stringResource(
                                when (kind) {
                                    ConnectSourceKind.Opds -> StringRes.connect_source_opds_detail
                                    ConnectSourceKind.Audiobookshelf, ConnectSourceKind.Storyteller -> StringRes.connect_source_abs_detail
                                    ConnectSourceKind.Webdav -> StringRes.connect_source_webdav_detail
                                    ConnectSourceKind.Dropbox -> StringRes.connect_source_dropbox_detail
                                },
                            ),
                            marker = connectSourceMarker(title),
                            onClick = { onChoose(kind) },
                            modifier = if (kind == focusKind) Modifier.focusRequester(focus) else Modifier,
                        )
                    }
                }
                Spacer(Modifier.height(36.dp))
            }
        }
    }
}

/** True when the connected count went up from a known lower value. */
fun connectedCountRose(previous: Int?, now: Int?): Boolean = previous != null && now != null && now > previous
