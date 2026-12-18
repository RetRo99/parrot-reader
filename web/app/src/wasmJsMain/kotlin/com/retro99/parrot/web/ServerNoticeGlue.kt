@file:JsModule("./server-notice.mjs")

package com.retro99.parrot.web

/**
 * Puts the unreachable-server notice behind `globalThis.parrotServerNotice` (see server-notice.mjs),
 * in the app's own words (`texts`, made by serverNoticeTexts in Main.kt).
 */
external fun installServerNotice(texts: JsAny)

/** Says on the notice bar that a Google sign-in did not complete (server-notice.mjs). */
external fun showGoogleReturnFailed()

/** Says on the notice bar that Parrot Cloud is not taking new accounts, for a refused Google sign-in (server-notice.mjs). */
external fun showGoogleSignUpClosed()
