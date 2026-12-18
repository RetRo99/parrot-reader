package com.retro99.reader.ui.bridge

// The iPhone's parts of the shared reader bridge code (nonAndroidMain).

/** The Swift bridge does not expose the language yet. */
internal actual fun bookLanguage(): String? = null

/** NowPlayingInfo.swift follows IosNowPlayingProvider's state; nothing more to clear. */
internal actual fun clearNarrationMediaEntry() = Unit
