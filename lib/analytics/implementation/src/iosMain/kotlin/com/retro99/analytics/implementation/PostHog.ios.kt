package com.retro99.analytics.implementation

import platform.Foundation.NSProcessInfo

// PostHog on iPhone is behind the Gradle property parrot.posthogIos (default off): see
// build.gradle.kts and iosPostHogSdkFactory in src/iosPostHogOn or src/iosPostHogOff.
internal actual val analyticsPlatform = "ios"

// The simulator sets this variable; a phone never does.
internal actual val isInternalDevice: Boolean =
    NSProcessInfo.processInfo.environment["SIMULATOR_DEVICE_NAME"] != null
