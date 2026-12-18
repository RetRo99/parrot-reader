package com.retro99.network.implementation

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import java.net.InetAddress

/** The default network's kind from ConnectivityManager; changes come from a default-network callback. */
internal class AndroidLocalNetwork(context: () -> Context?) : LocalNetwork {
    private val manager by lazy { context()?.getSystemService(ConnectivityManager::class.java) }

    override fun allowsLocalAddress(): Boolean = manager?.let { m -> m.activeNetwork?.let(m::getNetworkCapabilities) }?.isLocalCapable() == true

    override fun isOnline(): Boolean {
        val m = manager ?: return true
        val caps = m.activeNetwork?.let(m::getNetworkCapabilities)
        return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    override suspend fun resolve(host: String): List<String> = withContext(Dispatchers.IO) {
        try {
            InetAddress.getAllByName(host).mapNotNull { it.hostAddress } // an IPv6 zone (fe80::1%wlan0) stays: the Ask engine refuses an address that needs one
        } catch (_: Exception) {
            emptyList()
        }
    }

    override val changes: Flow<Unit> = callbackFlow {
        val connectivity = manager
        if (connectivity == null) { awaitClose { }; return@callbackFlow }
        var lastKind: Boolean? = null
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { trySend(Unit) }
            override fun onLost(network: Network) { trySend(Unit) }
            // Signal-strength updates also arrive here: only a change of kind counts.
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                val kind = capabilities.isLocalCapable()
                if (lastKind != null && lastKind != kind) trySend(Unit)
                lastKind = kind
            }
        }
        connectivity.registerDefaultNetworkCallback(callback)
        awaitClose { connectivity.unregisterNetworkCallback(callback) }
    }
}

private fun NetworkCapabilities.isLocalCapable() = isLocalCapableNetwork(
    wifi = hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
    ethernet = hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET),
    cellular = hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR),
)
