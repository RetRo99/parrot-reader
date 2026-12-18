package com.retro99.books.ui.list

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * How a link is read aloud, where the platform can fetch a page: the Android app provides it (a web page, a PDF or an
 * EPUB behind the address becomes a book and opens). Null on the web, where the browser blocks other sites (CORS), and on iPhone.
 */
val LocalReadLink = staticCompositionLocalOf<((String) -> Unit)?> { null }
