package com.retro99.base

import platform.Foundation.NSDate
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSDateFormatterNoStyle
import platform.Foundation.NSDateFormatterShortStyle
import platform.Foundation.NSDateFormatterMediumStyle
import platform.Foundation.NSCalendar
import platform.Foundation.NSCalendarIdentifierGregorian
import platform.Foundation.NSDateComponents
import platform.Foundation.NSLocale
import platform.Foundation.currentLocale

actual fun languageDisplayName(code: String): String =
    NSLocale.currentLocale.displayNameForKey(
        platform.Foundation.NSLocaleLanguageCode,
        code.trim().replace('_', '-').substringBefore('-'),
    ) ?: code

/** NSDateFormatter's short time style follows the locale and the 12/24-hour setting. */
actual fun formatTimeOfDay(epochMillis: Long): String {
    val formatter = NSDateFormatter()
    formatter.timeStyle = NSDateFormatterShortStyle
    formatter.dateStyle = NSDateFormatterNoStyle
    return formatter.stringFromDate(NSDate.dateWithTimeIntervalSince1970(epochMillis / 1000.0))
}

actual fun formatMediumDate(year: Int, month: Int, day: Int): String {
    val components = NSDateComponents().apply {
        this.year = year.toLong()
        this.month = month.toLong()
        this.day = day.toLong()
        this.hour = 12
    }
    val calendar = NSCalendar(calendarIdentifier = NSCalendarIdentifierGregorian)
    val date = requireNotNull(calendar.dateFromComponents(components))
    val formatter = NSDateFormatter().apply {
        dateStyle = NSDateFormatterMediumStyle
        timeStyle = NSDateFormatterNoStyle
    }
    return formatter.stringFromDate(date)
}
