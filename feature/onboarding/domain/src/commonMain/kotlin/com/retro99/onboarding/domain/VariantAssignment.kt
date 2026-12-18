package com.retro99.onboarding.domain

import kotlin.random.Random

/**
 * Stable equal split for `onboarding-first-book` (spec 6): FNV-1a 32-bit over the UTF-8 bytes of the install id,
 * mod the variant count. Own hash on purpose: it is defined by its algorithm, the same on every platform, and
 * never changes with a runtime or library upgrade (a changed split would move installs between variants).
 */
object VariantAssignment {
    fun hash(installId: String): Long {
        var h = 0x811C9DC5L
        for (b in installId.encodeToByteArray()) h = ((h xor (b.toLong() and 0xFF)) * 0x01000193L) and 0xFFFFFFFFL
        return h
    }

    /** The dev [override] wins; else the hash picks. */
    fun assign(installId: String, override: Variant? = null): Variant =
        override ?: Variant.entries[(hash(installId) % Variant.entries.size).toInt()]

    fun newInstallId(random: Random = Random.Default): String =
        buildString { repeat(4) { append(random.nextInt().toUInt().toString(16).padStart(8, '0')) } }
}
