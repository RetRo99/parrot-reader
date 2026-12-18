package com.retro99.reader.ui.reader

import com.retro99.translations.StringRes
import org.jetbrains.compose.resources.getString
import resources.translations.book_detail_open
import resources.translations.general_cancel
import resources.translations.reader_external_link_title

enum class ReaderExternalLinkPresentation { IN_APP_BROWSER, CONFIRM_OUTSIDE_APP, IGNORE }

fun readerExternalLinkPresentation(scheme: String?): ReaderExternalLinkPresentation = when (scheme?.lowercase()) {
    "http", "https" -> ReaderExternalLinkPresentation.IN_APP_BROWSER
    "mailto", "tel" -> ReaderExternalLinkPresentation.CONFIRM_OUTSIDE_APP
    else -> ReaderExternalLinkPresentation.IGNORE
}

data class ReaderExternalLinkPrompt(val title: String, val cancelLabel: String, val openLabel: String)

suspend fun readerExternalLinkPrompt(): ReaderExternalLinkPrompt = ReaderExternalLinkPrompt(
    title = getString(StringRes.reader_external_link_title),
    cancelLabel = getString(StringRes.general_cancel),
    openLabel = getString(StringRes.book_detail_open),
)
