package com.retro99.hardcover

internal actual suspend fun sealHardcoverToken(token: String): String = token

internal actual suspend fun openHardcoverToken(sealed: String): String? = sealed
