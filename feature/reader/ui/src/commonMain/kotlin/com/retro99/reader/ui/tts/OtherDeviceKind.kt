package com.retro99.reader.ui.tts

import com.retro99.database.api.tts.PrepareActivityEntity

/**
 * The word the status line uses for "your other <device>": the other devices' activity rows
 * all say "phone" or all say "tablet"; anything else (mixed, unknown, none) is null, which
 * the line words as "another device".
 */
fun otherDeviceKind(rows: List<PrepareActivityEntity>, ownDeviceId: String): String? =
    rows.filter { row -> row.deviceId != ownDeviceId }
        .map { row -> row.deviceKind }
        .toSet()
        .singleOrNull()
        ?.takeIf { kind -> kind == "phone" || kind == "tablet" }
