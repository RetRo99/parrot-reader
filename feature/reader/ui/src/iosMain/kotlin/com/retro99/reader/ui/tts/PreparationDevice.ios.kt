package com.retro99.reader.ui.tts

import platform.UIKit.UIDevice

actual fun preparationDeviceName(): String? =
    if (UIDevice.currentDevice.model.contains("iPad")) "iPad" else "iPhone"
