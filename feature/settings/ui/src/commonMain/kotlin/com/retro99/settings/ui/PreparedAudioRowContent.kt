package com.retro99.settings.ui

import com.retro99.base.formatByteSize

/**
 * The sizes the Settings "Prepared audio" row shows, and whether it can offer Delete all. The
 * limits are 1 GiB and 256 MiB, in the binary units [formatByteSize] writes every size in.
 */
internal data class PreparedAudioRowContent(
    val total: String,
    val manual: String,
    val automatic: String,
    val limit: String,
    val automaticLimit: String,
    val manualFraction: Float,
    val automaticFraction: Float,
    val overAutomaticBudget: Boolean,
    val canDeleteAll: Boolean,
) {
    val sizeLabel: String? get() = total.takeIf { canDeleteAll }
}

internal fun preparedAudioRowContent(bytes: Long): PreparedAudioRowContent = preparedAudioRowContent(bytes, 0)

internal fun preparedAudioRowContent(manualBytes: Long, automaticBytes: Long): PreparedAudioRowContent {
    val manual = manualBytes.coerceAtLeast(0)
    val automatic = automaticBytes.coerceAtLeast(0)
    val total = manual + automatic
    val fraction = { bytes: Long -> (bytes.toDouble() / LIMIT).coerceIn(0.0, 1.0).toFloat() }
    return PreparedAudioRowContent(
        total = formatByteSize(total),
        manual = formatByteSize(manual),
        automatic = formatByteSize(automatic),
        limit = formatByteSize(LIMIT),
        automaticLimit = formatByteSize(AUTOMATIC_LIMIT),
        manualFraction = fraction(manual),
        automaticFraction = fraction(automatic),
        overAutomaticBudget = automatic > AUTOMATIC_LIMIT,
        canDeleteAll = total > 0,
    )
}

private const val MIB = 1024L * 1024
private const val LIMIT = 1024L * MIB
private const val AUTOMATIC_LIMIT = 256L * MIB
