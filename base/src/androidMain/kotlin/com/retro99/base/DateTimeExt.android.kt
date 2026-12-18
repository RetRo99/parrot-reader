package com.retro99.base

import java.text.DateFormat
import java.util.Date
import java.util.Calendar
import java.util.Locale

actual fun languageDisplayName(code: String): String {
    val locale = Locale.forLanguageTag(code.trim().replace('_', '-'))
    return locale.getDisplayLanguage(Locale.getDefault()).takeIf { it.isNotBlank() } ?: code
}

/** Android sets java.text's short time style from the system 12/24-hour setting. */
actual fun formatTimeOfDay(epochMillis: Long): String =
    DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(epochMillis))

actual fun formatMediumDate(year: Int, month: Int, day: Int): String {
    val calendar = Calendar.getInstance().apply {
        clear()
        set(year, month - 1, day, 12, 0, 0)
    }
    return DateFormat.getDateInstance(DateFormat.MEDIUM).format(calendar.time)
}
