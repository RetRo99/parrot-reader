package com.retro99.parrot.navigation

import kotlin.test.Test
import kotlin.test.assertEquals

class ServerAlreadyAddedBackStackTest {
    @Test
    fun add_server_from_settings_returns_to_the_home_under_it() {
        val fromSettings = listOf(RootDestination.Home, RootDestination.Login(initial = false))
        assertEquals(listOf(RootDestination.Home), fromSettings.backToHome())
    }

    @Test
    fun first_run_welcome_is_replaced_by_home() {
        assertEquals(listOf(RootDestination.Home), listOf(RootDestination.Login(initial = true)).backToHome())
    }
}
