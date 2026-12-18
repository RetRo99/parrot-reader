package com.retro99.analytics.implementation

import com.posthog.kmp.PostHogContext

// Built with -Pparrot.posthogIos=true: posthog-ios is linked through posthog-kmp's SwiftPM package.
internal fun iosPostHogSdkFactory(): PostHogSdkFactory = PostHogSdkFactory { PostHogKmpSdk(PostHogContext()) }
