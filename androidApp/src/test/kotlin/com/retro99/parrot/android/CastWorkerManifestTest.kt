package com.retro99.parrot.android

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import org.w3c.dom.Element

class CastWorkerManifestTest {
    @Test
    fun `the work library's foreground service is declared as data sync, or Cast's background analysis crashes the app on its first notification`() {
        val manifest = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))
        val android = "http://schemas.android.com/apk/res/android"
        val services = manifest.getElementsByTagName("service").let { list -> (0 until list.length).map { list.item(it) as Element } }
        val service = services.single { it.getAttributeNS(android, "name") == "androidx.work.impl.foreground.SystemForegroundService" }
        assertEquals("dataSync", service.getAttributeNS(android, "foregroundServiceType"))
    }
}
