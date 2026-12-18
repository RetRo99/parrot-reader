package com.retro99.parrot.web

import com.retro99.hardcover.HardcoverBaseUrl
import org.koin.core.module.Module
import org.koin.dsl.module

/**
 * Checks only: a development build reads localStorage "parrot.hardcover.baseUrl" and sends Hardcover
 * calls to that stub (scripts/hardcover-test/server.py). A release (-Pweb.release sets parrotRelease) never does.
 */
internal fun hardcoverMockModules(): List<Module> {
    if (jsIsReleaseBuild()) return emptyList()
    val url = jsHardcoverMockUrl()?.toString()?.trim()?.ifEmpty { null } ?: return emptyList()
    return listOf(module { single<HardcoverBaseUrl> { HardcoverBaseUrl { url } } })
}

private fun jsHardcoverMockUrl(): JsString? = js("(() => { try { return localStorage.getItem('parrot.hardcover.baseUrl'); } catch (e) { return null; } })()")
