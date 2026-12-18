package com.retro99.home.ui.you

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import com.retro99.base.server.isCatalogue
import com.retro99.base.ui.compose.resolve
import com.retro99.server.api.CatalogueAccessProvider
import com.retro99.server.api.ServerAccessState
import com.retro99.server.api.ServerAuthState
import com.retro99.server.api.ServerRegistry
import com.retro99.base.server.ServerType
import com.retro99.settings.ui.hardcover.HardcoverRowStatus
import com.retro99.settings.ui.hardcover.rememberHardcoverRowStatus
import com.retro99.settings.ui.sources.SourceState
import com.retro99.settings.ui.sources.sourceStatusLine
import com.retro99.translations.StringRes
import com.retro99.translations.PluralRes
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import resources.translations.*

internal data class NamedConnection(val name: String, val state: SourceState)

internal data class ConnectionSummary(
    val problem: NamedConnection?,
    val connected: List<String>,
)

internal fun connectionSummary(cloud: NamedConnection, other: List<NamedConnection>): ConnectionSummary {
    val problem = (listOf(cloud) + other).firstOrNull { it.state == SourceState.Failed || it.state == SourceState.Offline }
    val candidates = if (problem == null) other else listOf(cloud) + other
    return ConnectionSummary(problem, candidates.filter { it.state == SourceState.Connected || it.state == SourceState.Syncing }.map { it.name })
}

@Composable
internal fun rememberCloudAccountStatus(): String {
    val cloud = checkNotNull(rememberIntegrationSource("cloud"))
    return sourceStatusLine(cloud.state, Unit, cloud.identity).headline.resolve()
}

@Composable
internal fun rememberConnectionsSummary(): String {
    val cloud = NamedConnection(stringResource(StringRes.cloud_account_title), checkNotNull(rememberIntegrationSource("cloud")).state)
    val kosync = NamedConnection(stringResource(StringRes.kosync_title), checkNotNull(rememberIntegrationSource("koreader")).state)
    val readwise = NamedConnection(stringResource(StringRes.settings_readwise_title), checkNotNull(rememberIntegrationSource("readwise")).state)
    val hardcover = NamedConnection(
        stringResource(StringRes.settings_hardcover_title),
        rememberHardcoverRowStatus().summaryState(),
    )
    val registry = koinInject<ServerRegistry>()
    val servers by remember(registry) { registry.observeAllServers() }.collectAsState(emptyList())
    val auth by remember(registry) { registry.observeAllAuthStates() }.collectAsState(emptyMap())
    val libraries = servers.filter { it.type != ServerType.ParrotCloud && it.type != ServerType.Kosync && it.type != ServerType.Local && !it.type.isCatalogue }
        .map { server ->
            NamedConnection(server.name, when (auth[server.id]) {
                is ServerAuthState.Authenticated -> SourceState.Connected
                is ServerAuthState.AuthenticationFailed, is ServerAuthState.TokenExpired -> SourceState.Failed
                else -> SourceState.SignedOut
            })
        }
    val catalogueAccess = koinInject<CatalogueAccessProvider>()
    val catalogues by remember(catalogueAccess) { catalogueAccess.observeSources() }.collectAsState(emptyList())
    val catalogueConnections = catalogues.filter { it.hasSavedAccount }.map { NamedConnection(it.config.name,
        if (it.status.access is ServerAccessState.SignedIn) SourceState.Connected else SourceState.Failed,
    ) }

    val (problem, connected) = connectionSummary(cloud, listOf(kosync, readwise, hardcover) + libraries + catalogueConnections)
    val headline = problem ?: cloud
    val status = sourceStatusLine(headline.state, Unit).headline.resolve()
    val tail = when {
        problem != null -> pluralStringResource(PluralRes.settings_sources_connected_count, connected.size, connected.size)
        connected.isEmpty() -> stringResource(StringRes.settings_sources_none_connected)
        connected.size == 1 -> stringResource(StringRes.settings_sources_one_connected, connected[0])
        connected.size == 2 -> stringResource(StringRes.settings_sources_two_connected, connected[0], connected[1])
        else -> pluralStringResource(PluralRes.settings_sources_more_connected, connected.size, connected.size)
    }
    return stringResource(StringRes.settings_sources_overview, headline.name, status, tail)
}

internal fun HardcoverRowStatus.summaryState(): SourceState = when (this) {
    HardcoverRowStatus.NotConnected -> SourceState.NotSetUp
    HardcoverRowStatus.Connected -> SourceState.Connected
    HardcoverRowStatus.Off -> SourceState.Off
    HardcoverRowStatus.NotSending -> SourceState.Failed
}

@Composable
internal fun rememberKeptIntegrations(): List<String> {
    val readwise = rememberIntegrationSource("readwise")?.state
    val hardcover = rememberHardcoverRowStatus()
    return buildList {
        if (readwise != null && readwise !in listOf(SourceState.NotSetUp, SourceState.SignedOut, SourceState.Loading)) {
            add(stringResource(StringRes.settings_readwise_title))
        }
        if (hardcover == HardcoverRowStatus.Connected) add(stringResource(StringRes.settings_hardcover_title))
    }
}
