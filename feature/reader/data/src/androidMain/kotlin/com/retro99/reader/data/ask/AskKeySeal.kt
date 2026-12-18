package com.retro99.reader.data.ask

internal actual suspend fun sealAskKey(key: String): String = key

internal actual suspend fun openAskKey(sealed: String): String? = sealed

internal actual val askKeyIsSealed: Boolean = false
