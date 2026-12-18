package com.retro99.parrot.dropbox

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The app key reaches Debug iPhone builds only; Release has it blank, which hides Dropbox. */
class DropboxIosKeyConfigTest {
    private val ios = File("../iosApp")
    private val project = File(ios, "iosApp.xcodeproj/project.pbxproj").readText()

    private fun keyOf(configuration: String): String? {
        // The app target's build configurations are the ones that name INFOPLIST_FILE.
        val blocks = project.split("isa = XCBuildConfiguration;").filter { "INFOPLIST_FILE = iosApp/Info.plist" in it }
        val block = blocks.single { Regex("""name = $configuration;""").containsMatchIn(it) }
        return Regex("""DROPBOX_APP_KEY = "?([^";]*)"?;""").find(block)?.groupValues?.get(1)
    }

    @Test
    fun `Debug uses the same public app key as Android`() {
        val android = File("../androidApp/src/main/AndroidManifest.xml").readText()
        val androidKey = Regex("""DROPBOX_APP_KEY"\s+android:value="([^"]+)"""").find(android)!!.groupValues[1]
        assertEquals(androidKey, keyOf("Debug"))
    }

    @Test
    fun `Release sets the key blank`() {
        assertEquals("", keyOf("Release"))
    }

    @Test
    fun `Info plist hands the build setting to the app`() {
        val plist = File(ios, "iosApp/Info.plist").readText()
        assertTrue(Regex("""<key>DropboxAppKey</key>\s*<string>\$\(DROPBOX_APP_KEY\)</string>""").containsMatchIn(plist))
    }
}
