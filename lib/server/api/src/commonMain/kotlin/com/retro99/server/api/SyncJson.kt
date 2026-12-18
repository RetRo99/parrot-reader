package com.retro99.server.api

import kotlinx.serialization.json.Json

/** The JSON of server sync payloads and stored sync state: writes defaults, reads leniently. */
val SyncJson = Json {
    encodeDefaults = true
    ignoreUnknownKeys = true
    coerceInputValues = true
}
