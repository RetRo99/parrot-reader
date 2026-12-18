package com.retro99.parrot.web

import com.retro99.saved.data.readwise.ReadwiseBaseUrl
import org.koin.core.module.Module
import org.koin.dsl.module

/**
 * Checks only: a development build reads localStorage "parrot.readwise.baseUrl" and sends Readwise
 * calls to that mock. A release (-Pweb.release sets parrotRelease) never does.
 */
internal fun readwiseMockModules(): List<Module> {
    if (jsIsReleaseBuild()) return emptyList()
    val url = jsReadwiseMockUrl()?.toString()?.trim()?.ifEmpty { null } ?: return emptyList()
    return listOf(module { single<ReadwiseBaseUrl> { ReadwiseBaseUrl { url } } })
}

internal fun jsIsReleaseBuild(): Boolean = js("globalThis.parrotRelease === true")

private fun jsReadwiseMockUrl(): JsString? = js("(() => { try { return localStorage.getItem('parrot.readwise.baseUrl'); } catch (e) { return null; } })()")
