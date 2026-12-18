package com.retro99.parrot.ios

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A KOReader sync server on the home network is plain http (the stock image's port 17200), and the app asks the person
 * "Use an unencrypted connection?" before it signs in. iOS then allows the request only while Info.plist's App Transport
 * Security keeps NSAllowsArbitraryLoads. Narrowing it later (to a domain list) would silently stop every home server, so the
 * plist is pinned here, and nothing broader than that one key is allowed.
 */
class IosAppTransportSecurityTest {

    private val plist: String by lazy {
        // Gradle runs host tests with the module directory as the working directory.
        val file = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "iosApp/iosApp/Info.plist") }.first { it.exists() }
        file.readText()
    }

    private fun atsBlock(): String {
        val start = plist.indexOf("<key>NSAppTransportSecurity</key>")
        assertTrue(start >= 0, "Info.plist has an NSAppTransportSecurity dictionary")
        return plist.substring(start)
    }

    @Test
    fun `ATS lets a plain http server on the home network through`() {
        val ats = atsBlock()
        val after = ats.substringAfter("<key>NSAllowsArbitraryLoads</key>").trim()
        assertTrue(after.startsWith("<true/>"), "NSAllowsArbitraryLoads is true")
    }

    @Test
    fun `ATS has no web content or media exception which would make iOS ignore the arbitrary loads key`() {
        val ats = atsBlock()
        assertEquals(false, ats.contains("NSAllowsArbitraryLoadsInWebContent</key>"))
        assertEquals(false, ats.contains("NSAllowsArbitraryLoadsForMedia</key>"))
    }

    @Test
    fun `no domain lists an insecure http exception`() {
        // The hosts the app itself talks to stay https only.
        assertEquals(false, atsBlock().contains("NSExceptionAllowsInsecureHTTPLoads"))
    }
}
