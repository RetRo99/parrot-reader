@file:JsModule("./web-extras.mjs")
@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.retro99.parrot.web

import io.github.vinceglb.filekit.BrowserFile
import kotlin.js.Promise

// The page's side is web-extras.mjs.

/** Tells [changed] whether the browser offers to install the app, now and whenever that changes. */
external fun watchInstall(changed: (Boolean) -> Unit)

/** Shows the browser's install dialog: "accepted", "dismissed", or "" when nothing was offered. */
external fun install(): Promise<JsString>

/** The address the app is installed from (its host). */
external fun siteName(): String

/** Tells [changed] whether the browser has a network, now and whenever that changes. */
external fun watchOnline(changed: (Boolean) -> Unit)

/** Files dragged over the window ([over], with how many), the drag gone, and the files dropped. */
external fun watchDrops(over: (Int) -> Unit, gone: () -> Unit, dropped: (JsArray<BrowserFile>) -> Unit)

/** Files the installed app was opened with (the manifest's file_handlers; Chromium only), also those that came before. */
external fun watchLaunches(opened: (JsArray<BrowserFile>) -> Unit)

/** Files the app is opened with wait again until [watchLaunches]. */
external fun stopLaunches()
