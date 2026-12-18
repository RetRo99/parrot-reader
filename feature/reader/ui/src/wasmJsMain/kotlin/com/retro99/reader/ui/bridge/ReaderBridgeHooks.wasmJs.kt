@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.retro99.reader.ui.bridge

// The web's parts of the shared reader bridge code (nonAndroidMain).

// The open book's language as the page code gives it. reader-glue.mjs does not set it yet: until
// it does this is null, as on iPhone, and a word with no entry shows no "No definition" line.
internal actual fun bookLanguage(): String? = js("(globalThis.parrotReader?.language ?? null)")

// The lock-screen entry for narration (media-session.mjs) goes when the mini player does.
internal actual fun clearNarrationMediaEntry() { js("globalThis.parrotMedia && globalThis.parrotMedia.clear('narration')") }
