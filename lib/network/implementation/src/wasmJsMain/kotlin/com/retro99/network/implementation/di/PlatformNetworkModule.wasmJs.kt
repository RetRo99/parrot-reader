package com.retro99.network.implementation.di

import com.retro99.network.implementation.LocalNetwork
import com.retro99.network.implementation.NoLocalNetwork
import org.koin.core.annotation.Module
import org.koin.core.annotation.Single

@Module
actual class PlatformNetworkModule {
    @Single
    fun provideLocalNetwork(): LocalNetwork = NoLocalNetwork
}
