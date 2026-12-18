package com.retro99.catalogue.ui.add

/** Shared wording for copy that names where account details or storage live. */
expect fun catalogueDeviceName(): String

/** True where catalogues are reached only through Parrot Connector: a browser page without it. */
expect fun catalogueNeedsConnector(): Boolean

/**
 * True where a catalogue download that got no answer was most likely blocked by the browser (a
 * page without Parrot Connector, or one whose server the user did not approve, while online), not lost: free catalogues send no cross-origin
 * permission for their files. shortcut: a truncated download from a server that does allow it
 * is worded the same way; carry the failure's kind from the engine if that ever matters.
 */
expect fun catalogueDownloadBlocked(): Boolean

/** This browser's Parrot Connector store listing while it is not installed; null elsewhere and in the apps. */
expect fun catalogueConnectorStoreUrl(): String?

/** False in a browser: it cannot reach a WebDAV server (no cross-origin permission), so the WebDAV source is not offered there. */
expect fun catalogueWebdavAvailable(): Boolean
