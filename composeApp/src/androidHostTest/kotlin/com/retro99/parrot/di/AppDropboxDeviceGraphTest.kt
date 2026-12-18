package com.retro99.parrot.di

import com.retro99.parrot.dropbox.AppDropboxDevice
import com.retro99.server.dropbox.DropboxConnection
import com.retro99.server.dropbox.DropboxDevice
import com.retro99.server.dropbox.DropboxLibraries
import kotlin.test.Test
import kotlin.test.assertIs

/**
 * The app's real Dropbox device, with its lazies, builds in the generated graph: a missing binding or a
 * cycle (the downloader needs the network clients, whose Dropbox factory needs the shelf's tokens)
 * would fail here instead of at the first Dropbox sign-in on a phone.
 */
class AppDropboxDeviceGraphTest {
    @Test
    fun `the real Dropbox device and the classes that take it resolve`() = RealAppGraph(realDropboxDevice = true).use { graph ->
        assertIs<AppDropboxDevice>(graph.koin.get<DropboxDevice>())
        graph.koin.get<DropboxLibraries>()
        graph.koin.get<DropboxConnection>()
        Unit
    }
}
