package com.retro99.cloud.implementation

private fun jsDecode(value: String): String = js("decodeURIComponent(value)")

internal actual fun String.decodeCloudOAuthUrlComponent(): String = jsDecode(this)
