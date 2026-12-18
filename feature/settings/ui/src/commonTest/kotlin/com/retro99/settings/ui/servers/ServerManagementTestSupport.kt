package com.retro99.settings.ui.servers

import com.retro99.server.api.ServerProbeOutcome

/** For tests that do not change an address. */
internal val AcceptsEveryAddress = ServerAddressChecker { _, _ -> ServerProbeOutcome.Match() }
