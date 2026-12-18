package com.retro99.settings.ui.servers

import com.retro99.base.server.ServerAddress

/** Adds `https://` when the user typed a bare host, and drops trailing slashes. */
internal fun normalizeServerAddress(input: String): String = ServerAddress.normalize(input)

/** The same check as Login: "" or a bare "https://" is no address. */
internal fun isValidServerAddress(input: String): Boolean = ServerAddress.isValid(ServerAddress.normalize(input))
