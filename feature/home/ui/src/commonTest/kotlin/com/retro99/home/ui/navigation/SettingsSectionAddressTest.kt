package com.retro99.home.ui.navigation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** design/WEB_WIDE_LAYOUTS_DESIGN.md §1 "Addresses": every Settings page has one, and selects its section. */
class SettingsSectionAddressTest {
    private val expected = mapOf(
        HomeDestination.AppSettings to ("/settings" to SettingsSection.Profile),
        HomeDestination.SettingsSectionPage(SettingsSection.Profile) to ("/settings/profile" to SettingsSection.Profile),
        HomeDestination.SettingsSectionPage(SettingsSection.Appearance) to ("/settings/appearance" to SettingsSection.Appearance),
        HomeDestination.SettingsSectionPage(SettingsSection.Reading) to ("/settings/reading" to SettingsSection.Reading),
        HomeDestination.SettingsSectionPage(SettingsSection.Library) to ("/settings/library" to SettingsSection.Library),
        HomeDestination.SettingsSectionPage(SettingsSection.Privacy) to ("/settings/privacy" to SettingsSection.Privacy),
        HomeDestination.SettingsSectionPage(SettingsSection.Help) to ("/settings/help" to SettingsSection.Help),
        HomeDestination.Settings to ("/settings/reader" to SettingsSection.Reading),
        HomeDestination.RecapSettings to ("/settings/recaps" to SettingsSection.Reading),
        HomeDestination.ServerManagement to ("/settings/servers" to SettingsSection.Library),
        HomeDestination.SyncAndBackup to ("/settings/cloud" to SettingsSection.Library),
        HomeDestination.Diagnostics to ("/settings/diagnostics" to SettingsSection.Help),
    )

    @Test fun each_page_builds_its_address_and_selects_its_section() {
        expected.forEach { (page, addressAndSection) ->
            assertEquals(addressAndSection.first, page.settingsAddress(), "$page")
            assertEquals(addressAndSection.second, page.settingsSection, "$page")
        }
    }

    @Test fun each_address_parses_back_to_its_page() {
        expected.forEach { (page, addressAndSection) ->
            assertEquals(page, settingsDestinationAt(addressAndSection.first), addressAndSection.first)
        }
    }

    @Test fun other_addresses_and_pages_are_not_settings() {
        listOf("/settings/", "/settings/nope", "/settings/reading/x", "/library", "settings/reading").forEach {
            assertNull(settingsDestinationAt(it), it)
        }
        assertNull(HomeDestination.BooksList.settingsAddress())
        assertNull(HomeDestination.Statistics.settingsSection)
    }
}
