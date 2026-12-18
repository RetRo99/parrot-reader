package com.retro99.network.implementation.di

import android.content.Context
import com.retro99.network.implementation.AndroidLocalNetwork
import com.retro99.network.implementation.LocalNetwork
import org.koin.core.annotation.Module
import org.koin.core.annotation.Single
import org.koin.core.scope.Scope

@Module
actual class PlatformNetworkModule {
    @Single
    // The context is looked up when first needed: a Koin graph without one (host tests) just never uses a local address.
    fun provideLocalNetwork(scope: Scope): LocalNetwork = AndroidLocalNetwork { scope.getOrNull<Context>() }
}
