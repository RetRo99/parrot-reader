package com.retro99.catalogue.ui.add

import platform.UIKit.UIDevice

actual fun catalogueDeviceName(): String =
    if (UIDevice.currentDevice.userInterfaceIdiom == platform.UIKit.UIUserInterfaceIdiomPad) "this tablet" else "this iPhone"

actual fun catalogueNeedsConnector(): Boolean = false

actual fun catalogueDownloadBlocked(): Boolean = false

actual fun catalogueConnectorStoreUrl(): String? = null

actual fun catalogueWebdavAvailable(): Boolean = true
