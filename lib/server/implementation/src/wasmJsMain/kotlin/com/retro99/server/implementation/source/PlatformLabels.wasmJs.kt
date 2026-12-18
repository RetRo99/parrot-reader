package com.retro99.server.implementation.source

// "Brave on macOS": the web app's device-name.mjs reads the user agent; "Browser" without it.
internal actual fun platformDeviceLabel(): String? =
    js("globalThis.parrotDeviceName ? globalThis.parrotDeviceName() : 'Browser'")

internal actual fun platformSelfReferenceLabel(): String? = "This browser"
