package com.retro99.server.api

/** Whether the device has a network at all. True when the platform cannot tell: it never claims "offline" without knowing. */
fun interface DeviceOnline {
    fun isOnline(): Boolean
}
