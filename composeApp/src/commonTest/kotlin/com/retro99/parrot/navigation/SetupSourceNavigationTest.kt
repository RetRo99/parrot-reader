package com.retro99.parrot.navigation

import com.retro99.base.server.ServerType
import com.retro99.onboarding.domain.SetupSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

/** Picking a source on setup step 2 opens its screen over setup; Back returns to setup. Every setup source, not one. */
class SetupSourceNavigationTest {
    private val stack = listOf(RootDestination.Onboarding)

    @Test
    fun `setup stays under the source screen for every setup source`() = SetupSource.forSetup.forEach { source ->
        val opened = stack.openSetupSource(source)
        assertEquals(RootDestination.Onboarding, opened.first(), "$source: setup is kept")
        assertNotEquals(RootDestination.Home, opened.last(), "$source: Home is not opened")
        assertEquals(2, opened.size, "$source: one screen over setup")
    }

    @Test
    fun `back from every setup source returns to setup as it was`() = SetupSource.forSetup.forEach { source ->
        assertEquals(stack, stack.openSetupSource(source).closeSetupSource(), "$source")
    }

    @Test
    fun `with no setup under it there is nothing to return to`() = assertNull(listOf(RootDestination.Home).closeSetupSource())

    @Test
    fun `closing a source screen returns to setup however it was left`() = SetupSource.forSetup.forEach { source ->
        val state = RootNavigationState(backStack = stack.openSetupSource(source)).afterSetupSourceClosed()
        assertEquals(stack, state.backStack, "$source")
    }

    @Test
    fun `closing with no setup under the screen changes nothing`() {
        val state = RootNavigationState(backStack = listOf(RootDestination.Home))
        assertEquals(state, state.afterSetupSourceClosed())
    }

    @Test
    fun `a login reached another way is not a setup source`() = listOf(ServerType.Storyteller, ServerType.Audiobookshelf).forEach { type ->
        val other = listOf(RootDestination.Onboarding, RootDestination.Login(initial = false, entryPoint = "dock_connect_server", initialServerType = type))
        assertNull(other.closeSetupSource(), "$type")
        assertEquals(RootNavigationState(backStack = other), RootNavigationState(backStack = other).afterSetupSourceClosed(), "$type")
    }
}
