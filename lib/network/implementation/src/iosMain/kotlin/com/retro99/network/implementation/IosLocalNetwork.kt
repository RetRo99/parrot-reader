package com.retro99.network.implementation

import com.retro99.base.IosNetworkPath
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import platform.darwin.inet_ntop
import platform.posix.AF_INET
import platform.posix.AF_INET6
import platform.posix.AF_UNSPEC
import platform.posix.SOCK_STREAM
import platform.posix.addrinfo
import platform.posix.freeaddrinfo
import platform.posix.getaddrinfo
import platform.posix.sockaddr_in
import platform.posix.sockaddr_in6

/** The path monitor's last reading (Wi-Fi or Ethernet, not mobile data); each update is a possible change. */
internal class IosLocalNetwork : LocalNetwork {
    override fun allowsLocalAddress(): Boolean = IosNetworkPath.localCapable

    // Unknown before the first update counts as online.
    override fun isOnline(): Boolean = IosNetworkPath.snapshot.value?.satisfied != false

    // The first value is the state when collection starts, not a change.
    override val changes: Flow<Unit> get() = IosNetworkPath.snapshot.drop(1).map { }

    override suspend fun resolve(host: String): List<String> = withContext(Dispatchers.Default) { resolveAddresses(host) }
}

/** getaddrinfo: every IPv4 and IPv6 address of [host] in text form; empty when it does not resolve. */
@OptIn(ExperimentalForeignApi::class)
private fun resolveAddresses(host: String): List<String> = memScoped {
    val hints = alloc<addrinfo>()
    hints.ai_family = AF_UNSPEC
    hints.ai_socktype = SOCK_STREAM
    val result = alloc<CPointerVar<addrinfo>>()
    if (getaddrinfo(host, null, hints.ptr, result.ptr) != 0) return@memScoped emptyList()
    val buffer = allocArray<ByteVar>(ADDRESS_TEXT_BYTES)
    val found = mutableListOf<String>()
    var next = result.value
    while (next != null) {
        val entry = next.pointed
        val address = entry.ai_addr
        val text = when {
            address == null -> null
            entry.ai_family == AF_INET -> inet_ntop(AF_INET, address.reinterpret<sockaddr_in>().pointed.sin_addr.ptr, buffer, ADDRESS_TEXT_BYTES.toUInt())
            entry.ai_family == AF_INET6 -> inet_ntop(AF_INET6, address.reinterpret<sockaddr_in6>().pointed.sin6_addr.ptr, buffer, ADDRESS_TEXT_BYTES.toUInt())
            else -> null
        }
        text?.let { found += it.toKString() }
        next = entry.ai_next
    }
    freeaddrinfo(result.value)
    found
}

private const val ADDRESS_TEXT_BYTES = 64
