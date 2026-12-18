package com.retro99.books.ui.list

import androidx.compose.runtime.Composable

/** The same test as the web reader controller (WebTtsController.jsMeteredConnection): cellular, or the user asked to save data. */
private fun jsMeteredConnection(): Boolean =
    js("(() => { const c = navigator.connection || navigator.mozConnection || navigator.webkitConnection; return !!c && (c.saveData === true || c.type === 'cellular'); })()")

@Composable
internal actual fun rememberIsOnMobileData(): Boolean = jsMeteredConnection()
