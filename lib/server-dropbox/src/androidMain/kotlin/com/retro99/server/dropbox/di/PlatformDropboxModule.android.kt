package com.retro99.server.dropbox.di

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.retro99.server.dropbox.DropboxConfiguration
import com.retro99.server.dropbox.DropboxNetwork
import com.retro99.server.dropbox.DropboxTokenStorage
import com.retro99.server.dropbox.dropboxConfiguration
import org.koin.core.annotation.Module
import org.koin.core.annotation.Single

@Module
actual class PlatformDropboxModule {
    @Single
    fun provideDropboxConfiguration(context: Context): DropboxConfiguration = dropboxConfiguration(context)

    @Single
    fun provideDropboxTokenStorage(): DropboxTokenStorage = DropboxTokenStorage.Plain

    /** Not metered, as Android says it for the active network (Wi-Fi); anything unknown counts as metered. */
    @Single
    fun provideDropboxNetwork(context: Context): DropboxNetwork = DropboxNetwork {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val capabilities = runCatching { manager?.activeNetwork?.let(manager::getNetworkCapabilities) }.getOrNull()
        capabilities != null &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
