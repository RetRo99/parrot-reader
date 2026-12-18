package com.retro99.parrot.android

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import org.w3c.dom.Element

class PackageReplacedReceiverTest {
    @Test
    fun `the app hears its own update, so charging work runs again without opening Parrot`() {
        val manifest = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))
        val receivers = manifest.getElementsByTagName("receiver").let { list ->
            (0 until list.length).map { index -> list.item(index) as Element }
        }
        val android = "http://schemas.android.com/apk/res/android"
        val receiver = receivers.single { element ->
            element.getAttributeNS(android, "name") == PackageReplacedReceiver::class.java.name
        }
        val actions = receiver.getElementsByTagName("action").let { list ->
            (0 until list.length).map { index -> (list.item(index) as Element).getAttributeNS(android, "name") }
        }

        assertEquals(listOf("android.intent.action.MY_PACKAGE_REPLACED"), actions)
        assertEquals("false", receiver.getAttributeNS(android, "exported"))
    }
}
