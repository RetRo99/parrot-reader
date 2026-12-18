package com.retro99.analytics.implementation

// The default: the iPhone app has no posthog-ios linked yet, so PostHog stays off there.
// .telemetry/instrument.md ("iPhone") has the Mac steps that turn parrot.posthogIos on.
internal fun iosPostHogSdkFactory(): PostHogSdkFactory = PostHogSdkFactory { null }
