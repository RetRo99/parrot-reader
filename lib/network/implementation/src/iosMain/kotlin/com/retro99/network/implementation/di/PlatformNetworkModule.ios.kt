package com.retro99.network.implementation.di

import com.retro99.network.implementation.IosLocalNetwork
import com.retro99.network.implementation.LocalNetwork
import org.koin.core.annotation.Module
import org.koin.core.annotation.Single

@Module
actual class PlatformNetworkModule {
    @Single
    fun provideLocalNetwork(): LocalNetwork = IosLocalNetwork()
}
