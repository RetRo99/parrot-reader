@file:JsModule("./reader-glue.mjs")

package com.retro99.parrot.web

/** Puts Readium's web navigator behind `globalThis.parrotReader` (see reader-glue.mjs). */
external fun installParrotReader()
