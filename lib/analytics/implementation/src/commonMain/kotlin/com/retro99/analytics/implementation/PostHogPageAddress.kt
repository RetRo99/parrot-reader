package com.retro99.analytics.implementation

/**
 * posthog-js stamps the page address on every event, exception and person: `$current_url`,
 * `$pathname`, `$referrer`, and their `$initial_`, `$session_entry_` and `$prev_pageview_` copies.
 * Parrot's web addresses carry server IDs, book IDs and series names, so only the origin goes out.
 *
 * The value to send for the property [key], or null to drop it: a path is dropped, an address
 * keeps its scheme, host and port (no user, path, query or fragment), anything else passes as is.
 */
fun postHogSafePageValue(key: String, value: String): String? = when {
    key.endsWith("pathname") -> null
    key.endsWith("host") && !value.contains("://") -> value.trimEnd('.')
    else -> addressOrigin(value) ?: value
}

private fun addressOrigin(value: String): String? {
    val address = value.trim()
    val scheme = addressScheme.find(address) ?: return null
    val authority = address.substring(scheme.value.length).substringBefore('/').substringBefore('?')
        .substringBefore('#').substringBefore('\\')
    // A host with a trailing dot is the same site (QA-BUG-2208): one origin, not two.
    val hostAndPort = authority.substringAfterLast('@')
    val host = hostAndPort.substringBefore(':')
    return scheme.value + host.trimEnd('.') + hostAndPort.substring(host.length)
}

private val addressScheme = Regex("""^[A-Za-z][A-Za-z0-9+.-]*://""")
