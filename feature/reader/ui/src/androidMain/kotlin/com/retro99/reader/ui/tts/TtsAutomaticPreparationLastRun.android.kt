package com.retro99.reader.ui.tts

import java.text.DateFormat
import java.util.Date

/** The device's own medium date and short time, as the status row has always shown it. */
internal fun automaticPreparationLastRunWhen(completedAtMs: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(completedAtMs))
