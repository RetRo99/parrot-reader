package com.retro99.parrot.android

import android.content.pm.ApplicationInfo

/** Only a debuggable build lets automation (Maestro `id:`) and accessibility services read Compose test tags. */
internal fun exposesTestTags(applicationFlags: Int): Boolean = applicationFlags and ApplicationInfo.FLAG_DEBUGGABLE != 0
