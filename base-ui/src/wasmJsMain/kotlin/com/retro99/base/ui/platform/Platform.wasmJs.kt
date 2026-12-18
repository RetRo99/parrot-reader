package com.retro99.base.ui.platform

import kotlinx.datetime.DayOfWeek

actual fun isEinkDisplay(): Boolean = false

actual fun isWebPlatform(): Boolean = true

actual fun hasFinePointer(): Boolean = js("matchMedia('(pointer: fine)').matches")

// 1 = Monday … 7 = Sunday; browsers without week info fall back to Monday.
private fun jsFirstDay(): Int =
    js("(() => { try { const l = new Intl.Locale(navigator.language); return (l.getWeekInfo ? l.getWeekInfo() : l.weekInfo).firstDay } catch (e) { return 1 } })()")

actual fun firstDayOfWeek(): DayOfWeek = DayOfWeek.entries[(jsFirstDay() - 1).coerceIn(0, 6)]

actual fun isIosPlatform(): Boolean = false
