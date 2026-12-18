package com.retro99.cloud.implementation.di

import io.ktor.client.HttpClient
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PlatformCloudHttpEngineTest {
    // The Supabase client is given no engine on the phones, so supabase-kt picks Ktor's default
    // there, as it did before the web gave the client one of its own.
    @Test
    fun `phones give the Supabase client no engine of their own`() {
        assertNull(platformCloudHttpEngine())
    }

    @Test
    fun `the default engine supabase-kt then uses is OkHttp`() {
        HttpClient().use { client -> assertEquals("OkHttpEngine", client.engine::class.simpleName) }
    }
}
