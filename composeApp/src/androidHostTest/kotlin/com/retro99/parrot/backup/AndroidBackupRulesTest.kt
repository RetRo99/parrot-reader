package com.retro99.parrot.backup

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The "Ask this book" key lives in SecureSettings.xml (Keystore-encrypted shared preferences). A copy restored on another phone
 * could not be opened, and a copy in a cloud backup is a secret outside the device, so every backup and transfer rule leaves that file out.
 */
class AndroidBackupRulesTest {
    private fun xml(name: String): String =
        generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "androidApp/src/main/res/xml/$name") }.first { it.exists() }.readText()

    private val secure = Regex("""<exclude\s+domain="sharedpref"\s+path="SecureSettings\.xml"\s*/>""")

    @Test
    fun `the secret store is excluded from cloud backup and device transfer`() {
        val rules = xml("data_extraction_rules.xml")
        val cloud = rules.substringAfter("<cloud-backup").substringBefore("</cloud-backup>")
        val transfer = rules.substringAfter("<device-transfer").substringBefore("</device-transfer>")
        assertTrue(secure.containsMatchIn(cloud), "cloud-backup must exclude SecureSettings.xml")
        assertTrue(secure.containsMatchIn(transfer), "device-transfer must exclude SecureSettings.xml")
    }

    @Test
    fun `the secret store is excluded from backups on Android 11 and lower`() {
        assertTrue(secure.containsMatchIn(xml("full_backup_content.xml")), "full_backup_content must exclude SecureSettings.xml")
    }

    @Test
    fun `the manifest uses both rule files`() {
        val manifest = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "androidApp/src/main/AndroidManifest.xml") }.first { it.exists() }.readText()
        assertTrue("@xml/data_extraction_rules" in manifest && "@xml/full_backup_content" in manifest)
    }
}
