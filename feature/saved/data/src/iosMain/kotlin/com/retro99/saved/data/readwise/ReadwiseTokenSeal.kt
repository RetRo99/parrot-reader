package com.retro99.saved.data.readwise

internal actual suspend fun sealReadwiseToken(token: String): String = token

internal actual suspend fun openReadwiseToken(sealed: String): String? = sealed
