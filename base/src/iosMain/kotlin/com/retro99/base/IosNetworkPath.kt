package com.retro99.base

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import platform.Network.nw_path_get_status
import platform.Network.nw_path_is_constrained
import platform.Network.nw_path_is_expensive
import platform.Network.nw_path_monitor_create
import platform.Network.nw_path_monitor_set_queue
import platform.Network.nw_path_monitor_set_update_handler
import platform.Network.nw_path_monitor_start
import platform.Network.nw_path_status_satisfied
import platform.Network.nw_path_uses_interface_type
import platform.Network.nw_interface_type_cellular
import platform.Network.nw_interface_type_wifi
import platform.Network.nw_interface_type_wired
import platform.darwin.dispatch_queue_create

/** One reading of the path: both flags from the same update, so a read is never torn. */
class NetworkPathSnapshot(val satisfied: Boolean, val costly: Boolean, val localCapable: Boolean = false) {
    val unmetered = satisfied && !costly
    val metered = satisfied && costly
}

/**
 * What the path monitor last said. Reads never wait (QA-BUG-0344): before the first update the
 * state is unknown, which counts as metered (so a caller asks the person) and not unmetered
 * (so a backup waits for Wi-Fi).
 */
internal class IosNetworkPathState {
    private val latest = MutableStateFlow<NetworkPathSnapshot?>(null)

    /** The last update, or null before the first one. */
    val snapshot: StateFlow<NetworkPathSnapshot?> = latest

    fun update(satisfied: Boolean, costly: Boolean, localCapable: Boolean = false) {
        latest.value = NetworkPathSnapshot(satisfied, costly, localCapable)
    }

    val unmetered: Boolean get() = latest.value?.unmetered == true
    val metered: Boolean get() = latest.value?.metered ?: true
}

/**
 * Android's "not metered", in iOS terms: a satisfied path that is neither expensive (cellular,
 * a personal hotspot) nor constrained (Low Data Mode). NWPathMonitor tells each change.
 * The one monitor for the app, on its own queue; it starts when first used (the reader's
 * startup initializer touches it at app start). Reads never block, see [IosNetworkPathState].
 */
@OptIn(ExperimentalForeignApi::class)
object IosNetworkPath {
    private val state = IosNetworkPathState()
    val snapshot: StateFlow<NetworkPathSnapshot?> get() = state.snapshot
    val unmetered: Boolean get() = state.unmetered
    val metered: Boolean get() = state.metered

    /** On Wi-Fi or Ethernet and not mobile data (a server's local address may be used); false before the first update. */
    val localCapable: Boolean get() = state.snapshot.value?.localCapable == true

    private val monitor = nw_path_monitor_create().also { monitor ->
        nw_path_monitor_set_update_handler(monitor) { path ->
            state.update(
                satisfied = nw_path_get_status(path) == nw_path_status_satisfied,
                costly = nw_path_is_expensive(path) || nw_path_is_constrained(path),
                localCapable = (nw_path_uses_interface_type(path, nw_interface_type_wifi) || nw_path_uses_interface_type(path, nw_interface_type_wired)) &&
                    !nw_path_uses_interface_type(path, nw_interface_type_cellular),
            )
        }
        nw_path_monitor_set_queue(monitor, dispatch_queue_create("dev.parrot.network-path", null))
        nw_path_monitor_start(monitor)
    }

    /** Using the object starts the monitor. */
    fun start() = Unit
}
