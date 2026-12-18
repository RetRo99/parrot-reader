package com.retro99.dropbox.ui

import com.retro99.preferences.api.PreferencesKey
import com.retro99.preferences.testing.InMemoryPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith

class DropboxSecureWriteTest {
    @Test fun `refused disconnect write keeps the server screen open`() = runTest {
        val settings = InMemoryPreferences().apply { failWrites = true }
        assertFalse(disconnectDropbox { settings.putString(PreferencesKey.RegisteredServers, "remaining servers") })
        assertTrue(settings.keyNames().isEmpty())
    }

    @Test fun `successful disconnect closes the server screen`() = runTest {
        assertTrue(disconnectDropbox {})
    }

    @Test fun `cancelled disconnect still cancels`() = runTest {
        assertFailsWith<CancellationException> { disconnectDropbox { throw CancellationException("cancel") } }
    }

    @Test fun `a failure that is not a refused write keeps the screen open and does not crash`() = runTest {
        assertFalse(disconnectDropbox { throw IllegalArgumentException("not storage") })
    }
}
