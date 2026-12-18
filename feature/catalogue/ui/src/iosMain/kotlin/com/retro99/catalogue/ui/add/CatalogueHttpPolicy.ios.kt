package com.retro99.catalogue.ui.add

actual object CatalogueHttpPolicy {
    actual val allowHttp: Boolean = ALLOW_HTTP_CATALOGUES

    // As Android (owner, 2026-10-24); Info.plist's NSAppTransportSecurity lets the requests through.
    private const val ALLOW_HTTP_CATALOGUES = true
}
