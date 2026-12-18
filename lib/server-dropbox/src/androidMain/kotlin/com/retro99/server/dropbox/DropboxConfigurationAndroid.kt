package com.retro99.server.dropbox

import android.content.Context
import android.content.pm.PackageManager

/** Reads the app key from the manifest, as the Parrot Cloud values are read. Missing or empty: off. */
fun dropboxConfiguration(context: Context): DropboxConfiguration {
    val metadata = context.packageManager
        .getApplicationInfo(context.packageName, PackageManager.GET_META_DATA)
        .metaData
    return DropboxConfiguration(metadata?.getString(DropboxConfiguration.APP_KEY_METADATA_KEY).orEmpty())
}
