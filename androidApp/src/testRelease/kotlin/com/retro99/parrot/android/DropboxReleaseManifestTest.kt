package com.retro99.parrot.android

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertTrue
import org.w3c.dom.Element

class DropboxReleaseManifestTest {
    @Test
    fun `release configures Dropbox as a library source`() {
        val manifest = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))
        val android = "http://schemas.android.com/apk/res/android"
        val metadata = manifest.getElementsByTagName("meta-data")
        val appKey = (0 until metadata.length).map { metadata.item(it) as Element }
            .single { it.getAttributeNS(android, "name") == "com.retro99.parrot.DROPBOX_APP_KEY" }
            .getAttributeNS(android, "value")
        assertTrue(appKey.isNotBlank(), "A blank app key hides Dropbox in release builds")
    }
}
