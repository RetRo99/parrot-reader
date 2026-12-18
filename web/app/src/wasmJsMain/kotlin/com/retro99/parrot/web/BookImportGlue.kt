@file:JsModule("./book-import.mjs")

package com.retro99.parrot.web

/** Puts the in-page EPUB import behind `globalThis.parrotBooks` (see book-import.mjs). */
external fun installParrotBooks()
