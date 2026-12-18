package com.retro99.server.api

import com.retro99.base.server.ServerAddress
import com.retro99.base.server.isLocalNetworkHost

/**
 * The host of [link] when following it leaves the catalogue at [catalogueAddress] for a device
 * on the local network, else null. A screen asks before following such a link (plan §4,
 * "Open a device on your network?"). A catalogue that itself lives on the local network links
 * to its own origin freely.
 *
 * The transport marks the same case on the response it fetched; this is the question a screen
 * can ask before any request is made.
 */
fun localNetworkHostLeaving(catalogueAddress: String, link: String): String? {
    val host = hostOf(link) ?: return null
    if (ServerAddress.sameOrigin(link, catalogueAddress)) return null
    return host.takeIf(::isLocalNetworkHost)
}

/** The host of an http(s) [url], lowercase, IPv6 in brackets; null for anything else. */
private fun hostOf(url: String): String? {
    val scheme = url.substringBefore("://", "").lowercase()
    if (scheme != "http" && scheme != "https") return null
    val authority = url.substringAfter("://").takeWhile { it != '/' && it != '?' && it != '#' }.substringAfterLast('@')
    val host = if (authority.startsWith("[")) authority.substringBefore(']') + "]" else authority.substringBefore(':')
    return host.lowercase().trimEnd('.').takeIf { it.isNotEmpty() && it != "]" }
}
