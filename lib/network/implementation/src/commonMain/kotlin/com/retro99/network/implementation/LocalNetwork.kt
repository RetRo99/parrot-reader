package com.retro99.network.implementation

import kotlinx.coroutines.flow.Flow

/**
 * What the device's current network allows for a server's local address: it is used only on Wi-Fi or
 * Ethernet, never on mobile data (a LAN address there is some other network's, or a trap).
 */
interface LocalNetwork {
    /** True when the device is on Wi-Fi or Ethernet and not on mobile data. False when unknown. */
    fun allowsLocalAddress(): Boolean

    /** False only when the device is known to have no network at all; true when unknown. */
    fun isOnline(): Boolean = true

    /** Emits each time the device's network changed (a new Wi-Fi, mobile data, offline), so answers are asked again. */
    val changes: Flow<Unit>

    /** Every address [host] resolves to (text form), or empty when it does not resolve. Asked before a name is first trusted as local. */
    suspend fun resolve(host: String): List<String>
}

/** Wi-Fi or Ethernet, and not mobile data: the one rule on every platform. */
fun isLocalCapableNetwork(wifi: Boolean, ethernet: Boolean, cellular: Boolean): Boolean = (wifi || ethernet) && !cellular

/**
 * The web: an https page cannot call an http address (mixed content) and the browser does not say which
 * kind of network it is on, so a local address is never used there and there is nothing to re-check.
 */
object NoLocalNetwork : LocalNetwork {
    override fun allowsLocalAddress() = false
    override val changes: Flow<Unit> = kotlinx.coroutines.flow.emptyFlow()
    override suspend fun resolve(host: String): List<String> = emptyList()
}

/** The device's network as [DeviceOnline]: the same monitor that tells where a local address may be used. */
@org.koin.core.annotation.Single(binds = [com.retro99.server.api.DeviceOnline::class])
class LocalNetworkOnline(@org.koin.core.annotation.Provided private val network: LocalNetwork) : com.retro99.server.api.DeviceOnline {
    override fun isOnline(): Boolean = network.isOnline()
}
