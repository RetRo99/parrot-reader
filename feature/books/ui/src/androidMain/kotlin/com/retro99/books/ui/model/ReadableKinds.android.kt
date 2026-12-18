package com.retro99.books.ui.model

/** "bin" is how FileKit gets asked for application/octet-stream, the type .azw3 has on Android; greyed out without it. */
internal actual val pickerOnlyExtensions: List<String> = listOf("bin")
