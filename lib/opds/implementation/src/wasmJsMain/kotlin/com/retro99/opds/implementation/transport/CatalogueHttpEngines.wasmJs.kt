package com.retro99.opds.implementation.transport

import io.ktor.client.engine.HttpClientEngineFactory

// The browser owns caching and redirects; there is nothing to tune.
actual fun catalogueHttpEngines(platform: HttpClientEngineFactory<*>): HttpClientEngineFactory<*> = platform
