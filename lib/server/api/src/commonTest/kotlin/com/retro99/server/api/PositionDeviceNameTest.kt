package com.retro99.server.api

import kotlin.test.Test
import kotlin.test.assertEquals

class PositionDeviceNameTest {
    private fun identity(name: () -> String) = object : InstallationDeviceIdentity {
        override fun getOrCreate() = SourceDeviceIdentity("id", null)
        override fun selfReferenceName() = name()
    }

    @Test fun the_platform_name_is_used_as_it_is() {
        assertEquals("This iPhone", identity { "This iPhone" }.positionDeviceName())
    }

    @Test fun without_a_name_it_is_this_device() {
        assertEquals("This device", identity { "" }.positionDeviceName())
        assertEquals("This device", identity { " " }.positionDeviceName())
        assertEquals("This device", identity { error("no platform") }.positionDeviceName())
        assertEquals("This device", object : InstallationDeviceIdentity {
            override fun getOrCreate() = SourceDeviceIdentity("id", null)
        }.positionDeviceName())
    }
}
