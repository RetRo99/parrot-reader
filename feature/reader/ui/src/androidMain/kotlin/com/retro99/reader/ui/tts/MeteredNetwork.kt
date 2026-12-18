package com.retro99.reader.ui.tts

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.retro99.onboarding.domain.NetworkKind

/**
 * Whether the active network costs the user data: mobile data, a hotspot, metered Wi-Fi (QA-BUG-0195).
 * No network is not metered; a download then fails on its own.
 */
internal fun isMeteredNetwork(context: Context): Boolean {
    val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
    val capabilities = runCatching { manager.activeNetwork?.let(manager::getNetworkCapabilities) }.getOrNull()
        ?: return false
    return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
        !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
}

internal fun networkKind(context: Context): NetworkKind {
    val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return NetworkKind.Offline
    val capabilities = runCatching { manager.activeNetwork?.let(manager::getNetworkCapabilities) }.getOrNull()
    return when {
        capabilities == null || !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) -> NetworkKind.Offline
        !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) -> NetworkKind.Metered
        else -> NetworkKind.Unmetered
    }
}
