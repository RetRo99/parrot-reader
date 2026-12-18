package com.retro99.server.api

/**
 * The device word an activity row carries: "phone" or "tablet". Null elsewhere (a browser, or a
 * platform that can't say), where no prepare activity is recorded or applied.
 */
fun InstallationDeviceIdentity.prepareDeviceKind(): String? = when (selfReferenceName()) {
    "This phone", "This iPhone" -> "phone"
    "This tablet" -> "tablet"
    else -> null
}
