package com.retro99.cloud.implementation.di

import io.ktor.client.engine.HttpClientEngine

expect class PlatformCloudModule()

/** The Supabase client's engine; null keeps the library's default (OkHttp, Darwin). */
internal expect fun platformCloudHttpEngine(): HttpClientEngine?
