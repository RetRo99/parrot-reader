package com.retro99.onboarding.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class MaskKeyNamesTest {
    @Test
    fun `profile ids in key names are masked`() {
        assertEquals(
            listOf("ThemeMode", "user_*_Readwise", "user_*_RegisteredServers"),
            maskKeyNames(setOf("user_8f3a-77_Readwise", "user_default_RegisteredServers", "ThemeMode")),
        )
    }

    @Test
    fun `cloud and sync keys lose their ids`() {
        assertEquals(
            listOf("cloud_reauthentication_account_*", "cloud_session_*", "cloud_session_account_*", "sync_cursor_*"),
            maskKeyNames(setOf("cloud_session_account_p1", "cloud_session_p1_u9", "cloud_reauthentication_account_p1", "sync_cursor_p1_u9")),
        )
    }

    @Test
    fun `no id survives in the output`() {
        val out = maskKeyNames(setOf("user_secret-id_Key", "cloud_session_secret-id_user-1")).joinToString()
        assertEquals(false, "secret-id" in out || "user-1" in out)
    }

    @Test
    fun `an id behind any other prefix is masked`() {
        assertEquals(
            listOf(
                "BookLanguageMode_*", "CastEnabled:*", "SyncedDefinitionsSeen:*", "app_preference_sync_started_*_*",
                "pending_cloud_authentication_*", "pending_cloud_terms_acceptance_*",
            ),
            maskKeyNames(
                setOf(
                    "SyncedDefinitionsSeen:p-8f3a", "CastEnabled:abc-12", "app_preference_sync_started_p1_u-9",
                    "pending_cloud_authentication_p1", "pending_cloud_terms_acceptance_p-7", "BookLanguageMode_b-42",
                ),
            ),
        )
        assertEquals(listOf("someone_*"), maskKeyNames(setOf("someone_a@b.example")))
    }

    @Test
    fun `plain key names and the web prefix stay readable`() {
        assertEquals(
            listOf("ActiveProfileId", "app_preference_sync_provenance", "parrot.sealed.v1:user_*_RegisteredServers"),
            maskKeyNames(setOf("ActiveProfileId", "app_preference_sync_provenance", "parrot.sealed.v1:user_default_RegisteredServers")),
        )
    }
}
