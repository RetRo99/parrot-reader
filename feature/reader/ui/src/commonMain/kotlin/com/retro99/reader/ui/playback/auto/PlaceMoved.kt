package com.retro99.reader.ui.playback.auto

import com.retro99.reader.domain.model.PositionDomainModel
import kotlin.math.abs

/**
 * Whether the listening place moved since the last save: another track, or more than 1 second of
 * audio. An unmoved place is not saved again, so its reading time keeps saying when the listening
 * happened (docs/position-ask-backward-spec.md).
 */
fun PositionDomainModel.movedSince(last: PositionDomainModel?): Boolean =
    last == null ||
        chapterIndex != last.chapterIndex ||
        locatorHref != last.locatorHref ||
        abs((audioTimestampMs ?: 0L) - (last.audioTimestampMs ?: 0L)) > 1000L
