package com.retro99.server.api

/** A one-page, non-persistent check used before registering a catalogue source. */
fun interface CatalogueConnectionValidator {
    suspend fun validate(address: String, account: OpdsAccountDetails?): CatalogueConnectionResult
}

sealed interface CatalogueConnectionResult {
    /** The feed title is from the same first page whose successful parse accepted the address. */
    data class Accepted(val title: String? = null) : CatalogueConnectionResult
    data object WebPage : CatalogueConnectionResult
    data object Unreachable : CatalogueConnectionResult
    data object NotCatalogue : CatalogueConnectionResult
    /** The server answered 403: it is there, but refuses this account or address. */
    data object Forbidden : CatalogueConnectionResult
    /** The server answered 429 or 5xx: it is there, but busy or broken. */
    data object ServerTrouble : CatalogueConnectionResult
    data object NeedsBasic : CatalogueConnectionResult
    data class UnsupportedSignIn(val rootAnswered401: Boolean) : CatalogueConnectionResult
    data object CertificateFailure : CatalogueConnectionResult
    data object InvalidCredentials : CatalogueConnectionResult
}

/** The check made before a WebDAV server is added: one PROPFIND of its address. A separate type so the OPDS check stays the only [CatalogueConnectionValidator] the container knows. */
fun interface WebdavConnectionValidator {
    suspend fun validate(address: String, account: OpdsAccountDetails?): CatalogueConnectionResult
}
