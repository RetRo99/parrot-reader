package com.retro99.analytics.implementation

import platform.Foundation.NSProcessInfo

// PostHog on iPhone: iosPostHogSdkFactory in IosPostHog.kt.
internal actual val analyticsPlatform = "ios"

// The simulator sets this variable; a phone never does.
internal actual val isInternalDevice: Boolean =
    NSProcessInfo.processInfo.environment["SIMULATOR_DEVICE_NAME"] != null
