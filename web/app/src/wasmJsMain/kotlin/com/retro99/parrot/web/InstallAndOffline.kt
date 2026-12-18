@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.retro99.parrot.web

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.accentOnNavActive
import com.retro99.base.ui.compose.readableOnNavActive
import com.retro99.cloudaccount.domain.CloudBookStorage
import com.retro99.cloudaccount.ui.webOfflineText
import com.retro99.translations.StringRes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.await
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import resources.translations.web_offline_label
import resources.translations.web_offline_text
import resources.translations.web_online_again
import com.retro99.base.ui.compose.clipFill

/** What the browser says about installing the app and about its network (web-extras.mjs). */
private object Browser {
    var installOffered by mutableStateOf(false)
    var online by mutableStateOf(true)

    init {
        watchInstall { installOffered = it }
        watchOnline { online = it }
    }
}

// Right away, not in a dispatched coroutine: the browser shows its dialog only close to the click.
private fun CoroutineScope.installNow() = launch(start = CoroutineStart.UNDISPATCHED) { install().await<JsString>() }

/** Opens the browser's install dialog while it offers one; null otherwise. The footer and Settings > Help offer it. */
@Composable
fun rememberInstallApp(): (() -> Unit)? {
    val scope = rememberCoroutineScope()
    return if (Browser.installOffered) ({ scope.installNow() }) else null
}

/** The bar above the app while the browser has no network: what still works, what waits. */
@Composable
fun OfflineBar() {
    val online = Browser.online
    val label = stringResource(StringRes.web_offline_label)
    val bookStorage by koinInject<CloudBookStorage>().enabled.collectAsState()
    val text = stringResource(webOfflineText(bookStorage))
    val again = stringResource(StringRes.web_online_again)
    var told by remember { mutableStateOf(online) }
    // Spoken on a change only: the bar itself is not announced when it appears.
    LaunchedEffect(online) {
        if (online != told) announce(if (online) again else "$label. $text", urgent = false)
        told = online
    }
    if (online) return
    val colors = Ember.colors
    Row(
        Modifier.fillMaxWidth().background(colors.navActive).padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clipFill(accentOnNavActive(colors), CircleShape))
        Spacer(Modifier.size(8.dp))
        Text(label, style = Ember.type.label, color = readableOnNavActive(colors, colors.accentText))
        Spacer(Modifier.size(12.dp))
        Text(text, style = Ember.type.meta, color = readableOnNavActive(colors, colors.ink), modifier = Modifier.weight(1f, fill = false))
    }
}
