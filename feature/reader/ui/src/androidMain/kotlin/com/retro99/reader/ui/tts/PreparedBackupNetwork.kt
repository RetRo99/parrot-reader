package com.retro99.reader.ui.tts

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

@Single(binds = [PreparedBackupNetwork::class])
class AndroidPreparedBackupNetwork(
    @Provided private val context: Context,
) : PreparedBackupNetwork {

    override fun onUnmeteredNetwork(): Boolean {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val capabilities = runCatching {
            manager.activeNetwork?.let(manager::getNetworkCapabilities)
        }.getOrNull() ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    override fun onMeteredNetwork(): Boolean = isMeteredNetwork(context)
}
