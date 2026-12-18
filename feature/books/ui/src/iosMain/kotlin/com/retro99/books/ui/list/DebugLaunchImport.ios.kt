package com.retro99.books.ui.list

import io.github.vinceglb.filekit.PlatformFile
import platform.Foundation.NSHomeDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUserDefaults
import kotlin.experimental.ExperimentalNativeApi

/** Debug builds only: `-ParrotOpenBook Documents/x.cbz` (relative to the app's home) or an absolute path. */
@OptIn(ExperimentalNativeApi::class)
internal actual fun readDebugLaunchImport(): PlatformFile? {
    if (!Platform.isDebugBinary) return null
    val path = NSUserDefaults.standardUserDefaults.stringForKey("ParrotOpenBook") ?: return null
    return PlatformFile(NSURL.fileURLWithPath(if (path.startsWith("/")) path else "${NSHomeDirectory()}/$path"))
}
