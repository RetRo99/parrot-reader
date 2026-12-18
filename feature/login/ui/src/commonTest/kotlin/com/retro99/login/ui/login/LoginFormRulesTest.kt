package com.retro99.login.ui.login

import com.retro99.base.server.ServerType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LoginFormRulesTest {
    @Test
    fun `Storyteller and Audiobookshelf show address username and password`() {
        for (type in listOf(ServerType.Storyteller, ServerType.Audiobookshelf)) {
            val fields = loginFieldsFor(type)
            assertTrue(fields.address)
            assertTrue(fields.username)
            assertTrue(fields.password)
        }
    }

    @Test
    fun `Dropbox needs no address username or password`() {
        val fields = loginFieldsFor(ServerType.Dropbox)
        assertFalse(fields.address)
        assertFalse(fields.username)
        assertFalse(fields.password)
    }

    @Test
    fun `OPDS shows no username or password on the sign in form`() {
        val fields = loginFieldsFor(ServerType.Opds)
        assertFalse(fields.username)
        assertFalse(fields.password)
    }

    @Test
    fun `the first missing field is named in order`() {
        val all = loginFieldsFor(ServerType.Storyteller)
        assertEquals(SignInMissing.Address, signInMissing(all, "", "", ""))
        assertEquals(SignInMissing.Username, signInMissing(all, "a.b", " ", ""))
        assertEquals(SignInMissing.Password, signInMissing(all, "a.b", "u", ""))
        assertEquals(null, signInMissing(all, "a.b", "u", "p"))
    }

    @Test
    fun `a field the form hides is never named as missing`() {
        assertEquals(null, signInMissing(loginFieldsFor(ServerType.Dropbox), "", "", ""))
        assertEquals(SignInMissing.Address, signInMissing(loginFieldsFor(ServerType.Opds), "", "", ""))
        assertEquals(null, signInMissing(loginFieldsFor(ServerType.Opds), "a.b", "", ""))
    }

    @Test
    fun `the choices hide WebDAV and Dropbox when they are not available`() {
        assertEquals(
            listOf(ServerType.Storyteller, ServerType.Audiobookshelf, ServerType.Opds),
            serverTypeChoices(webdav = false, dropbox = false),
        )
        assertEquals(
            listOf(ServerType.Storyteller, ServerType.Audiobookshelf, ServerType.Opds, ServerType.Webdav, ServerType.Dropbox),
            serverTypeChoices(webdav = true, dropbox = true),
        )
    }
}
