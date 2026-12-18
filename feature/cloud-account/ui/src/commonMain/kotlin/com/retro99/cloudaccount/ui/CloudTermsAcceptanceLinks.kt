package com.retro99.cloudaccount.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import com.retro99.base.ui.compose.ParrotWebsite

internal const val CLOUD_TERMS_URL = ParrotWebsite.TERMS
internal const val CLOUD_PRIVACY_URL = ParrotWebsite.PRIVACY

internal fun cloudTermsAcceptanceText(text: String): AnnotatedString = buildAnnotatedString {
    append(text)
    listOf("Terms of Service" to CLOUD_TERMS_URL, "Privacy Policy" to CLOUD_PRIVACY_URL).forEach { (label, url) ->
        val start = text.indexOf(label)
        require(start >= 0) { "Terms consent text must include $label" }
        // Underlined: colour alone (or nothing) does not tell a link apart (WCAG 1.4.1).
        addLink(LinkAnnotation.Url(url, TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline))), start, start + label.length)
    }
}
