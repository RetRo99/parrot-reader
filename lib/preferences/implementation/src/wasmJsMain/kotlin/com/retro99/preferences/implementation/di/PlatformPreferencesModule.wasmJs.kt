package com.retro99.preferences.implementation.di

import com.retro99.preferences.implementation.FailureSafeSettings
import com.retro99.preferences.implementation.ObservableKeychainSettings
import com.russhwolf.settings.Settings
import org.w3c.dom.Storage
import com.russhwolf.settings.StorageSettings
import org.koin.core.annotation.Module
import org.koin.core.annotation.Single

private fun sealedStorage(): Storage = js("globalThis.parrotSealedSettings.current.storage")

@Module
actual class PlatformPreferencesModule {
    // Initialized before Koin: the storage adapter keeps secrets out of plain localStorage.
    @Single
    fun providesSettingsFactory(): Settings.Factory = object : Settings.Factory {
        override fun create(name: String?): Settings = ObservableKeychainSettings(FailureSafeSettings(StorageSettings(sealedStorage())))
    }
}
