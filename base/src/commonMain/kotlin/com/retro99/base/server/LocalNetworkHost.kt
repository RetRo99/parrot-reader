package com.retro99.base.server

/**
 * True for a host on this device or the local network: localhost and `.local`/`.lan` names,
 * loopback, private and link-local IPv4, unique-local and link-local IPv6, and IPv4 inside IPv6
 * (`::ffff:192.168.1.20`, `::ffff:c0a8:114`). Brackets and a trailing dot are ignored.
 * The one rule for the OPDS transport's private-network flag and the catalogue's
 * "Open a device on your network?" question.
 */
fun isLocalNetworkHost(host: String): Boolean {
    val h = host.lowercase().removeSurrounding("[", "]").trimEnd('.')
    if (h == "localhost" || h.endsWith(".localhost") || h.endsWith(".local") || h.endsWith(".lan")) return true
    if (':' in h) {
        // A zone (fe80::1%en0, %25 in a URL) names the interface, not the address.
        val words = ipv6Words(h.substringBefore('%')) ?: return false
        if (words.take(7).all { it == 0 } && words.last() in 0..1) return true
        if (words[0] and 0xfe00 == 0xfc00 || words[0] and 0xffc0 == 0xfe80) return true
        if (words.take(5).all { it == 0 } && words[5] == 0xffff) {
            return isLocalNetworkHost("${words[6] shr 8}.${words[6] and 255}.${words[7] shr 8}.${words[7] and 255}")
        }
        return false
    }
    val labels = h.split('.')
    if (!labels.all { NUMERIC_LABEL.matches(it) }) return false
    val parsed = labels.map { it.toIntOrNull() }
    // 127.1, 0x7f.0.0.1, 2130706433, 010.0.0.1: resolvers read these as addresses, so anything
    // numeric that is not a plain dotted quad counts as local and gets the question.
    if (parsed.size != 4 || parsed.any { it == null || it !in 0..255 } || labels.zip(parsed).any { (l, o) -> l != o.toString() }) return true
    val octets = parsed.requireNoNulls()
    return octets[0] in setOf(0, 10, 127) || octets[0] == 172 && octets[1] in 16..31 ||
        octets[0] == 192 && octets[1] == 168 || octets[0] == 169 && octets[1] == 254
}

/** True for a `.local` or `.lan` name: local by its ending only, so anyone on the network can answer to it (QA-BUG-0640). */
fun isLocalNetworkName(host: String): Boolean =
    host.lowercase().removeSurrounding("[", "]").trimEnd('.').let { it.endsWith(".local") || it.endsWith(".lan") }

private val NUMERIC_LABEL = Regex("[0-9]+|0x[0-9a-f]*")

/** The eight 16-bit words of an IPv6 address, or null when it is not one. */
private fun ipv6Words(address: String): List<Int>? {
    var value = address
    if ('.' in value) {
        val octets = value.substringAfterLast(':').split('.').map { it.toIntOrNull() ?: return null }
        if (octets.size != 4 || octets.any { it !in 0..255 }) return null
        value = value.substringBeforeLast(':') + ":${((octets[0] shl 8) or octets[1]).toString(16)}:${((octets[2] shl 8) or octets[3]).toString(16)}"
    }
    fun words(part: String) = if (part.isEmpty()) emptyList() else part.split(':').map { it.toIntOrNull(16) ?: -1 }
    val sections = value.split("::")
    if (sections.size > 2) return null
    val left = words(sections.first())
    val right = if (sections.size == 2) words(sections.last()) else emptyList()
    if ((left + right).any { it !in 0..0xffff }) return null
    val zeros = 8 - left.size - right.size
    if (sections.size == 1 && zeros != 0 || sections.size == 2 && zeros < 1) return null
    return left + List(zeros) { 0 } + right
}
