@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package com.retro99.parrot.web

import androidx.compose.ui.platform.FallbackFontDownloader
import androidx.compose.ui.platform.defaultFallbackFontDownloader
import androidx.compose.ui.text.font.FontFamily

/**
 * Compose fetches a Noto font from fonts.gstatic.com for any character no loaded font has, such
 * as a book title in Chinese or with an emoji. The app's own text and Cyrillic are in ui-fonts/
 * (Main.kt); anything else is drawn as a box instead of asking Google, online and offline alike.
 * Call before ComposeViewport.
 * shortcut: sets Compose's internal, test-only downloader (1.13.0-alpha01); recheck it on every
 * Compose upgrade, and use a public switch once Compose has one.
 */
fun stopFontDownloads() {
    defaultFallbackFontDownloader = object : FallbackFontDownloader {
        override suspend fun downloadFallbackFont(codepoints: Set<Int>): List<FontFamily> = emptyList()
    }
}
