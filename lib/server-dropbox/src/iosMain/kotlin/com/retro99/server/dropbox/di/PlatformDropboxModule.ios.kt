package com.retro99.server.dropbox.di

import com.retro99.server.dropbox.DropboxConfiguration
import com.retro99.server.dropbox.DropboxNetwork
import com.retro99.server.dropbox.DropboxTokenStorage
import org.koin.core.annotation.Module
import org.koin.core.annotation.Single
import platform.Foundation.NSBundle
import platform.Network.nw_path_get_status
import platform.Network.nw_path_is_constrained
import platform.Network.nw_path_is_expensive
import platform.Network.nw_path_monitor_create
import platform.Network.nw_path_monitor_set_queue
import platform.Network.nw_path_monitor_set_update_handler
import platform.Network.nw_path_monitor_start
import platform.Network.nw_path_status_satisfied
import platform.darwin.dispatch_get_main_queue
import kotlin.concurrent.Volatile

@Module
actual class PlatformDropboxModule {
    // Info.plist DropboxAppKey comes from the DROPBOX_APP_KEY build setting: Debug only, blank in Release (source off).
    @Single
    fun provideDropboxConfiguration(): DropboxConfiguration =
        DropboxConfiguration(
            (NSBundle.mainBundle.objectForInfoDictionaryKey("DropboxAppKey") as? String).orEmpty(),
        )

    @Single
    fun provideDropboxNetwork(): DropboxNetwork = IosDropboxNetwork()

    @Single
    fun provideDropboxTokenStorage(): DropboxTokenStorage = DropboxTokenStorage.Plain
}

/** Not metered, as in iOS terms: a satisfied path that is neither expensive (cellular, hotspot) nor constrained (Low Data Mode). */
private class IosDropboxNetwork : DropboxNetwork {
    @Volatile private var unmetered = false

    private val monitor = nw_path_monitor_create().also { monitor ->
        nw_path_monitor_set_update_handler(monitor) { path ->
            unmetered = nw_path_get_status(path) == nw_path_status_satisfied &&
                !nw_path_is_expensive(path) && !nw_path_is_constrained(path)
        }
        nw_path_monitor_set_queue(monitor, dispatch_get_main_queue())
        nw_path_monitor_start(monitor)
    }

    override fun isUnmetered(): Boolean = unmetered
}
