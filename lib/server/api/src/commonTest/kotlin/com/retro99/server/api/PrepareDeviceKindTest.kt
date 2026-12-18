package com.retro99.server.api

import kotlin.test.Test
import kotlin.test.assertEquals

class PrepareDeviceKindTest {
    private fun kind(name: String) = object : InstallationDeviceIdentity {
        override fun getOrCreate() = SourceDeviceIdentity("id", null)
        override fun selfReferenceName() = name
    }.prepareDeviceKind()

    @Test fun phone_or_tablet_from_the_this_phone_decision_else_unknown() {
        assertEquals("phone", kind("This phone"))
        assertEquals("phone", kind("This iPhone"))
        assertEquals("tablet", kind("This tablet"))
        assertEquals(null, kind("This device"))
    }
}
