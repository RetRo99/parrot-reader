package com.retro99.cloudaccount.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class CloudTermsAcceptanceLinksTest {
    @Test
    fun `links preserve the consent wording and point to the configured legal pages`() {
        val sentence = "I agree to the Terms of Service (including the Parrot Cloud book storage terms) and the Privacy Policy."
        val linked = cloudTermsAcceptanceText(sentence)

        assertEquals(sentence, linked.text)
        assertEquals(
            listOf("https://parrotapp.dev/terms", "https://parrotapp.dev/privacy"),
            linked.getLinkAnnotations(0, linked.length).map { (it.item as androidx.compose.ui.text.LinkAnnotation.Url).url },
        )
    }
}
