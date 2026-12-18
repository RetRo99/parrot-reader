package com.retro99.home.ui.you

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Sync
import resources.translations.cloud_account_title
import resources.translations.settings_sync_backup_subtitle
import androidx.compose.material.icons.outlined.AccountCircle
import resources.translations.sources_title
import resources.translations.sources_subtitle
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.retro99.base.ui.compose.Ember
import com.retro99.base.ui.compose.EmberChevron
import com.retro99.base.ui.compose.EmberGroupCard
import com.retro99.base.ui.compose.EmberRowDivider
import com.retro99.base.ui.compose.LocalListPaneSelection
import com.retro99.home.ui.navigation.ListDetail
import com.retro99.base.ui.compose.EmberSettingRow
import com.retro99.base.ui.compose.EmberTopBar
import com.retro99.base.ui.compose.LocalWindowWidthClass
import com.retro99.base.ui.compose.PageAddress
import com.retro99.base.ui.compose.WindowWidthClass
import com.retro99.base.ui.compose.centredMaxWidth
import com.retro99.base.ui.compose.contentMaxWidth
import com.retro99.base.ui.compose.siteLink
import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.stringResource
import resources.translations.app_settings_title
import resources.translations.home_tab_statistics
import resources.translations.home_tab_you
import resources.translations.you_settings_subtitle
import resources.translations.you_statistics_subtitle

/**
 * The You tab: the reader's own pages. Statistics and Settings open as pages inside it, so Back
 * comes back here. Accounts and sync connections have one home in Sync & sources.
 */
@Composable
fun YouScreen(
    onOpenStatistics: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenSources: () -> Unit = {},
    onOpenAccount: () -> Unit = {},
    accountStatus: String? = null,
    sourcesSummary: String? = null,
) {
    val wide = LocalWindowWidthClass.current != WindowWidthClass.Compact
    val open = LocalListPaneSelection.current
    Column(modifier.fillMaxSize().background(Ember.colors.bg).verticalScroll(rememberScrollState())) {
        EmberTopBar(stringResource(StringRes.home_tab_you))
        Column(if (wide) Modifier.centredMaxWidth(contentMaxWidth) else Modifier) {
            EmberGroupCard(Modifier.padding(top = 8.dp)) {
                EmberSettingRow(
                    title = stringResource(StringRes.cloud_account_title),
                    subtitle = accountStatus ?: stringResource(StringRes.settings_sync_backup_subtitle),
                    icon = Icons.Outlined.AccountCircle,
                    onClick = onOpenAccount,
                    selected = open == ListDetail.YOU_ACCOUNT,
                    modifier = Modifier.siteLink(PageAddress.CLOUD),
                    trailing = { EmberChevron() },
                )
                EmberRowDivider()
                EmberSettingRow(
                    title = stringResource(StringRes.sources_title),
                    subtitle = sourcesSummary ?: stringResource(StringRes.sources_subtitle),
                    icon = Icons.Outlined.Sync,
                    onClick = onOpenSources,
                    selected = open == ListDetail.YOU_SOURCES,
                    modifier = Modifier.siteLink(PageAddress.SERVERS),
                    trailing = { EmberChevron() },
                )
                EmberRowDivider()
                EmberSettingRow(
                    title = stringResource(StringRes.home_tab_statistics),
                    subtitle = stringResource(StringRes.you_statistics_subtitle),
                    icon = Icons.Outlined.BarChart,
                    onClick = onOpenStatistics,
                    selected = open == ListDetail.YOU_STATISTICS,
                    modifier = Modifier.siteLink(PageAddress.STATISTICS),
                    trailing = { EmberChevron() },
                )
                EmberRowDivider()
                EmberSettingRow(
                    title = stringResource(StringRes.app_settings_title),
                    subtitle = stringResource(StringRes.you_settings_subtitle),
                    icon = Icons.Outlined.Settings,
                    onClick = onOpenSettings,
                    selected = open == ListDetail.YOU_SETTINGS,
                    modifier = Modifier.siteLink("/settings"),
                    trailing = { EmberChevron() },
                )
            }
        }
    }
}
