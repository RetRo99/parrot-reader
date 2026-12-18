package com.retro99.login.ui.login

import com.retro99.base.server.ServerType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AddressCheckTest {

    @Test
    fun `only unreachable and unsupported checks are failures`() {
        assertFalse(AddressCheck.Idle.isFailure)
        assertFalse(AddressCheck.Checking.isFailure)
        assertFalse(
            AddressCheck.Found(
                serverType = ServerType.Storyteller,
                host = "host",
                switched = false,
                supportsBrowserSignIn = false,
            ).isFailure,
        )
        assertTrue(AddressCheck.Unreachable("host").isFailure)
        assertTrue(AddressCheck.NotSupported.isFailure)
    }

    private fun found(serverType: ServerType = ServerType.Storyteller, sso: Boolean = false) = AddressCheck.Found(
        serverType = serverType,
        host = "host",
        switched = false,
        supportsBrowserSignIn = sso,
    )

    @Test
    fun `single sign-on is a button in the apps and a note on the web`() {
        val sso = LoginViewState(addressCheck = found(sso = true))
        assertEquals(BrowserSignInRow.Button, sso.browserSignInRow(onWeb = false))
        assertEquals(BrowserSignInRow.AppsOnlyNote, sso.browserSignInRow(onWeb = true))
        val none = LoginViewState(addressCheck = found(sso = false))
        assertEquals(BrowserSignInRow.None, none.browserSignInRow(onWeb = false))
        assertEquals(BrowserSignInRow.None, none.browserSignInRow(onWeb = true))
        assertEquals(BrowserSignInRow.None, LoginViewState().browserSignInRow(onWeb = true))
    }

    @Test
    fun `the connector note shows for Storyteller until the server is found`() {
        val fresh = LoginViewState(selectedServerType = ServerType.Storyteller)
        assertFalse(fresh.showsStorytellerConnectorNote(needsConnector = true))
        assertTrue(fresh.copy(addressCheck = AddressCheck.Unreachable("host")).showsStorytellerConnectorNote(needsConnector = true))
        val idle = fresh.copy(isServerTypeChosen = true)
        assertTrue(idle.showsStorytellerConnectorNote(needsConnector = true))
        assertTrue(idle.copy(addressCheck = AddressCheck.Unreachable("host")).showsStorytellerConnectorNote(needsConnector = true))
        assertTrue(idle.copy(unreachableOnSignIn = "host").showsStorytellerConnectorNote(needsConnector = true))
        assertFalse(idle.copy(addressCheck = found()).showsStorytellerConnectorNote(needsConnector = true))
        assertFalse(idle.showsStorytellerConnectorNote(needsConnector = false))
        assertFalse(
            LoginViewState(selectedServerType = ServerType.Audiobookshelf).showsStorytellerConnectorNote(needsConnector = true),
        )
    }
}
