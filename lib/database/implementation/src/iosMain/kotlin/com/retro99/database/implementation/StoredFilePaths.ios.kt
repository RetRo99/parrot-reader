package com.retro99.database.implementation

import platform.Foundation.NSHomeDirectory

internal actual val movableAppHome: String? get() = NSHomeDirectory()
