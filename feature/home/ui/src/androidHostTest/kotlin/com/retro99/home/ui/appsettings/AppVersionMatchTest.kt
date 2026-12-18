package com.retro99.home.ui.appsettings

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The iPhone project keeps its own version (Config.xcconfig): it must say what Android and the web say. */
class AppVersionMatchTest {
    private fun values(path: String): Map<String, String> = File("../../../$path").readLines()
        .mapNotNull { line -> line.split('=', limit = 2).takeIf { it.size == 2 && !line.startsWith('#') } }
        .associate { (key, value) -> key.trim() to value.trim() }

    @Test
    fun iPhoneVersionMatchesGradleProperties() {
        val gradle = values("gradle.properties")
        val iphone = values("iosApp/Configuration/Config.xcconfig")
        // A renamed or missing key must fail, not compare "null (null)" with "null (null)".
        listOf(gradle to "parrot.versionName", gradle to "parrot.versionCode", iphone to "MARKETING_VERSION", iphone to "CURRENT_PROJECT_VERSION")
            .forEach { (file, key) -> assertTrue("$key missing", !file[key].isNullOrBlank()) }
        assertEquals(
            "${gradle["parrot.versionName"]} (${gradle["parrot.versionCode"]})",
            "${iphone["MARKETING_VERSION"]} (${iphone["CURRENT_PROJECT_VERSION"]})",
        )
    }
}
