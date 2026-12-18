package com.retro99.parrot.navigation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CloudPagesBackStackTest {
    private val welcome = RootDestination.Login(initial = true)
    private val cloud = RootDestination.CloudAccount(createAccount = false)

    @Test
    fun back_from_prepared_audio_returns_to_parrot_cloud() {
        assertEquals(listOf(welcome, cloud), listOf(welcome, cloud, RootDestination.CloudPreparedAudio).backFromCloudPage())
    }

    @Test
    fun back_from_parrot_cloud_returns_to_welcome() {
        assertEquals(listOf(welcome), listOf(welcome, cloud).backFromCloudPage())
    }

    @Test
    fun a_lone_page_has_nowhere_to_go_back_to() {
        assertNull(listOf<RootDestination>(cloud).backFromCloudPage())
        assertNull(listOf<RootDestination>(RootDestination.Home).backFromCloudPage())
    }

    @Test
    fun back_from_an_onboarding_tip_returns_to_home() {
        val tip = RootDestination.OnboardingTip("notes")
        assertEquals(listOf<RootDestination>(RootDestination.Home), listOf(RootDestination.Home, tip).backFromCloudPage())
    }

    @Test
    fun back_from_parrot_cloud_opened_by_a_tip_returns_to_the_tip() {
        val tip = RootDestination.OnboardingTip("cloud")
        assertEquals(listOf(RootDestination.Home, tip), listOf(RootDestination.Home, tip, cloud).backFromCloudPage())
    }
}
