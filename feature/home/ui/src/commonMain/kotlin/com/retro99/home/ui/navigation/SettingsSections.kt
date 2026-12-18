package com.retro99.home.ui.navigation

import com.retro99.base.ui.compose.PageAddress
import com.retro99.translations.StringRes
import kotlinx.serialization.Serializable
import org.jetbrains.compose.resources.StringResource
import resources.translations.app_settings_reader_settings
import resources.translations.web_site_privacy
import resources.translations.sources_title
import resources.translations.cloud_account_title
import resources.translations.kosync_title
import resources.translations.parrot_cloud_storage_prepared_audio
import resources.translations.recap_settings_title
import resources.translations.settings_diagnostics_title
import resources.translations.settings_hardcover_title
import resources.translations.settings_readwise_title
import resources.translations.settings_section_appearance
import resources.translations.settings_section_help
import resources.translations.settings_section_library_sync
import resources.translations.settings_section_profile
import resources.translations.settings_section_reading

/** The sections of Settings, in list order (design/WEB_WIDE_LAYOUTS_DESIGN.md §1). */
@Serializable
enum class SettingsSection(val path: String, val titleRes: StringResource) {
    Profile("profile", StringRes.settings_section_profile),
    Appearance("appearance", StringRes.settings_section_appearance),
    Reading("reading", StringRes.settings_section_reading),
    Library("library", StringRes.settings_section_library_sync),
    Privacy("privacy", StringRes.web_site_privacy),
    Help("help", StringRes.settings_section_help),
}

private const val SETTINGS_ADDRESS = "/settings"
private const val RECAP_SETTINGS_ADDRESS = "/settings/recaps"
private const val READWISE_ADDRESS = "/settings/readwise"
private const val HARDCOVER_ADDRESS = "/settings/hardcover"
private const val KOSYNC_ADDRESS = "/settings/koreader-sync"
private const val CLOUD_PREPARED_AUDIO_ADDRESS = "${PageAddress.CLOUD}/prepared-audio"

/** A Settings page's address: a section's, or a subscreen's own; null for any other page. */
fun HomeDestination.settingsAddress(): String? = when (this) {
    HomeDestination.AppSettings -> SETTINGS_ADDRESS
    is HomeDestination.SettingsSectionPage -> "$SETTINGS_ADDRESS/${section.path}"
    HomeDestination.Settings -> PageAddress.READER_SETTINGS
    HomeDestination.ServerManagement -> PageAddress.SERVERS
    HomeDestination.SyncAndBackup -> PageAddress.CLOUD
    HomeDestination.Diagnostics -> PageAddress.DIAGNOSTICS
    HomeDestination.RecapSettings -> RECAP_SETTINGS_ADDRESS
    HomeDestination.Readwise -> READWISE_ADDRESS
    HomeDestination.KosyncSync -> KOSYNC_ADDRESS
    HomeDestination.Hardcover -> HARDCOVER_ADDRESS
    HomeDestination.CloudPreparedAudio -> CLOUD_PREPARED_AUDIO_ADDRESS
    else -> null
}

private val settingsPages: List<HomeDestination> = listOf(
    HomeDestination.AppSettings, HomeDestination.Settings, HomeDestination.ServerManagement,
    HomeDestination.SyncAndBackup, HomeDestination.Diagnostics, HomeDestination.RecapSettings, HomeDestination.Readwise,
    HomeDestination.KosyncSync, HomeDestination.Hardcover, HomeDestination.CloudPreparedAudio,
) + SettingsSection.entries.map(HomeDestination::SettingsSectionPage)

/** The Settings page at [address] ("/settings/reading"), or null. */
fun settingsDestinationAt(address: String): HomeDestination? =
    settingsPages.firstOrNull { it.settingsAddress() == address }

/** The section the Settings list selects on this page: a subscreen selects its parent; null outside Settings. */
val HomeDestination.settingsSection: SettingsSection?
    get() = when (this) {
        HomeDestination.AppSettings -> SettingsSection.Profile
        is HomeDestination.SettingsSectionPage -> section
        HomeDestination.Settings, HomeDestination.RecapSettings -> SettingsSection.Reading
        HomeDestination.ServerManagement, HomeDestination.SyncAndBackup, HomeDestination.Readwise,
        HomeDestination.KosyncSync, HomeDestination.Hardcover, HomeDestination.CloudPreparedAudio,
        -> SettingsSection.Library
        HomeDestination.Diagnostics -> SettingsSection.Help
        else -> null
    }

/** The pane's heading on wide web, and the first part of the page title. */
val HomeDestination.settingsTitleRes: StringResource?
    get() = when (this) {
        HomeDestination.Settings -> StringRes.app_settings_reader_settings
        HomeDestination.ServerManagement -> StringRes.sources_title
        HomeDestination.SyncAndBackup -> StringRes.cloud_account_title
        HomeDestination.Diagnostics -> StringRes.settings_diagnostics_title
        HomeDestination.RecapSettings -> StringRes.recap_settings_title
        HomeDestination.Readwise -> StringRes.settings_readwise_title
        HomeDestination.KosyncSync -> StringRes.kosync_title
        HomeDestination.Hardcover -> StringRes.settings_hardcover_title
        HomeDestination.CloudPreparedAudio -> StringRes.parrot_cloud_storage_prepared_audio
        else -> settingsSection?.titleRes
    }

internal val HomeDestination.isSyncSourceDetail: Boolean
    get() = this == HomeDestination.SyncAndBackup || this == HomeDestination.Readwise ||
        this == HomeDestination.KosyncSync || this == HomeDestination.Hardcover
