package com.retro99.server.dropbox.di

import com.retro99.database.api.dropbox.DropboxFileState
import com.retro99.database.api.dropbox.DropboxFilesDatabase
import com.retro99.network.implementation.HttpClientProvider
import com.retro99.preferences.api.Preferences
import com.retro99.server.dropbox.DropboxConfiguration
import com.retro99.server.dropbox.DropboxConnection
import com.retro99.server.dropbox.DropboxLibraries
import com.retro99.server.dropbox.DropboxOAuthCallbackRegistry
import com.retro99.server.dropbox.DropboxPickerSource
import com.retro99.server.dropbox.DropboxSignIn
import com.retro99.server.dropbox.DropboxSync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import com.retro99.server.dropbox.DropboxStateStore
import com.retro99.user.api.UserRegistry
import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Configuration
import org.koin.core.annotation.Module
import org.koin.core.annotation.Single

@Module(includes = [PlatformDropboxModule::class])
@Configuration
@ComponentScan("com.retro99.server.dropbox")
class DropboxModule {
    @Single
    fun provideDropboxStateStore(preferences: Preferences, userRegistry: UserRegistry): DropboxStateStore =
        DropboxStateStore(preferences) { userRegistry.getActiveProfileId() ?: UserRegistry.DEFAULT_USER_ID }

    @Single
    fun provideDropboxSync(libraries: DropboxLibraries, states: DropboxStateStore, files: DropboxFilesDatabase): DropboxSync =
        DropboxSync(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
            library = { libraries.library(it) },
            states = states,
            count = { id -> files.getAll(id).count { it.state == DropboxFileState.Present } },
        )

    @Single
    fun provideDropboxPickerSource(libraries: DropboxLibraries, states: DropboxStateStore): DropboxPickerSource =
        DropboxPickerSource({ libraries.library(it) }, states)

    @Single
    fun provideDropboxSignIn(config: DropboxConfiguration, httpClients: HttpClientProvider, connection: DropboxConnection): DropboxSignIn =
        DropboxSignIn(config, { httpClients.provide() }, DropboxOAuthCallbackRegistry.shared, { grant, reconnect -> connection.connect(grant, reconnect) }, disconnect = { connection.disconnect(it) })
}
