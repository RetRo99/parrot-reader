package com.retro99.settings.ui.servers

import com.retro99.server.api.ServerAuthenticatorFactory
import com.retro99.server.api.ServerProbeOutcome
import com.retro99.server.api.ServerType
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/** Asks an address whether it is a server of the given type, as the add form does before it saves one. */
fun interface ServerAddressChecker {
    suspend fun check(type: ServerType, baseUrl: String): ServerProbeOutcome
}

@Single(binds = [ServerAddressChecker::class])
class AuthenticatorServerAddressChecker(
    @Provided private val authenticators: ServerAuthenticatorFactory,
) : ServerAddressChecker {
    override suspend fun check(type: ServerType, baseUrl: String): ServerProbeOutcome =
        withTimeoutOrNull(CHECK_TIMEOUT_MS) { authenticators.create(type).probe(baseUrl) } ?: ServerProbeOutcome.Unreachable

    private companion object {
        const val CHECK_TIMEOUT_MS = 10_000L
    }
}
