package com.retro99.reader.ui.tts

import okio.Path

/**
 * The platform's cache folder, which the system may empty: Android `cacheDir`, iPhone
 * `Caches`. The sentence cache lives in its `tts` folder.
 */
expect class TtsCacheDirectory {
    val path: Path
}
