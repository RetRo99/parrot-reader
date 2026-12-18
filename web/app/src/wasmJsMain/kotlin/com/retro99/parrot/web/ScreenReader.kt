@file:JsModule("./screen-reader.mjs")

package com.retro99.parrot.web

/** Hidden live regions and the reader's announcements (see screen-reader.mjs). */
external fun installParrotScreenReader()

/** Speaks [text] to a screen reader; [urgent] for an error. */
external fun announce(text: String, urgent: Boolean)
