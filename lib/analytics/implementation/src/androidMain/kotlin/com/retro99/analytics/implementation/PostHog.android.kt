package com.retro99.analytics.implementation

import android.os.Build

internal actual val analyticsPlatform = "android"

// orEmpty: host tests run against android.jar stubs whose Build fields are null.
internal actual val isInternalDevice: Boolean
    get() = looksLikeEmulator(
        Build.FINGERPRINT.orEmpty(), Build.MODEL.orEmpty(), Build.MANUFACTURER.orEmpty(), Build.HARDWARE.orEmpty(), Build.PRODUCT.orEmpty(),
        qemu = systemProperty("ro.kernel.qemu") == "1",
    )

// SystemProperties is hidden API, but its get(String) is on the allowed list; any failure just means "no signal".
private fun systemProperty(name: String): String? = try {
    Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, name) as? String
} catch (_: Throwable) {
    null
}
