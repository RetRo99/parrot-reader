@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.retro99.catalogue.ui.add

import androidx.compose.runtime.mutableStateOf

actual fun catalogueDeviceName(): String = "this browser"

private fun jsPageIsHttp(): Boolean = js("location.protocol === 'http:'")

private fun jsConnectorInstalledNow(): Boolean = js("globalThis.parrotConnector?.state?.().installed === true")

private fun jsWhenConnectorReady(done: () -> Unit) {
    js("(globalThis.parrotConnector?.ready ?? Promise.resolve()).then(() => done())")
}

// The extension's hello can land after a screen is drawn; reading this state makes that screen draw again.
private val connectorAnswered = mutableStateOf(false).also { answered -> jsWhenConnectorReady { answered.value = true } }

private fun jsConnectorInstalled(): Boolean = connectorAnswered.value.let { jsConnectorInstalledNow() }

actual object CatalogueHttpPolicy {
    // A page served over https cannot call http servers itself; Parrot Connector can (connector.mjs
    // asks the user to approve the server). A page served over http (the development build, or a
    // user's own) can, as Android allows anonymous http catalogues. Screens read it again once the
    // connector has answered (within 1.5 s of the page loading).
    actual val allowHttp: Boolean get() = jsPageIsHttp() || jsConnectorInstalled()
}

// Free catalogues send no cross-origin permission for their books (docs/web-android-gap-audit.txt).
actual fun catalogueNeedsConnector(): Boolean = !jsConnectorInstalled()

private fun jsOnline(): Boolean = js("navigator.onLine !== false")

// The connector is there but the user said no to a server this session (connector.mjs state()).
private fun jsConnectorDenied(): Boolean = js("(globalThis.parrotConnector?.state?.().denied?.length ?? 0) > 0")

// shortcut: "denied" is any server this session, not this download's; carry the origin if two servers ever disagree.
actual fun catalogueDownloadBlocked(): Boolean = jsOnline() && (catalogueNeedsConnector() || jsConnectorDenied())

private fun jsConnectorStoreUrl(): String? = js("globalThis.parrotConnector?.storeUrl ?? null")

actual fun catalogueConnectorStoreUrl(): String? = if (catalogueNeedsConnector()) jsConnectorStoreUrl() else null

actual fun catalogueWebdavAvailable(): Boolean = false
