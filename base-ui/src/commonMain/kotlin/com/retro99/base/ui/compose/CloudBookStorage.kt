package com.retro99.base.ui.compose

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Whether Parrot Cloud takes books at all (the server's `cloud_book_storage_enabled` flag). Off is
 * "sync only": nothing in the app offers, shows or explains uploading, backing up or storing books or
 * prepared audio in Parrot Cloud.
 *
 * `App()` provides the real value, which starts off and stays off whenever the app cannot read the flag.
 * The default is off too: a screen shown without `App()` never offers storage; a preview or screenshot
 * test of the flag-on look provides true itself.
 */
val LocalCloudBookStorageEnabled = staticCompositionLocalOf { false }
