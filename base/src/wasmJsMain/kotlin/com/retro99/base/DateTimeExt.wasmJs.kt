package com.retro99.base

private fun jsTimeOfDay(epochMillis: Double): String =
    js("new Date(epochMillis).toLocaleTimeString(undefined, { hour: 'numeric', minute: '2-digit' })")

private fun jsMediumDate(year: Int, month: Int, day: Int): String =
    js("new Date(year, month - 1, day, 12).toLocaleDateString(undefined, { dateStyle: 'medium' })")

private fun jsLanguageName(code: String): String? =
    js("(() => { try { return new Intl.DisplayNames(undefined, { type: 'language' }).of(code) ?? null } catch (e) { return null } })()")

actual fun formatTimeOfDay(epochMillis: Long): String = jsTimeOfDay(epochMillis.toDouble())

actual fun formatMediumDate(year: Int, month: Int, day: Int): String = jsMediumDate(year, month, day)

actual fun languageDisplayName(code: String): String =
    jsLanguageName(code.trim().replace('_', '-').substringBefore('-')) ?: code
