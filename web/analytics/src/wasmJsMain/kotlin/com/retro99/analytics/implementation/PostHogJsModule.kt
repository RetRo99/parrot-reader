@file:OptIn(ExperimentalWasmJsInterop::class)
@file:JsModule("posthog-js")

package com.retro99.analytics.implementation

import kotlin.js.ExperimentalWasmJsInterop

/** posthog-js's shared instance: the same object posthog-kmp drives (its `posthog` export). */
@JsName("posthog")
internal external val postHogJs: JsAny
