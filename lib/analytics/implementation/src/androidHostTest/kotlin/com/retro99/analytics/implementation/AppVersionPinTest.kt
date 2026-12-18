package com.retro99.analytics.implementation

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class AppVersionPinTest {
    @Test
    fun theRegisteredAppVersionIsTheVersionNameInGradleProperties() {
        var dir: File? = File("").absoluteFile
        while (dir != null && !File(dir, "gradle.properties").exists()) dir = dir.parentFile
        val expected = File(dir, "gradle.properties").readLines()
            .first { it.startsWith("parrot.versionName=") }.substringAfter('=').trim()
        assertEquals(expected, APP_VERSION)
    }
}
