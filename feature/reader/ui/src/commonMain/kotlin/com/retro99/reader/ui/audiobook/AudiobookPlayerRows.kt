package com.retro99.reader.ui.audiobook

import com.retro99.base.formatPlaybackRate

/** The speed chip's text: "1.0x", "0.75x", "2.0x". */
internal fun speedChipLabel(speed: Float): String {
    val rate = formatPlaybackRate(speed.toDouble())
    return (if ('.' in rate) rate else "$rate.0") + "x"
}
