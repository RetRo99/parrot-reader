package com.retro99.server.dropbox

import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.server.api.ServerConfig
import com.retro99.server.api.ServerType
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DropboxSourceExtrasTest {
    private val states = DropboxStateStore(InMemoryPreferences()) { "p1" }
    private val extras = DropboxSourceExtras(states)
    private val server = ServerConfig("d1", "Dropbox", ServerType.Dropbox, "https://content.dropboxapi.com", 0, instanceIds = listOf("dbid:1"))
    private val folder = JsonObject(mapOf("folderPath" to JsonPrimitive("/books"), "folderName" to JsonPrimitive("Books")))

    @Test
    fun aLibraryWithNoFolderChosenHasNoExtras() = runTest {
        assertNull(extras.read(server))
    }

    @Test
    fun theChosenFolderTravelsAndNoTokenDoes() = runTest {
        states.update("d1") { it.copy(folderPath = "/books", folderName = "Books", cursor = "CURSOR-1") }
        val read = extras.read(server)!!
        assertEquals(setOf("folderPath", "folderName"), read.keys, "no cursor and no token")
    }

    @Test
    fun aNewPhoneKeepsTheFolderAndOffersReconnectUntilItIsSignedIn() = runTest {
        extras.adopted(server, folder, signedIn = false)
        val state = states.get("d1")
        assertEquals("/books", state.folderPath)
        assertEquals("Books", state.folderName)
        assertTrue(state.needsReconnect)
        assertTrue(state.rescan && !state.firstScanDone)
    }

    @Test
    fun aSignedInPhoneIsNotMarkedAndKeepsItsScanWhenTheFolderIsTheSame() = runTest {
        states.update("d1") { it.copy(folderPath = "/books", folderName = "Books", cursor = "C", firstScanDone = true) }
        extras.adopted(server, folder, signedIn = true)
        val state = states.get("d1")
        assertFalse(state.needsReconnect)
        assertEquals("C", state.cursor)
        assertTrue(state.firstScanDone)
    }

    @Test
    fun aCheckedSameFolderPullKeepsTheCursorOfANewerScan() = runTest {
        states.update("d1") { it.copy(folderPath = "/books", folderName = "Books", cursor = "old", firstScanDone = true) }
        val held = extras.read(server)
        val advanced = states.update("d1") { it.copy(cursor = "new", lastSyncMs = 123) }

        assertTrue(extras.adoptedIfHeld(server, folder, signedIn = true, held = held) { true })

        assertEquals(advanced, states.get("d1"))
    }

    @Test
    fun aCheckedFolderChangeResetsThePreviousScanAndKeepsSignedInState() = runTest {
        states.update("d1") { it.copy(folderPath = "/old", cursor = "old-cursor", firstScanDone = true, writeGranted = true) }
        val held = extras.read(server)
        states.update("d1") { it.copy(cursor = "new-cursor", lastSyncMs = 123) }

        assertTrue(extras.adoptedIfHeld(server, folder, signedIn = true, held = held) { true })

        val after = states.get("d1")
        assertEquals("/books", after.folderPath)
        assertEquals("Books", after.folderName)
        assertNull(after.cursor)
        assertFalse(after.firstScanDone)
        assertTrue(after.rescan)
        assertFalse(after.needsReconnect)
        assertEquals(true, after.writeGranted)
    }

    @Test
    fun aCheckedFolderPullKeepsExistingStateWhenTheRegistryWriteFails() = runTest {
        val before = states.update("d1") { it.copy(folderPath = "/old", cursor = "old-cursor", firstScanDone = true) }

        assertFalse(extras.adoptedIfHeld(server, folder, signedIn = true, held = extras.read(server)) { false })

        assertEquals(before, states.get("d1"))
    }

    @Test
    fun aCheckedPullWithoutLocalCredentialsStillRequestsReconnect() = runTest {
        assertTrue(extras.adoptedIfHeld(server, folder, signedIn = false, held = null) { true })

        assertEquals("/books", states.get("d1").folderPath)
        assertTrue(states.get("d1").needsReconnect)
    }
}
