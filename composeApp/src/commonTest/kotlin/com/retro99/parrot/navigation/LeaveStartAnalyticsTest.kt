package com.retro99.parrot.navigation

import com.retro99.analytics.testing.RecordingAnalytics
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LeaveStartAnalyticsTest {
    private val welcome = RootDestination.Login(initial = true)

    @Test
    fun `launch route screen names onboarding when it opens`() {
        assertEquals("onboarding", launchRouteScreen(onboarding = true))
        assertEquals("home", launchRouteScreen(onboarding = false))
    }

    @Test
    fun `a launch never opens the old sign-in welcome`() {
        // Setup takes a new install; every install setup does not take opens the library, even with nothing in it (QA-BUG-NEW-old-welcome-1).
        assertEquals(RootDestination.Onboarding, launchDestination(onboarding = true))
        assertEquals(RootDestination.Home, launchDestination(onboarding = false))
    }

    @Test
    fun `signing in from welcome sends welcome_action_completed sign_in`() {
        val a = RecordingAnalytics()
        logLeftStartByCloudAuth(a, listOf(welcome, RootDestination.CloudAccount(createAccount = false)))
        assertEquals(listOf("welcome_action_completed"), a.events.map { it.name })
        assertEquals(mapOf("screen" to "welcome", "action" to "sign_in", "outcome" to "succeeded"), a.events.single().parameters)
    }

    @Test
    fun `creating an account from welcome sends create_account`() {
        val a = RecordingAnalytics()
        logLeftStartByCloudAuth(a, listOf(welcome, RootDestination.CloudAccount(createAccount = true)))
        assertEquals("create_account", a.events.single().parameters["action"])
    }

    @Test
    fun `signing in from onboarding sends one onboarding_finish signed_in and no welcome event`() {
        val a = RecordingAnalytics()
        logLeftStartByCloudAuth(a, listOf(RootDestination.Onboarding, RootDestination.CloudAccount(createAccount = false)))
        assertEquals(listOf("onboarding_finish"), a.events.map { it.name })
        assertEquals("signed_in", a.events.single().parameters["exit"])
    }

    @Test
    fun `signing in from anywhere else sends nothing`() {
        val a = RecordingAnalytics()
        logLeftStartByCloudAuth(a, listOf(RootDestination.Home, RootDestination.CloudAccount(createAccount = false)))
        assertTrue(a.events.isEmpty())
    }
}
