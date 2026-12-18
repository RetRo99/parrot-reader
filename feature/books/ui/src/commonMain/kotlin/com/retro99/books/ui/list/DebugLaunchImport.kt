package com.retro99.books.ui.list

import io.github.vinceglb.filekit.PlatformFile

/** A book a debug build was told at launch to import and open (iPhone: `-ParrotOpenBook <path>`); null otherwise. */
internal expect fun readDebugLaunchImport(): PlatformFile?

private val launchImport by lazy { readDebugLaunchImport() }
private var launchImportTaken = false

/** Whether a debug launch asked for a book that is not opened yet; the welcome screen then steps aside. */
fun hasDebugLaunchImport(): Boolean = !launchImportTaken && launchImport != null

internal fun takeDebugLaunchImport(): PlatformFile? = launchImport.takeUnless { launchImportTaken }.also { launchImportTaken = true }
