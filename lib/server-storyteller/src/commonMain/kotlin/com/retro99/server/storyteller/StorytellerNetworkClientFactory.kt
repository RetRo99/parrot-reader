package com.retro99.server.storyteller

import com.retro99.network.implementation.ServerNetworkClientBuilder
import com.retro99.network.implementation.TokenServerNetworkClientFactory
import com.retro99.server.api.ServerNetworkClientFactory
import com.retro99.server.api.ServerTokenProvider
import com.retro99.server.api.ServerType
import org.koin.core.annotation.Factory
import org.koin.core.annotation.Provided

@Factory
class StorytellerNetworkClientFactory(
    @Provided serverNetworkClientBuilder: ServerNetworkClientBuilder,
    @Provided tokenProvider: ServerTokenProvider,
) : ServerNetworkClientFactory by TokenServerNetworkClientFactory(ServerType.Storyteller, serverNetworkClientBuilder, tokenProvider)
