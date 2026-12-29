package com.retro99.analytics.implementation

import android.os.Build

internal actual val analyticsPlatform = "android"

// orEmpty: host tests run against android.jar stubs whose Build fields are null.
internal actual val isInternalDevice: Boolean
    get() = isTestLabRun(*testLabSettings()) || looksLikeEmulator(
        Build.FINGERPRINT.orEmpty(), Build.MODEL.orEmpty(), Build.MANUFACTURER.orEmpty(), Build.HARDWARE.orEmpty(), Build.PRODUCT.orEmpty(),
        qemu = systemProperty("ro.kernel.qemu") == "1",
    )

// SystemProperties is hidden API, but its get(String) is on the allowed list; any failure just means "no signal".
private fun systemProperty(name: String): String? = try {
    Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, name) as? String
} catch (_: Throwable) {
    null
}

// No Context reaches this property, so the running Application comes from ActivityThread (hidden, but long stable); any failure means "no signal".
private fun testLabSettings(): Array<String?> = try {
    val app = Class.forName("android.app.ActivityThread").getMethod("currentApplication").invoke(null) as? android.app.Application
    val cr = app?.contentResolver
    arrayOf(
        cr?.let { android.provider.Settings.System.getString(it, "firebase.test.lab") },
        cr?.let { android.provider.Settings.Secure.getString(it, "firebase.test.lab") },
        cr?.let { android.provider.Settings.Global.getString(it, "firebase.test.lab") },
    )
} catch (_: Throwable) {
    emptyArray()
}
