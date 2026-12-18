package com.retro99.translations

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/** Catalogue copy that promises something the code does, pinned to what the code does. */
class CatalogueCopyTest {
    private val english = File("src/commonMain/composeResources/values/strings.xml").readText()

    private fun text(key: String) = Regex("""<string name="$key"[^>]*>(.*?)</string>""").find(english)!!.groupValues[1]

    @Test
    fun `editing the address to another server says headers go too, as the registry removes them`() {
        val warning = text("catalogue_edit_address_origin_warning_headers")
        assertTrue("account details" in warning && "custom headers" in warning, warning)
    }

    @Test
    fun `the downloads footer names the device the books are on`() {
        assertTrue("%1\$s" in text("catalogue_downloads_footer_device"))
    }
}
